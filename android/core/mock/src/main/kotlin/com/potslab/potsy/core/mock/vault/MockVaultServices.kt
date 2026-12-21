package com.potslab.potsy.core.mock.vault

import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.contracts.VaultRepository
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AudioPipelineState
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.IndexStatus
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.SearchMode
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.TranscriptSegment
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Демо-RAG: индексация с прогрессом и гибридный поиск по Vault. */
class MockRagEngine @Inject constructor(
    private val vault: VaultRepository,
    private val clock: ClockProvider,
) : RagEngine {
    private val _indexStatus =
        MutableStateFlow(
            IndexStatus(
                indexing = false,
                indexedNotes = 19,
                totalNotes = 19,
                embeddings = 19,
                lastIndexedAt = clock.nowMillis(),
                progress = 1f,
                message = "Индекс актуален",
            )
        )

    override val indexStatus: StateFlow<IndexStatus> = _indexStatus.asStateFlow()

    override suspend fun indexVault(): Int {
        val docs = vault.documents().first()
        val total = docs.size.coerceAtLeast(1)
        _indexStatus.value = IndexStatus(indexing = true, totalNotes = total, progress = 0f, message = "Индексация Vault…")
        docs.forEachIndexed { index, _ ->
            delay(15)
            _indexStatus.value =
                IndexStatus(
                    indexing = true,
                    indexedNotes = index + 1,
                    totalNotes = total,
                    embeddings = index + 1,
                    progress = (index + 1).toFloat() / total,
                    message = "Индексация ${index + 1}/$total",
                )
        }
        _indexStatus.value =
            IndexStatus(
                indexing = false,
                indexedNotes = total,
                totalNotes = total,
                embeddings = total,
                lastIndexedAt = clock.nowMillis(),
                progress = 1f,
                message = "Индекс актуален: $total заметок",
            )
        return total
    }

    override suspend fun hybridSearch(query: String, k: Int): List<RagHit> =
        vault.search(query, SearchMode.HYBRID).take(k.coerceAtLeast(1))
}

/** Демо-пайплайн захвата аудио: синтетические уровни, сегменты и сохранение в Vault. */
class MockAudioPipelineService @Inject constructor(
    private val audioLevelBus: AudioLevelBus,
    private val dispatchers: DispatcherProvider,
    private val clock: ClockProvider,
) : AudioPipelineService {

    private val _state = MutableStateFlow(AudioPipelineState())
    private val _recentLevels = MutableStateFlow(AudioLevel.Silent)
    private val _events = MutableSharedFlow<CaptureEvent>(replay = 1, extraBufferCapacity = 64)
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val sessionCounter = AtomicInteger(0)

    @Volatile private var captureJob: Job? = null

    override val state: StateFlow<AudioPipelineState> = _state.asStateFlow()

    override val recentLevels: StateFlow<AudioLevel> = _recentLevels.asStateFlow()

    override val events: Flow<CaptureEvent> = _events

    override fun startCapture(source: RecordingSource) {
        if (captureJob?.isActive == true) return
        val sessionId = "rec_live_${sessionCounter.incrementAndGet()}"
        val route =
            when (source) {
                RecordingSource.PHONE -> AudioRoute.PHONE_MIC
                RecordingSource.BT -> AudioRoute.BT_HEADSET
                RecordingSource.ESP32 -> AudioRoute.ESP32_HANDSFREE
            }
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
        captureJob =
            scope.launch {
                _events.emit(CaptureEvent.Started(sessionId, source))
                val ticks = 40
                for (tick in 0 until ticks) {
                    if (!isActive) break
                    delay(50)
                    val level = AudioLevelBus.syntheticLevel(AvatarState.LISTENING, tick.toLong())
                    _recentLevels.value = level
                    audioLevelBus.publish(level)
                    _state.value =
                        _state.value.copy(
                            elapsedMs = (tick + 1) * 50L,
                            vadActive = level.rms > 0.3f,
                            chunksCaptured = tick + 1,
                        )
                    _events.emit(CaptureEvent.Level(level))
                    if (tick == 8) {
                        _events.emit(
                            CaptureEvent.Segment(
                                TranscriptSegment(
                                    id = "${sessionId}_seg_1",
                                    recordingId = sessionId,
                                    speaker = SpeakerLabel("Алексей", SpeakerRole.USER),
                                    text = "Запиши: завтра в 10:00 планёрка по релизу.",
                                    startMs = 0,
                                    endMs = 2_400,
                                    confidence = 0.94f,
                                )
                            )
                        )
                    }
                    if (tick == 22) {
                        _events.emit(
                            CaptureEvent.Segment(
                                TranscriptSegment(
                                    id = "${sessionId}_seg_2",
                                    recordingId = sessionId,
                                    speaker = SpeakerLabel("Илья", SpeakerRole.CONTACT),
                                    text = "Макет AI Hub пришлю до среды.",
                                    startMs = 2_500,
                                    endMs = 4_800,
                                    confidence = 0.91f,
                                )
                            )
                        )
                    }
                }
                if (isActive) {
                    val path = "Transcripts/live-${sessionId}.md"
                    _events.emit(CaptureEvent.VaultSaved(path))
                    val duration = _state.value.elapsedMs
                    _state.value = _state.value.copy(running = false, vadActive = false)
                    _events.emit(CaptureEvent.Stopped(sessionId, duration))
                }
            }
    }

    override fun stopCapture() {
        val job = captureJob
        val current = _state.value
        captureJob = null
        job?.cancel()
        if (current.running) {
            _state.value = current.copy(running = false, vadActive = false)
            _events.tryEmit(CaptureEvent.Stopped(current.sessionId ?: "", current.elapsedMs))
        }
    }

    fun cancelScope() {
        scope.cancel()
    }
}
