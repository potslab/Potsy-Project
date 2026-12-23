package com.potslab.potsy.prod.audio

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AudioChunk
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.PttPhase
import com.potslab.potsy.core.model.SttEngine
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsEngine
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VoicePttState
import com.potslab.potsy.prod.FakeConfigStore
import com.potslab.potsy.prod.UnconfinedDispatchers
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DefaultVoicePttControllerTest {

    @get:Rule val temp = TemporaryFolder()

    private class FakePcmSource : PcmSource {
        var onFrame: ((ByteArray) -> Unit)? = null
        var onError: ((String) -> Unit)? = null
        var startError: String? = null
        var startCount = 0
        var stopCount = 0

        override fun start(onFrame: (ByteArray) -> Unit, onError: (String) -> Unit): String? {
            startCount++
            startError?.let { return it }
            this.onFrame = onFrame
            this.onError = onError
            return null
        }

        override fun stop() {
            stopCount++
        }

        override fun close() = stop()

        fun emit(frame: ByteArray) {
            onFrame?.invoke(frame)
        }

        fun fail(message: String) {
            onError?.invoke(message)
        }
    }

    private class FakeStt : SttProvider {
        var events: List<SttEvent> = listOf(SttEvent.Final("Привет", startMs = 0, endMs = 400, confidence = 0.9f))
        var throwable: Throwable? = null
        var lastPath: String? = null
        var fileExistedDuringCall = false
        var calls = 0

        override fun startStreaming(settings: SttSettings, recordingId: String): Flow<SttEvent> = emptyFlow()

        override fun transcribeFile(uri: String, settings: SttSettings): Flow<SttEvent> =
            flow {
                calls++
                lastPath = uri
                fileExistedDuringCall = File(uri).exists()
                throwable?.let { throw it }
                events.forEach { emit(it) }
            }
    }

    private class FakeTts : TtsProvider {
        var chunks: List<AudioChunk> = listOf(AudioChunk(data = ByteArray(3200) { 1 }, sampleRate = 16_000, isLast = true))
        var throwable: Throwable? = null
        var lastText: String? = null

        override fun synthesize(text: String, voice: PiperVoice?, speed: Float): Flow<AudioChunk> =
            flow {
                lastText = text
                throwable?.let { throw it }
                chunks.forEach { emit(it) }
            }

        override suspend fun preview(voice: PiperVoice): AudioChunk = AudioChunk()
    }

    private class FakeOrchestrator : AgentOrchestrator {
        var error: String? = null
        var answer: String = "Здравствуйте! Чем помочь?"
        val sent = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        var onSend: ((String) -> Unit)? = null

        override fun send(text: String, chips: List<ContextChip>): Flow<AgentEvent> =
            flow {
                sent += text
                onSend?.invoke(text)
                error?.let { message ->
                    emit(AgentEvent.Error("turn_1", message))
                    return@flow
                }
                emit(AgentEvent.Delta("turn_1", answer))
                emit(AgentEvent.Done("turn_1", answer, AgentSource.LOCAL))
            }

        override fun confirmTool(callId: String): Flow<AgentEvent> = emptyFlow()

        override fun cancelTurn(turnId: String) {
            cancelled += turnId
        }

        override fun askAbout(recordingId: String): Flow<AgentEvent> = emptyFlow()
    }

    private class FakePlayer : TtsAudioPlayer {
        val played = mutableListOf<ByteArray>()
        var sampleRate: Int = 0
        var stopped = false
        var lastLevelRms: Float = -1f
        var onPlay: (() -> Unit)? = null
        var onLevelDone: (() -> Unit)? = null

        override suspend fun play(pcm: ByteArray, sampleRate: Int, onLevel: (AudioLevel) -> Unit) {
            played += pcm
            this.sampleRate = sampleRate
            onPlay?.invoke()
            onLevel(AudioLevel(rms = 0.5f, low = 0.4f, mid = 0.3f, high = 0.2f))
            lastLevelRms = 0.5f
            onLevelDone?.invoke()
        }

        override fun stop() {
            stopped = true
        }
    }

    private data class Harness(
        val controller: DefaultVoicePttController,
        val source: FakePcmSource,
        val stt: FakeStt,
        val tts: FakeTts,
        val orchestrator: FakeOrchestrator,
        val player: FakePlayer,
        val configStore: FakeConfigStore,
        val bus: AudioLevelBus,
    )

    private fun harness(
        sttSettings: SttSettings = SttSettings(engine = SttEngine.OPENAI_CLOUD),
        ttsSettings: TtsSettings = TtsSettings(engine = TtsEngine.OPENAI_CLOUD),
        configure: (FakeConfigStore) -> Unit = {},
    ): Harness {
        val configStore =
            FakeConfigStore(
                backgroundConfig = LlmProviderConfig(baseUrl = "https://api.example.com/v1", model = "gpt-4o-mini"),
            ).apply(configure)
        val source = FakePcmSource()
        val stt = FakeStt()
        val tts = FakeTts()
        val orchestrator = FakeOrchestrator()
        val player = FakePlayer()
        val bus = AudioLevelBus()
        val controller =
            DefaultVoicePttController(
                sourceFactory = PcmSourceFactory { source },
                stt = stt,
                tts = tts,
                orchestrator = orchestrator,
                player = player,
                configStore = configStore,
                audioLevelBus = bus,
                clock = FixedClockProvider(5_000_000L),
                workDir = File(temp.root, "voice"),
                sttSettings = { sttSettings },
                ttsSettings = { ttsSettings },
                dispatchers = UnconfinedDispatchers(),
            )
        return Harness(controller, source, stt, tts, orchestrator, player, configStore, bus)
    }

    private fun toneFrame(amplitude: Double = 0.6, phaseSamples: Int = 0): ByteArray {
        val samples = 320
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val t = (i + phaseSamples).toDouble() / 16_000.0
            val value = (sin(2 * PI * 440.0 * t) * amplitude * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun Harness.emitSpeech(frames: Int = 12) {
        repeat(frames) { source.emit(toneFrame(phaseSamples = it * 320)) }
    }

    @Test
    fun `press to release runs full ptt state machine on fake providers`() {
        val h = harness()
        assertThat(h.controller.state.value.voiceReady).isTrue()

        h.controller.press()
        assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.LISTENING)
        assertThat(h.controller.state.value.listening).isTrue()
        assertThat(h.source.startCount).isEqualTo(1)

        h.source.emit(toneFrame())
        assertThat(h.controller.levels.value.rms).isGreaterThan(0.1f)
        assertThat(h.bus.audioLevel.value.rms).isGreaterThan(0.1f)

        var stateDuringSend: VoicePttState? = null
        h.orchestrator.onSend = { stateDuringSend = h.controller.state.value }
        h.player.onPlay = {
            // Во время воспроизведения фаза SPEAKING.
            assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.SPEAKING)
        }
        h.player.onLevelDone = {
            // Уровень TTS уходит аватару (и в шину) во время SPEAKING.
            assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.SPEAKING)
            assertThat(h.controller.levels.value.rms).isEqualTo(0.5f)
            assertThat(h.bus.audioLevel.value.rms).isEqualTo(0.5f)
        }
        h.emitSpeech(11) // ещё 220 мс → всего 240 мс > MIN_PTT_MS

        h.controller.release()

        val final = h.controller.state.value
        assertThat(final.phase).isEqualTo(PttPhase.IDLE)
        assertThat(final.transcript).isEqualTo("Привет")
        assertThat(final.answer).isEqualTo("Здравствуйте! Чем помочь?")
        assertThat(final.notice).isNull()
        assertThat(final.error).isNull()

        assertThat(stateDuringSend?.phase).isEqualTo(PttPhase.THINKING)
        assertThat(h.orchestrator.sent).containsExactly("Привет")
        assertThat(h.stt.calls).isEqualTo(1)
        assertThat(h.stt.lastPath).startsWith(temp.root.path)
        assertThat(h.stt.fileExistedDuringCall).isTrue()
        assertThat(h.tts.lastText).isEqualTo("Здравствуйте! Чем помочь?")
        assertThat(h.player.played).hasSize(1)
        assertThat(h.player.sampleRate).isEqualTo(16_000)
        assertThat(h.player.lastLevelRms).isEqualTo(0.5f)
        // После окончания речи уровни сбрасываются и для аватара (шина), и локально.
        assertThat(h.bus.audioLevel.value.rms).isEqualTo(0f)
        assertThat(h.controller.levels.value.rms).isEqualTo(0f)
        assertThat(h.source.stopCount).isAtLeast(1)
        // После завершения временный WAV PTT удалён.
        assertThat(File(h.stt.lastPath!!).exists()).isFalse()
    }

    @Test
    fun `ptt too short is rejected with user message`() {
        val h = harness()
        h.controller.press()
        h.source.emit(toneFrame())
        h.controller.release()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.IDLE)
        assertThat(state.notice).isEqualTo(VoiceErrorText.TOO_SHORT)
        assertThat(state.error).isNull()
        assertThat(h.stt.calls).isEqualTo(0)
        assertThat(h.orchestrator.sent).isEmpty()
    }

    @Test
    fun `missing stt and tts in ai hub disables voice with clear hint and never crashes`() {
        val h = harness(sttSettings = SttSettings(engine = SttEngine.GIGAAM_LOCAL), ttsSettings = TtsSettings(engine = TtsEngine.PIPER_LOCAL))
        assertThat(h.controller.state.value.voiceReady).isFalse()
        assertThat(h.controller.state.value.notice).isEqualTo("Настройте STT и TTS в AI Hub")

        h.controller.press()
        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.IDLE)
        assertThat(state.voiceReady).isFalse()
        assertThat(state.notice).isEqualTo("Настройте STT и TTS в AI Hub")
        assertThat(h.source.startCount).isEqualTo(0)
        assertThat(state.error).isNull()
    }

    @Test
    fun `air gap blocks cloud stt and tts with local hint`() {
        val h =
            harness(
                sttSettings = SttSettings(engine = SttEngine.OPENAI_CLOUD),
                ttsSettings = TtsSettings(engine = TtsEngine.OPENAI_CLOUD),
                configure = { it.airGap = true },
            )
        assertThat(h.controller.state.value.voiceReady).isFalse()
        assertThat(h.controller.state.value.notice).isEqualTo(VoiceErrorText.AIR_GAP)
        h.controller.press()
        assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.IDLE)
        assertThat(h.controller.state.value.notice).isEqualTo(VoiceErrorText.AIR_GAP)
        assertThat(h.source.startCount).isEqualTo(0)
    }

    @Test
    fun `stt provider error maps to user-facing message without dev jargon`() {
        val h = harness()
        h.stt.throwable = IllegalStateException("NotImplementedError: SafeStorage boom")
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.ERROR)
        assertThat(state.error).isEqualTo("Настройте STT и TTS в AI Hub")
        assertThat(state.error).doesNotContain("NotImplemented")
        assertThat(state.error).doesNotContain("SafeStorage")
        assertThat(h.orchestrator.sent).isEmpty()
        assertThat(h.player.played).isEmpty()
    }

    @Test
    fun `stt network timeout maps to friendly retry message`() {
        val h = harness()
        h.stt.events = listOf(SttEvent.Error("timeout после 30 с"))
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.ERROR)
        assertThat(h.controller.state.value.error).isEqualTo("Сервис не ответил вовремя — попробуйте ещё раз")
    }

    @Test
    fun `stt error event sets error phase with mapped message`() {
        val h = harness()
        h.stt.events = listOf(SttEvent.Error("Провайдер не настроен"))
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.ERROR)
        assertThat(state.error).isEqualTo("Настройте STT и TTS в AI Hub")
    }

    @Test
    fun `empty tts output reports playback-friendly error`() {
        val h = harness()
        h.tts.chunks = emptyList()
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.ERROR)
        assertThat(state.error).isEqualTo(VoiceErrorText.TTS_FAILED)
        assertThat(state.answer).isEqualTo("Здравствуйте! Чем помочь?")
    }

    @Test
    fun `tts provider failure maps to user message`() {
        val h = harness()
        h.tts.throwable = IllegalStateException("Connection refused")
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.ERROR)
        assertThat(h.controller.state.value.error).isEqualTo("Нет связи с сервисом — проверьте сеть и настройки в AI Hub")
    }

    @Test
    fun `agent error maps to user message and skips synthesis`() {
        val h = harness()
        h.orchestrator.error = "Air-Gap: облако недоступно"
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.ERROR)
        assertThat(state.error).isEqualTo(VoiceErrorText.AIR_GAP)
        assertThat(h.tts.lastText).isNull()
        assertThat(h.player.played).isEmpty()
    }

    @Test
    fun `empty stt result returns to idle with retry notice`() {
        val h = harness()
        h.stt.events = emptyList()
        h.controller.press()
        h.emitSpeech()
        h.controller.release()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.IDLE)
        assertThat(state.notice).isEqualTo(VoiceErrorText.NOT_RECOGNIZED)
        assertThat(h.orchestrator.sent).isEmpty()
    }

    @Test
    fun `microphone permission error surfaces clear message`() {
        val h = harness()
        h.source.startError = AndroidPcmSource.ERROR_NO_PERMISSION
        h.controller.press()

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.ERROR)
        assertThat(state.error).isEqualTo(AndroidPcmSource.ERROR_NO_PERMISSION)
        assertThat(state.error).contains("микрофон")
    }

    @Test
    fun `cancel during listening resets state and allows next press`() {
        val h = harness()
        h.controller.press()
        h.emitSpeech(3)
        h.controller.cancel()

        val cancelled = h.controller.state.value
        assertThat(cancelled.phase).isEqualTo(PttPhase.IDLE)
        assertThat(cancelled.notice).isEqualTo(VoiceErrorText.CANCELLED)
        assertThat(h.controller.levels.value.rms).isEqualTo(0f)
        assertThat(h.source.stopCount).isAtLeast(1)

        h.controller.press()
        assertThat(h.controller.state.value.phase).isEqualTo(PttPhase.LISTENING)
        assertThat(h.source.startCount).isEqualTo(2)
    }

    @Test
    fun `recording error mid-listening surfaces error`() {
        val h = harness()
        h.controller.press()
        h.source.emit(toneFrame())
        h.source.fail(AndroidPcmSource.ERROR_READ)

        val state = h.controller.state.value
        assertThat(state.phase).isEqualTo(PttPhase.ERROR)
        assertThat(state.error).isEqualTo(AndroidPcmSource.ERROR_READ)
    }

    @Test
    fun `recording error mapper never leaks raw exception text`() {
        assertThat(recordingErrorMessage("java.lang.SecurityException: boom")).isEqualTo(AndroidPcmSource.ERROR_READ)
        assertThat(recordingErrorMessage(null)).isEqualTo(AndroidPcmSource.ERROR_READ)
        assertThat(recordingErrorMessage(AndroidPcmSource.ERROR_NO_PERMISSION)).isEqualTo(AndroidPcmSource.ERROR_NO_PERMISSION)
    }
}
