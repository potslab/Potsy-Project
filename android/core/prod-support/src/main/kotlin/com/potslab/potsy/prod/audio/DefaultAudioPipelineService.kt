package com.potslab.potsy.prod.audio

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AudioPipelineState
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TranscriptSegment
import com.potslab.potsy.core.model.VadSettings
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Итог распознавания записанной сессии. `recognized = false` → сегменты помечаются «не расшифровано». */
data class CaptureTranscription(
    val segments: List<TranscriptSegment>,
    val recognized: Boolean,
)

fun interface CaptureTranscriber {
    suspend fun transcribe(wavFile: File, sessionId: String): CaptureTranscription
}

/** Распознавание через prod `SttProvider` (маршрутизация/Air-Gap — на уровне провайдера). */
class ProdCaptureTranscriber(
    private val stt: SttProvider,
    private val configStore: com.potslab.potsy.core.contracts.AiProviderConfigStore,
    private val sttSettings: () -> SttSettings = { SttSettings() },
) : CaptureTranscriber {

    override suspend fun transcribe(wavFile: File, sessionId: String): CaptureTranscription {
        val settings = sttSettings()
        if (VoiceConfig.sttUnavailableReason(configStore, settings) != null) {
            return CaptureTranscription(emptyList(), recognized = false)
        }
        val finals = mutableListOf<TranscriptSegment>()
        val diarized = mutableListOf<TranscriptSegment>()
        var failed = false
        try {
            stt.transcribeFile(wavFile.absolutePath, settings).collect { event ->
                when (event) {
                    is SttEvent.Final -> if (event.text.isNotBlank()) {
                        finals +=
                            TranscriptSegment(
                                id = "${sessionId}_seg_${finals.size + 1}",
                                recordingId = sessionId,
                                speaker = SpeakerLabel("Вы", SpeakerRole.USER),
                                text = event.text.trim(),
                                startMs = event.startMs.coerceAtLeast(0L),
                                endMs = event.endMs.coerceAtLeast(event.startMs),
                                confidence = event.confidence,
                            )
                    }
                    is SttEvent.Diarized -> {
                        val segment = event.segment
                        if (segment.text.isNotBlank()) {
                            diarized +=
                                segment.copy(
                                    id = "${sessionId}_seg_${diarized.size + 1}",
                                    recordingId = sessionId,
                                )
                        }
                    }
                    is SttEvent.Partial -> Unit
                    is SttEvent.Error -> failed = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            failed = true
        }
        if (failed) return CaptureTranscription(emptyList(), recognized = false)
        val segments =
            (if (diarized.isNotEmpty()) diarized else finals)
                .sortedBy { it.startMs }
                .mapIndexed { index, segment ->
                    segment.copy(
                        id = "${sessionId}_seg_${index + 1}",
                        recordingId = sessionId,
                        startMs = segment.startMs.coerceAtLeast(0L),
                        endMs = segment.endMs.coerceAtLeast(segment.startMs),
                    )
                }
        return CaptureTranscription(segments, recognized = true)
    }
}

/** Сохранённая сессия захвата (передаётся в хранилище Vault/Room и в авто-саммари). */
data class CapturedSession(
    val sessionId: String,
    val source: RecordingSource,
    val route: AudioRoute,
    val startedAt: Long,
    val durationMs: Long,
    val segments: List<TranscriptSegment>,
    val audioPath: String,
    val waveform: List<Float>,
)

fun interface CaptureSessionStore {
    /** Сохранить сессию и вернуть путь заметки в Vault (`Transcripts/…`). */
    suspend fun save(session: CapturedSession): String

    /** Фоновая пост-обработка: авто-саммари + стикеры. Не должна бросать исключения. */
    suspend fun postProcess(session: CapturedSession) = Unit
}

/**
 * Prod-пайплайн захвата: `AudioRecord` 16 кГц PCM16 mono, VAD (energy), уровни ≤30 Гц для
 * аватара, WAV в `files/audio/`, распознавание по VAD-сегментам/полному файлу, сохранение
 * сессии в Room + заметку `Transcripts/…`, события в порядке контракта:
 * `Started → Level* → Segment* → VaultSaved → Stopped` (ошибки → `Error`).
 * Foreground-сервис `PotsyAudioService` стартует по действию пользователя.
 */
class DefaultAudioPipelineService(
    private val sourceFactory: PcmSourceFactory,
    private val transcriber: CaptureTranscriber,
    private val sessionStore: CaptureSessionStore,
    private val audioLevelBus: AudioLevelBus,
    private val clock: ClockProvider,
    private val audioDir: File,
    private val serviceLauncher: AudioServiceLauncher = AudioServiceLauncher.NO_OP,
    private val vadSettingsProvider: () -> VadSettings = { VadSettings() },
    dispatchers: DispatcherProvider = AppDispatchers,
) : AudioPipelineService {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.io)
    private val lock = Any()
    private val sessionCounter = AtomicInteger(0)
    private val _state = MutableStateFlow(AudioPipelineState())
    private val _recentLevels = MutableStateFlow(AudioLevel.Silent)
    private val _events = MutableSharedFlow<CaptureEvent>(replay = 1, extraBufferCapacity = 64)

    override val state: StateFlow<AudioPipelineState> = _state.asStateFlow()

    override val recentLevels: StateFlow<AudioLevel> = _recentLevels.asStateFlow()

    override val events: Flow<CaptureEvent> = _events

    private var active: ActiveCapture? = null

    override fun startCapture(source: RecordingSource) {
        synchronized(lock) { if (active != null) return }
        val sessionId = "rec_${clock.nowMillis()}_${sessionCounter.incrementAndGet()}"
        val startedAt = clock.nowMillis()
        val route = routeFor(source)
        val wavFile = File(audioDir, "$sessionId.wav")
        val wav =
            try {
                WavFileSink(wavFile)
            } catch (e: Throwable) {
                _events.tryEmit(CaptureEvent.Error(ERROR_SAVE))
                return
            }
        val capture =
            ActiveCapture(
                sessionId = sessionId,
                source = source,
                route = route,
                startedAt = startedAt,
                segmenter = VadSegmenter(vadSettingsProvider()),
                wav = wav,
                sourceHandle = sourceFactory.create(),
            )
        val startError =
            try {
                capture.sourceHandle.start(
                    onFrame = { frame -> onFrame(capture, frame) },
                    onError = { message -> onSourceError(capture, message) },
                )
            } catch (e: Throwable) {
                AndroidPcmSource.ERROR_START
            }
        if (startError != null) {
            runCatching { wav.close() }
            runCatching { wavFile.delete() }
            _events.tryEmit(CaptureEvent.Error(runCatching { recordingErrorMessage(startError) }.getOrDefault(startError)))
            return
        }
        val launched = runCatching { serviceLauncher.start(sessionId) }.getOrDefault(false)
        if (!launched) {
            runCatching { capture.sourceHandle.stop() }
            runCatching { wav.close() }
            runCatching { wavFile.delete() }
            _events.tryEmit(CaptureEvent.Error("Не удалось запустить фоновую запись — откройте приложение и попробуйте снова"))
            return
        }
        synchronized(lock) {
            active = capture
            _state.value =
                AudioPipelineState(
                    running = true,
                    source = source,
                    sessionId = sessionId,
                    elapsedMs = 0,
                    vadActive = false,
                    chunksCaptured = 0,
                    route = route,
                )
            _recentLevels.value = AudioLevel.Silent
            audioLevelBus.publish(AudioLevel.Silent)
            capture.ready = true
        }
        PotsyAudioRuntime.onStopRequested = { stopCapture() }
        _events.tryEmit(CaptureEvent.Started(sessionId, source))
    }

    override fun stopCapture() {
        val capture = synchronized(lock) { active } ?: return
        runCatching { capture.sourceHandle.stop() }
        val snapshot =
            synchronized(capture) {
                if (capture.closed) return
                capture.closed = true
                capture.ready = false
                val flushed = capture.segmenter.flush()
                capture.segments += flushed
                runCatching { capture.wav.close() }
                CaptureSnapshot(
                    sessionId = capture.sessionId,
                    source = capture.source,
                    route = capture.route,
                    startedAt = capture.startedAt,
                    durationMs = capture.elapsedMs,
                    frames = capture.frames,
                    vadSegments = capture.segments.toList(),
                    waveform = downsample(capture.waveform, WAVEFORM_POINTS),
                    wavFile = File(audioDir, "${capture.sessionId}.wav"),
                    fileError = capture.fileError,
                )
            }
        synchronized(lock) {
            if (active === capture) active = null
            if (active == null) {
                _state.value = _state.value.copy(running = false, vadActive = false)
                _recentLevels.value = AudioLevel.Silent
                audioLevelBus.publish(AudioLevel.Silent)
                PotsyAudioRuntime.onStopRequested = null
            }
        }
        runCatching { serviceLauncher.stop() }
        scope.launch { finishCapture(snapshot) }
    }

    private fun onFrame(capture: ActiveCapture, frame: ByteArray) {
        if (frame.isEmpty() || !capture.ready) return
        synchronized(capture) {
            if (capture.closed) return
            val frameStartMs = capture.elapsedMs
            val samples = frame.size / 2
            if (samples <= 0) return
            val frameMs = (samples * 1000L / SAMPLE_RATE).coerceAtLeast(1L)
            capture.elapsedMs += frameMs
            capture.frames++
            val result = capture.segmenter.process(frame, frameStartMs)
            if (result.finalized.isNotEmpty()) capture.segments += result.finalized
            runCatching { capture.wav.write(frame) }.onFailure {
                capture.fileError = it
                capture.ready = false
                scope.launch { failCapture(capture, ERROR_SAVE) }
                return
            }
            if (capture.elapsedMs - capture.lastLevelEmitMs >= LEVEL_INTERVAL_MS) {
                capture.lastLevelEmitMs = capture.elapsedMs
                val level = result.level
                _recentLevels.value = level
                audioLevelBus.publish(level)
                _events.tryEmit(CaptureEvent.Level(level))
                capture.waveform += level.rms
            }
            _state.value =
                _state.value.copy(
                    elapsedMs = capture.elapsedMs,
                    vadActive = result.speech,
                    chunksCaptured = capture.frames,
                )
        }
    }

    private fun onSourceError(capture: ActiveCapture, message: String) {
        if (!capture.ready) return
        capture.ready = false
        scope.launch { failCapture(capture, runCatching { recordingErrorMessage(message) }.getOrDefault(message)) }
    }

    private fun failCapture(capture: ActiveCapture, message: String) {
        val owned =
            synchronized(lock) {
                if (active !== capture) {
                    false
                } else {
                    active = null
                    true
                }
            }
        if (!owned) return
        runCatching { capture.sourceHandle.stop() }
        synchronized(capture) {
            capture.closed = true
            capture.ready = false
            runCatching { capture.wav.close() }
        }
        runCatching { File(audioDir, "${capture.sessionId}.wav").delete() }
        synchronized(lock) {
            if (active == null) {
                _state.value = AudioPipelineState()
                _recentLevels.value = AudioLevel.Silent
                audioLevelBus.publish(AudioLevel.Silent)
                PotsyAudioRuntime.onStopRequested = null
            }
        }
        runCatching { serviceLauncher.stop() }
        _events.tryEmit(CaptureEvent.Error(message))
    }

    private suspend fun finishCapture(snapshot: CaptureSnapshot) {
        var emittedTerminal = false
        try {
            val transcription =
                runCatching { transcriber.transcribe(snapshot.wavFile, snapshot.sessionId) }
                    .getOrElse { CaptureTranscription(emptyList(), recognized = false) }
            val segments = resolveSegments(snapshot, transcription)
            segments.forEach { _events.emit(CaptureEvent.Segment(it)) }
            val captured =
                CapturedSession(
                    sessionId = snapshot.sessionId,
                    source = snapshot.source,
                    route = snapshot.route,
                    startedAt = snapshot.startedAt,
                    durationMs = snapshot.durationMs,
                    segments = segments,
                    audioPath = snapshot.wavFile.absolutePath,
                    waveform = snapshot.waveform,
                )
            val path = sessionStore.save(captured)
            _events.emit(CaptureEvent.VaultSaved(path))
            _events.emit(CaptureEvent.Stopped(snapshot.sessionId, snapshot.durationMs))
            emittedTerminal = true
            runCatching { sessionStore.postProcess(captured) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _events.emit(CaptureEvent.Error(ERROR_SAVE))
            if (!emittedTerminal) _events.emit(CaptureEvent.Stopped(snapshot.sessionId, snapshot.durationMs))
        }
    }

    private fun resolveSegments(snapshot: CaptureSnapshot, transcription: CaptureTranscription): List<TranscriptSegment> {
        if (transcription.recognized && transcription.segments.isNotEmpty()) {
            return transcription.segments.sortedBy { it.startMs }
        }
        val ranges =
            snapshot.vadSegments.ifEmpty {
                listOf(VadSegment(0L, snapshot.durationMs.coerceAtLeast(1L), snapshot.durationMs, 0f))
            }
        return ranges.sortedBy { it.startMs }.mapIndexed { index, segment ->
            TranscriptSegment(
                id = "${snapshot.sessionId}_seg_${index + 1}",
                recordingId = snapshot.sessionId,
                speaker = SpeakerLabel("Вы", SpeakerRole.USER),
                text = UNRECOGNIZED_TEXT,
                startMs = segment.startMs,
                endMs = segment.endMs.coerceAtLeast(segment.startMs + 1L),
                confidence = 0f,
            )
        }
    }

    private fun downsample(values: List<Float>, points: Int): List<Float> {
        if (values.isEmpty()) return emptyList()
        if (values.size <= points) return values
        val out = ArrayList<Float>(points)
        val step = values.size.toFloat() / points
        for (i in 0 until points) {
            val from = (i * step).toInt().coerceIn(0, values.size - 1)
            val to = (((i + 1) * step).toInt() - 1).coerceIn(from, values.size - 1)
            var sum = 0f
            for (j in from..to) sum += values[j]
            out += sum / (to - from + 1)
        }
        return out
    }

    private fun routeFor(source: RecordingSource): AudioRoute =
        when (source) {
            RecordingSource.PHONE -> AudioRoute.PHONE_MIC
            RecordingSource.BT -> AudioRoute.BT_HEADSET
            RecordingSource.ESP32 -> AudioRoute.ESP32_HANDSFREE
        }

    private class ActiveCapture(
        val sessionId: String,
        val source: RecordingSource,
        val route: AudioRoute,
        val startedAt: Long,
        val segmenter: VadSegmenter,
        val wav: WavFileSink,
        val sourceHandle: PcmSource,
    ) {
        @Volatile var ready = false
        @Volatile var closed = false
        @Volatile var fileError: Throwable? = null
        var elapsedMs = 0L
        var frames = 0
        var lastLevelEmitMs = -LEVEL_INTERVAL_MS
        val waveform = ArrayList<Float>()
        val segments = ArrayList<VadSegment>()
    }

    private data class CaptureSnapshot(
        val sessionId: String,
        val source: RecordingSource,
        val route: AudioRoute,
        val startedAt: Long,
        val durationMs: Long,
        val frames: Int,
        val vadSegments: List<VadSegment>,
        val waveform: List<Float>,
        val wavFile: File,
        val fileError: Throwable?,
    )

    companion object {
        const val SAMPLE_RATE = 16_000
        const val LEVEL_INTERVAL_MS = 33L
        const val WAVEFORM_POINTS = 64
        const val UNRECOGNIZED_TEXT = "не расшифровано"
        private const val ERROR_SAVE = "Не удалось сохранить запись — попробуйте ещё раз"
    }
}
