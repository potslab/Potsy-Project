package com.potslab.potsy.prod.audio

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.engine.openai.WavCodec
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.PttPhase
import com.potslab.potsy.core.model.VoicePttState
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsSettings
import java.io.ByteArrayOutputStream
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Prod PTT: удержание → `AudioRecord` PCM 16 кГц + уровни для аватара → отпускание → WAV →
 * `SttProvider` → `AgentOrchestrator.send` → `TtsProvider.synthesize` → `AudioTrack`.
 * Ошибки/отсутствие настроек STT/TTS дают понятное сообщение (без dev-жаргона), без падений.
 */
class DefaultVoicePttController(
    private val sourceFactory: PcmSourceFactory,
    private val stt: SttProvider,
    private val tts: TtsProvider,
    private val orchestrator: AgentOrchestrator,
    private val player: TtsAudioPlayer,
    private val configStore: AiProviderConfigStore,
    private val audioLevelBus: AudioLevelBus,
    private val clock: ClockProvider,
    private val workDir: File,
    private val sttSettings: () -> SttSettings = { SttSettings() },
    private val ttsSettings: () -> TtsSettings = { TtsSettings() },
    dispatchers: DispatcherProvider = AppDispatchers,
) : VoicePttController {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val _state = MutableStateFlow(VoicePttState(phase = PttPhase.IDLE, voiceReady = false))
    private val _levels = MutableStateFlow(AudioLevel.Silent)

    override val state: StateFlow<VoicePttState> = _state.asStateFlow()

    override val levels: StateFlow<AudioLevel> = _levels.asStateFlow()

    private val captureBuffer = ByteArrayOutputStream()
    private var captureSource: PcmSource? = null
    private var captureAnalyzer = AudioLevelAnalyzer()
    private var job: Job? = null
    private var activeTurnId: String? = null

    @Volatile private var holding = false

    init {
        refresh()
    }

    override fun refresh() {
        scope.launch {
            val readiness = VoiceConfig.readiness(configStore, sttSettings(), ttsSettings())
            _state.update { current ->
                if (readiness.ready) {
                    current.copy(
                        voiceReady = true,
                        notice = if (current.phase == PttPhase.IDLE && current.error == null) null else current.notice,
                    )
                } else {
                    current.copy(voiceReady = false, notice = readiness.hint ?: VoiceErrorText.NOT_CONFIGURED)
                }
            }
        }
    }

    override fun press() {
        if (holding) return
        val phase = _state.value.phase
        if (phase == PttPhase.THINKING || phase == PttPhase.SPEAKING) return
        holding = true
        job?.cancel()
        job = scope.launch { startListening() }
    }

    override fun release() {
        if (!holding) return
        holding = false
        if (_state.value.phase != PttPhase.LISTENING) return
        val pcm = stopCaptureSource()
        job?.cancel()
        job = scope.launch { processTurn(pcm) }
    }

    override fun cancel() {
        holding = false
        stopCaptureSource()
        runCatching { player.stop() }
        job?.cancel()
        job = null
        activeTurnId?.let { turnId -> runCatching { orchestrator.cancelTurn(turnId) } }
        activeTurnId = null
        resetLevels()
        _state.update { current -> current.copy(phase = PttPhase.IDLE, notice = VoiceErrorText.CANCELLED, error = null) }
    }

    private suspend fun startListening() {
        val readiness = VoiceConfig.readiness(configStore, sttSettings(), ttsSettings())
        if (!readiness.ready) {
            holding = false
            _state.value =
                VoicePttState(
                    phase = PttPhase.IDLE,
                    voiceReady = false,
                    notice = readiness.hint ?: VoiceErrorText.NOT_CONFIGURED,
                )
            return
        }
        synchronized(captureBuffer) { captureBuffer.reset() }
        captureAnalyzer = AudioLevelAnalyzer()
        val source = sourceFactory.create()
        captureSource = source
        val startError =
            try {
                source.start(
                    onFrame = { frame -> onCapturedFrame(source, frame) },
                    onError = { message -> onCaptureError(source, message) },
                )
            } catch (e: Throwable) {
                AndroidPcmSource.ERROR_START
            }
        if (startError != null) {
            if (captureSource === source) captureSource = null
            holding = false
            fail(recordingErrorMessage(startError))
            return
        }
        _state.value = VoicePttState(phase = PttPhase.LISTENING, voiceReady = true, notice = "Слушаю…")
        if (!holding) {
            // Пользователь отпустил кнопку, пока проверялись настройки/стартовал микрофон.
            val pcm = stopCaptureSource()
            processTurn(pcm)
        }
    }

    private fun onCapturedFrame(source: PcmSource, frame: ByteArray) {
        if (captureSource !== source) return
        synchronized(captureBuffer) { captureBuffer.write(frame) }
        val level = captureAnalyzer.analyze(frame)
        publishLevel(level)
    }

    private fun onCaptureError(source: PcmSource, message: String) {
        if (captureSource !== source) return
        captureSource = null
        holding = false
        scope.launch { fail(recordingErrorMessage(message)) }
    }

    private fun stopCaptureSource(): ByteArray {
        val source = captureSource
        captureSource = null
        runCatching { source?.stop() }
        resetLevels()
        return synchronized(captureBuffer) { captureBuffer.toByteArray() }
    }

    private suspend fun processTurn(pcm: ByteArray) {
        val durationMs = (pcm.size / 2) * 1000L / SAMPLE_RATE
        if (pcm.isEmpty() || durationMs < MIN_PTT_MS) {
            _state.update { it.copy(phase = PttPhase.IDLE, notice = VoiceErrorText.TOO_SHORT, error = null) }
            return
        }
        _state.update { it.copy(phase = PttPhase.THINKING, notice = "Распознаю речь…", error = null) }
        val wavFile = File(workDir, "ptt_${clock.nowMillis()}.wav")
        try {
            wavFile.parentFile?.mkdirs()
            wavFile.writeBytes(WavCodec.encodePcm16(pcm, SAMPLE_RATE))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            fail(VoiceErrorText.STT_FAILED)
            return
        }
        val sttOutcome =
            try {
                transcribe(wavFile)
            } finally {
                runCatching { wavFile.delete() }
            }
        val transcript =
            when (sttOutcome) {
                is SttOutcome.Text -> sttOutcome.text
                SttOutcome.Empty -> {
                    _state.update { it.copy(phase = PttPhase.IDLE, notice = VoiceErrorText.NOT_RECOGNIZED, error = null) }
                    return
                }
                is SttOutcome.Failed -> {
                    fail(sttOutcome.message)
                    return
                }
            }
        _state.update { it.copy(phase = PttPhase.THINKING, transcript = transcript, notice = "Думаю…", error = null) }
        val answer = requestAgent(transcript) ?: return
        _state.update { it.copy(phase = PttPhase.THINKING, answer = answer, notice = "Отвечаю…", error = null) }
        when (val speech = synthesize(answer)) {
            is SpeechOutcome.Failed -> {
                fail(speech.message)
                return
            }
            is SpeechOutcome.Audio -> {
                _state.update { it.copy(phase = PttPhase.SPEAKING, answer = answer, notice = "Отвечаю…", error = null) }
                try {
                    player.play(speech.pcm, speech.sampleRate) { level -> publishLevel(level) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    fail(VoiceErrorText.PLAYBACK_FAILED)
                    return
                }
            }
        }
        resetLevels()
        _state.update { it.copy(phase = PttPhase.IDLE, notice = null, error = null) }
    }

    private suspend fun transcribe(wavFile: File): SttOutcome {
        val finals = mutableListOf<String>()
        val diarized = mutableListOf<String>()
        var error: String? = null
        try {
            stt.transcribeFile(wavFile.absolutePath, sttSettings()).collect { event ->
                when (event) {
                    is SttEvent.Final -> if (event.text.isNotBlank()) finals += event.text.trim()
                    is SttEvent.Diarized -> if (event.segment.text.isNotBlank()) diarized += event.segment.text.trim()
                    is SttEvent.Error -> error = event.message
                    is SttEvent.Partial -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.message
        }
        if (error != null) return SttOutcome.Failed(VoiceErrorText.forStt(error))
        val text = (if (diarized.isNotEmpty()) diarized else finals).joinToString(" ").trim()
        return if (text.isEmpty()) SttOutcome.Empty else SttOutcome.Text(text)
    }

    private suspend fun requestAgent(text: String): String? {
        val answerBuilder = StringBuilder()
        var fullText: String? = null
        var error: String? = null
        try {
            orchestrator.send(text, emptyList()).collect { event ->
                when (event) {
                    is AgentEvent.Delta -> {
                        activeTurnId = event.turnId
                        answerBuilder.append(event.text)
                    }
                    is AgentEvent.Done -> {
                        activeTurnId = event.turnId
                        fullText = event.fullText.ifBlank { answerBuilder.toString() }
                    }
                    is AgentEvent.Error -> {
                        activeTurnId = event.turnId
                        error = event.message
                    }
                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            error = e.message
        }
        activeTurnId = null
        if (error != null) {
            fail(VoiceErrorText.mapProviderError(error))
            return null
        }
        val answer = fullText?.trim().orEmpty()
        if (answer.isBlank()) {
            _state.update { it.copy(phase = PttPhase.IDLE, notice = VoiceErrorText.AGENT_FAILED, error = null) }
            return null
        }
        return answer
    }

    private suspend fun synthesize(text: String): SpeechOutcome {
        val merged = ByteArrayOutputStream()
        var sampleRate = TTS_DEFAULT_SAMPLE_RATE
        var failure: String? = null
        try {
            tts.synthesize(text, null, ttsSettings().speed).collect { chunk ->
                if (chunk.data.isNotEmpty()) {
                    sampleRate = chunk.sampleRate
                    merged.write(chunk.data)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failure = VoiceErrorText.forTts(e.message)
        }
        if (failure != null) return SpeechOutcome.Failed(failure)
        val pcm = merged.toByteArray()
        if (pcm.isEmpty()) return SpeechOutcome.Failed(VoiceErrorText.TTS_FAILED)
        return SpeechOutcome.Audio(pcm, sampleRate)
    }

    private fun fail(message: String) {
        holding = false
        activeTurnId = null
        resetLevels()
        _state.update { it.copy(phase = PttPhase.ERROR, notice = null, error = message) }
    }

    private fun publishLevel(level: AudioLevel) {
        _levels.value = level
        audioLevelBus.publish(level)
    }

    private fun resetLevels() {
        _levels.value = AudioLevel.Silent
        audioLevelBus.publish(AudioLevel.Silent)
    }

    private sealed class SttOutcome {
        data class Text(val text: String) : SttOutcome()

        data object Empty : SttOutcome()

        data class Failed(val message: String) : SttOutcome()
    }

    private sealed class SpeechOutcome {
        data class Audio(val pcm: ByteArray, val sampleRate: Int) : SpeechOutcome()

        data class Failed(val message: String) : SpeechOutcome()
    }

    companion object {
        const val SAMPLE_RATE = 16_000
        const val MIN_PTT_MS = 200L
        private const val TTS_DEFAULT_SAMPLE_RATE = 22_050
    }
}
