package com.potslab.potsy.core.mock.repositories

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.mock.companion.MockCompanionBleClient
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PulseFeed
import com.potslab.potsy.core.model.RecordingDetail
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TurnStatus
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Демо-Pulse: 7 записей, дневной дайджест, обещания, оценки пунктов и переименование спикеров. */
class MockPulseRepository @Inject constructor(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
) : PulseRepository {

    private val _recordings = MutableStateFlow(MockFixtures.recordings)
    private val _digest = MutableStateFlow(MockFixtures.dailyDigest)
    private val _promises = MutableStateFlow(MockFixtures.promises)
    private val _pendingStickers = MutableStateFlow(MockFixtures.pendingStickers())
    private val _phrase = MutableStateFlow(MockFixtures.phraseOfDay)
    private val _feed = MutableStateFlow(buildFeed())

    override val feed: StateFlow<PulseFeed> = _feed.asStateFlow()

    override fun recordings(): Flow<List<RecordingSession>> = _recordings

    override suspend fun detail(recordingId: String): AppResult<RecordingDetail> {
        delay(30)
        val session = _recordings.value.firstOrNull { it.id == recordingId }
            ?: return AppResult.Error("Запись не найдена: $recordingId")
        val summary =
            MockFixtures.summaries()[recordingId]
                ?: MeetingSummary(
                    title = session.title,
                    summary = session.summary,
                    bullets = listOf(session.summary),
                    generatedAt = clock.nowMillis(),
                )
        return AppResult.Success(
            RecordingDetail(
                session = session,
                segments = MockFixtures.segmentsFor(recordingId),
                summary = summary,
                stickers = MockFixtures.stickers.filter { it.recordingId == recordingId },
            )
        )
    }

    override suspend fun renameSpeaker(recordingId: String, from: String, to: String): AppResult<Unit> {
        delay(20)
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
        delay(15)
        _digest.update { digest ->
            digest.copy(
                keyPoints = digest.keyPoints.map { point ->
                    if (point.id == pointId) point.copy(rating = rating) else point
                }
            )
        }
        refreshFeed()
    }

    override suspend fun togglePromise(promiseId: String) {
        delay(15)
        _promises.update { list ->
            list.map { promise ->
                if (promise.id == promiseId) promise.copy(fulfilled = !promise.fulfilled) else promise
            }
        }
        refreshFeed()
    }

    private fun refreshFeed() {
        _feed.value = buildFeed()
    }

    private fun buildFeed(): PulseFeed {
        val pending = MockFixtures.stickers.filter { it.status == StickerStatus.PENDING }
        val digest =
            _digest.value.copy(
                promises = _promises.value,
                phraseOfDay = _phrase.value,
                newStickersCount = pending.size,
                recordingsCount = _recordings.value.size,
            )
        return PulseFeed(
            recordings = _recordings.value,
            digest = digest,
            pendingStickers = pending,
            promises = _promises.value,
            phraseOfDay = _phrase.value,
        )
    }
}

/** Демо-стикеры: 13 стикеров всех типов, принятие/отклонение/архив, счётчик ожидающих. */
class MockStickerRepository @Inject constructor(
    private val clock: ClockProvider,
) : StickerRepository {

    private val _stickers = MutableStateFlow(MockFixtures.stickers)
    private val _pendingCount = MutableStateFlow(MockFixtures.stickers.count { it.status == StickerStatus.PENDING })

    override val stickers: StateFlow<List<Sticker>> = _stickers.asStateFlow()

    override val pendingCount: StateFlow<Int> = _pendingCount.asStateFlow()

    override fun byRecording(recordingId: String): Flow<List<Sticker>> =
        _stickers.map { list -> list.filter { it.recordingId == recordingId } }

    override suspend fun accept(id: String): AppResult<Sticker> = transition(id) { it.copy(status = StickerStatus.ACCEPTED) }

    override suspend fun decline(id: String): AppResult<Sticker> = transition(id) { it.copy(status = StickerStatus.DECLINED) }

    override suspend fun archive(id: String): AppResult<Sticker> = transition(id) { it.copy(status = StickerStatus.ARCHIVED) }

    override suspend fun update(sticker: Sticker): AppResult<Sticker> {
        delay(20)
        if (_stickers.value.none { it.id == sticker.id }) {
            return AppResult.Error("Стикер не найден: ${sticker.id}")
        }
        val updated = sticker.copy(updatedAt = clock.nowMillis())
        publish(_stickers.value.map { if (it.id == updated.id) updated else it })
        return AppResult.Success(updated)
    }

    override suspend fun create(sticker: Sticker): AppResult<Sticker> {
        delay(20)
        if (sticker.id.isBlank()) return AppResult.Error("Пустой идентификатор стикера")
        if (_stickers.value.any { it.id == sticker.id }) {
            return AppResult.Error("Стикер уже существует: ${sticker.id}")
        }
        val now = clock.nowMillis()
        val created = sticker.copy(createdAt = if (sticker.createdAt == 0L) now else sticker.createdAt, updatedAt = now)
        publish(_stickers.value + created)
        return AppResult.Success(created)
    }

    private suspend fun transition(id: String, transform: (Sticker) -> Sticker): AppResult<Sticker> {
        delay(20)
        val existing = _stickers.value.firstOrNull { it.id == id }
            ?: return AppResult.Error("Стикер не найден: $id")
        val updated = transform(existing).copy(updatedAt = clock.nowMillis())
        publish(_stickers.value.map { if (it.id == id) updated else it })
        return AppResult.Success(updated)
    }

    private fun publish(list: List<Sticker>) {
        _stickers.value = list
        _pendingCount.value = list.count { it.status == StickerStatus.PENDING }
    }
}

