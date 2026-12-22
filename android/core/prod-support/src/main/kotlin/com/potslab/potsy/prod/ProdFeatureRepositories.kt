package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.PulseFeed
import com.potslab.potsy.core.model.RecordingDetail
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Prod-Pulse: демонстрационные записи и дайджест в памяти (без падений). */
class ProdPulseRepository(
    private val clock: ClockProvider,
    dispatchers: DispatcherProvider = AppDispatchers,
) : PulseRepository {

    @Suppress("unused")
    private val scope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + dispatchers.default)

    private val _recordings = MutableStateFlow(ProdSeed.recordings)
    private val _digest = MutableStateFlow(ProdSeed.dailyDigest)
    private val _promises = MutableStateFlow(ProdSeed.promises)
    private val _feed = MutableStateFlow(buildFeed())

    override val feed: StateFlow<PulseFeed> = _feed.asStateFlow()

    override fun recordings(): Flow<List<RecordingSession>> = _recordings

    override suspend fun detail(recordingId: String): AppResult<RecordingDetail> {
        val session = _recordings.value.firstOrNull { it.id == recordingId }
            ?: return AppResult.Error("Запись не найдена: $recordingId")
        val summary =
            ProdSeed.summaries()[recordingId]
                ?: MeetingSummary(
                    title = session.title,
                    summary = session.summary,
                    bullets = listOf(session.summary),
                    generatedAt = clock.nowMillis(),
                )
        return AppResult.Success(
            RecordingDetail(
                session = session,
                segments = ProdSeed.transcripts[recordingId].orEmpty(),
                summary = summary,
                stickers = ProdSeed.stickers.filter { it.recordingId == recordingId },
            )
        )
    }

    override suspend fun renameSpeaker(recordingId: String, from: String, to: String): AppResult<Unit> {
        val clean = to.trim()
        if (clean.isEmpty()) return AppResult.Error("Пустое имя спикера")
        val session = _recordings.value.firstOrNull { it.id == recordingId }
            ?: return AppResult.Error("Запись не найдена: $recordingId")
        if (session.speakers.none { it.name == from }) return AppResult.Error("Спикер не найден: $from")
        _recordings.update { list ->
            list.map { rec ->
                if (rec.id == recordingId) {
                    rec.copy(speakers = rec.speakers.map { if (it.name == from) it.copy(name = clean) else it })
                } else {
                    rec
                }
            }
        }
        refreshFeed()
        return AppResult.Success(Unit)
    }

    override suspend fun rateDigestPoint(pointId: String, rating: Int) {
        _digest.update { digest ->
            digest.copy(
                keyPoints = digest.keyPoints.map { point -> if (point.id == pointId) point.copy(rating = rating) else point }
            )
        }
        refreshFeed()
    }

    override suspend fun togglePromise(promiseId: String) {
        _promises.update { list ->
            list.map { promise -> if (promise.id == promiseId) promise.copy(fulfilled = !promise.fulfilled) else promise }
        }
        refreshFeed()
    }

    private fun refreshFeed() {
        _feed.value = buildFeed()
    }

    private fun buildFeed(): PulseFeed {
        val pending = ProdSeed.stickers.filter { it.status == StickerStatus.PENDING }
        val digest =
            _digest.value.copy(
                promises = _promises.value,
                phraseOfDay = ProdSeed.phraseOfDay,
                newStickersCount = pending.size,
                recordingsCount = _recordings.value.size,
            )
        return PulseFeed(
            recordings = _recordings.value,
            digest = digest,
            pendingStickers = pending,
            promises = _promises.value,
            phraseOfDay = ProdSeed.phraseOfDay,
        )
    }
}

/** Prod-стикеры: демо-контент в памяти, переходы статусов без падений. */
class ProdStickerRepository(
    private val clock: ClockProvider,
) : StickerRepository {

    private val _stickers = MutableStateFlow(ProdSeed.stickers)
    private val _pendingCount = MutableStateFlow(ProdSeed.stickers.count { it.status == StickerStatus.PENDING })

    override val stickers: StateFlow<List<Sticker>> = _stickers.asStateFlow()

    override val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    override fun byRecording(recordingId: String): Flow<List<Sticker>> =
        _stickers.map { list -> list.filter { it.recordingId == recordingId } }

    override suspend fun accept(id: String): AppResult<Sticker> = transition(id) { it.copy(status = StickerStatus.ACCEPTED) }

    override suspend fun decline(id: String): AppResult<Sticker> = transition(id) { it.copy(status = StickerStatus.DECLINED) }

    override suspend fun archive(id: String): AppResult<Sticker> = transition(id) { it.copy(status = StickerStatus.ARCHIVED) }

    override suspend fun update(sticker: Sticker): AppResult<Sticker> {
        if (_stickers.value.none { it.id == sticker.id }) return AppResult.Error("Стикер не найден: ${sticker.id}")
        val updated = sticker.copy(updatedAt = clock.nowMillis())
        publish(_stickers.value.map { if (it.id == updated.id) updated else it })
        return AppResult.Success(updated)
    }

    override suspend fun create(sticker: Sticker): AppResult<Sticker> {
        if (sticker.id.isBlank()) return AppResult.Error("Пустой идентификатор стикера")
        if (_stickers.value.any { it.id == sticker.id }) return AppResult.Error("Стикер уже существует: ${sticker.id}")
        val now = clock.nowMillis()
        val created = sticker.copy(createdAt = if (sticker.createdAt == 0L) now else sticker.createdAt, updatedAt = now)
        publish(_stickers.value + created)
        return AppResult.Success(created)
    }

    private fun transition(id: String, transform: (Sticker) -> Sticker): AppResult<Sticker> {
        val existing = _stickers.value.firstOrNull { it.id == id } ?: return AppResult.Error("Стикер не найден: $id")
        val updated = transform(existing).copy(updatedAt = clock.nowMillis())
        publish(_stickers.value.map { if (it.id == id) updated else it })
        return AppResult.Success(updated)
    }

    private fun publish(list: List<Sticker>) {
        _stickers.value = list
        _pendingCount.value = list.count { it.status == StickerStatus.PENDING }
    }
}

/**
 * Prod-оркестратор агента: реальный ReAct/LLM-цикл — в E3. До этого честно отдаёт
 * [AgentEvent.Error] и не роняет приложение.
 */
class ProdAgentOrchestrator(
    private val aiHub: AiHubRepository,
) : AgentOrchestrator {

    override fun send(text: String, chips: List<ContextChip>): Flow<AgentEvent> =
        flow {
            emit(AgentEvent.Error("ui_turn", "Оркестратор агента будет подключён в E3"))
        }

    override fun confirmTool(callId: String): Flow<AgentEvent> =
        flow {
            emit(AgentEvent.Error("turn_confirm_$callId", "Оркестратор агента будет подключён в E3"))
        }

    override fun cancelTurn(turnId: String) = Unit

    override fun askAbout(recordingId: String): Flow<AgentEvent> =
        flow {
            emit(AgentEvent.Error("turn_ask_$recordingId", "Оркестратор агента будет подключён в E3"))
        }

    override fun activeProfile(): RoutingProfile = aiHub.routingProfile.value
}