/** Демо-история агента: сообщения, трейсы, артефакты и ходы. */
class MockAgentRepository @Inject constructor(
    private val clock: ClockProvider,
) : AgentRepository {

    private val messageCounter = AtomicInteger(100)
    private val _messages = MutableStateFlow(MockFixtures.chatHistory)
    private val _traces = MutableStateFlow(MockFixtures.toolTraces)
    private val _artifacts = MutableStateFlow(MockFixtures.artifacts)
    private val _turns = MutableStateFlow(MockFixtures.turns)

    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    override val traces: StateFlow<List<ToolTrace>> = _traces.asStateFlow()

    override val artifacts: StateFlow<List<ArtifactCard>> = _artifacts.asStateFlow()

    override val turns: StateFlow<List<AgentTurn>> = _turns.asStateFlow()

    override suspend fun appendUserMessage(text: String, turnId: String): ChatMessage {
        val now = clock.nowMillis()
        val message =
            ChatMessage(
                id = "msg_${messageCounter.incrementAndGet()}",
                role = ChatRole.USER,
                text = text,
                timestamp = now,
                turnId = turnId,
            )
        _messages.update { it + message }
        _turns.update {
            it + AgentTurn(id = turnId, userText = text, status = TurnStatus.RUNNING, startedAt = now)
        }
        return message
    }

    override suspend fun appendMessage(message: ChatMessage) {
        _messages.update { list -> list.filterNot { it.id == message.id } + message }
    }

    override suspend fun upsertTurn(turn: AgentTurn) {
        _turns.update { list -> list.filterNot { it.id == turn.id } + turn }
    }

    override suspend fun upsertTrace(trace: ToolTrace) {
        _traces.update { list -> list.filterNot { it.id == trace.id } + trace }
    }

    override suspend fun upsertArtifact(card: ArtifactCard) {
        _artifacts.update { list -> list.filterNot { it.id == card.id } + card }
    }

    override suspend fun clearHistory() {
        _messages.value = emptyList()
        _traces.value = emptyList()
        _artifacts.value = emptyList()
        _turns.value = emptyList()
    }

    /** Внутренний помощник для демо-сценариев: фиксирует ответ ассистента. */
    fun appendAssistantMessage(text: String, turnId: String, source: AgentSource? = AgentSource.LOCAL): ChatMessage {
        val message =
            ChatMessage(
                id = "msg_${messageCounter.incrementAndGet()}",
                role = ChatRole.ASSISTANT,
                text = text,
                timestamp = clock.nowMillis(),
                source = source,
                turnId = turnId,
            )
        _messages.update { it + message }
        _turns.update { turns ->
            turns.map { turn ->
                if (turn.id == turnId) turn.copy(assistantText = text, source = source, status = TurnStatus.DONE) else turn
            }
        }
        return message
    }
}

/** Демо-репозиторий компаньона: обёртка над BLE-клиентом + конфиг кнопок/экрана. */
class MockCompanionRepository @Inject constructor(
    private val ble: MockCompanionBleClient,
    private val clock: ClockProvider,
) : CompanionRepository {

    private val _buttonProfile = MutableStateFlow(CompanionButtonProfile.THREE_BUTTONS)
    private val _brightness = MutableStateFlow(3)
    private val _screenTimeoutSec = MutableStateFlow(30)

    override val linkState: StateFlow<CompanionLinkState> = ble.state

    override val device = ble.device

    override val scanResults = ble.scanResults

    override val preview = ble.lastPreview

    override val buttonProfile: StateFlow<CompanionButtonProfile> = _buttonProfile.asStateFlow()

    override val brightness: StateFlow<Int> = _brightness.asStateFlow()

    override val screenTimeoutSec: StateFlow<Int> = _screenTimeoutSec.asStateFlow()

    override val events: Flow<com.potslab.potsy.core.model.BleEvent> = ble.events

    override suspend fun startScan() {
        ble.scan()
    }

    override suspend fun pair(deviceId: String, code: String): AppResult<com.potslab.potsy.core.model.CompanionDevice> {
        val result = ble.pair(deviceId, code)
        if (result is AppResult.Success) {
            ble.sendUiState(
                ble.lastPreview.value.copy(
                    link = CompanionLinkState.LINKED,
                    title = "Связано",
                    subtitle = "Устройство ${result.value.name} привязано",
                    clockEpochSec = clock.nowMillis() / 1000,
                )
            )
        }
        return result
    }

    override suspend fun forget() {
        ble.forget()
    }

    override suspend fun updateConfig(
        profile: CompanionButtonProfile?,
        brightness: Int?,
        screenTimeoutSec: Int?,
    ) {
        val nextProfile = profile ?: _buttonProfile.value
        val nextBrightness = brightness ?: _brightness.value
        val nextTimeout = screenTimeoutSec ?: _screenTimeoutSec.value
        _buttonProfile.value = nextProfile
        _brightness.value = nextBrightness
        _screenTimeoutSec.value = nextTimeout
        ble.updateConfig(nextProfile, nextBrightness, nextTimeout, "cyan")
        ble.sendUiState(
            ble.lastPreview.value.copy(
                subtitle = "Яркость $nextBrightness/5 • экран ${nextTimeout}с",
            )
        )
    }

    override suspend fun findDevice() {
        ble.findDevice()
        ble.sendUiState(ble.lastPreview.value.copy(title = "Поиск устройства", subtitle = "Устройство отзывается…"))
    }

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> = ble.requestOtaInfo()

    override suspend fun reboot() {
        ble.rebootDevice()
    }
}
