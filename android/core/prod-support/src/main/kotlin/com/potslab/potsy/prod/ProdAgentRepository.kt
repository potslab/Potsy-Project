package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.database.dao.ChatMessageDao
import com.potslab.potsy.core.database.dao.ToolCallDao
import com.potslab.potsy.core.database.entity.ChatMessageEntity
import com.potslab.potsy.core.database.entity.ToolCallEntity
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TurnStatus
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.serialization.encodeToString

/**
 * Prod-история агента в Room: сообщения — `chat_messages`, трейсы — `tool_calls`,
 * ходы и артефакты — JSON-строки в `chat_messages` со служебным префиксом id
 * (схема БД не меняется, версия остаётся 2).
 */
class ProdAgentRepository(
    private val chatDao: ChatMessageDao,
    private val toolCallDao: ToolCallDao,
    private val clock: ClockProvider,
    dispatchers: DispatcherProvider = AppDispatchers,
) : AgentRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val messageCounter = AtomicInteger(0)

    override val messages: StateFlow<List<ChatMessage>> =
        chatDao
            .observeAll()
            .map { rows ->
                rows.filterNot { it.id.startsWith(META_PREFIX) }
                    .map { it.toModel() }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val traces: StateFlow<List<ToolTrace>> =
        toolCallDao
            .observeAll()
            .map { rows -> rows.map { it.toTrace() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val artifacts: StateFlow<List<ArtifactCard>> =
        chatDao
            .observeAll()
            .map { rows ->
                rows.filter { it.id.startsWith(ARTIFACT_PREFIX) }
                    .mapNotNull { row -> decodeOrNull(ArtifactCard.serializer(), row.text) }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val turns: StateFlow<List<AgentTurn>> =
        chatDao
            .observeAll()
            .map { rows ->
                rows.filter { it.id.startsWith(TURN_PREFIX) }
                    .mapNotNull { row -> decodeOrNull(AgentTurn.serializer(), row.text) }
            }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override suspend fun appendUserMessage(text: String, turnId: String): ChatMessage {
        val now = clock.nowMillis()
        // UI (CoreAgentViewModel) уже пишет user-сообщение перед вызовом оркестратора;
        // не плодим дубль, если тот же текст пришёл от соседнего turnId в пределах окна.
        val latest = chatDao.latestUserMessage()
        val duplicate =
            latest != null &&
                latest.role == ChatRole.USER.name &&
                latest.text == text &&
                now - latest.timestamp in 0..USER_DEDUPE_WINDOW_MS
        val message =
            if (duplicate) {
                latest.toModel()
            } else {
                ChatMessage(
                    id = "msg_${now}_${messageCounter.incrementAndGet()}",
                    role = ChatRole.USER,
                    text = text,
                    timestamp = now,
                    turnId = turnId,
                ).also { chatDao.upsert(it.toEntity()) }
            }
        val turn =
            AgentTurn(
                id = turnId,
                userText = text,
                status = TurnStatus.RUNNING,
                startedAt = now,
            )
        chatDao.upsert(
            ChatMessageEntity(
                id = TURN_PREFIX + turnId,
                role = ChatRole.SYSTEM.name,
                text = ProdJson.encodeToString(AgentTurn.serializer(), turn),
                timestamp = now,
                turnId = turnId,
            )
        )
        return message
    }

    override suspend fun appendMessage(message: ChatMessage) {
        if (message.id.startsWith(META_PREFIX)) return
        chatDao.upsert(message.toEntity())
    }

    override suspend fun upsertTurn(turn: AgentTurn) {
        chatDao.upsert(
            ChatMessageEntity(
                id = TURN_PREFIX + turn.id,
                role = ChatRole.SYSTEM.name,
                text = ProdJson.encodeToString(AgentTurn.serializer(), turn),
                timestamp = turn.startedAt,
                turnId = turn.id,
            )
        )
    }

    override suspend fun upsertTrace(trace: ToolTrace) {
        toolCallDao.upsert(
            ToolCallEntity(
                id = trace.id,
                turnId = trace.turnId,
                name = trace.name,
                argumentsJson = trace.argumentsJson,
                status = trace.status.name,
                resultJson = trace.resultPreview,
                startedAt = trace.startedAt,
                durationMs = trace.durationMs,
                requiresConfirmation = trace.status == ToolCallStatus.AWAITING_CONFIRMATION,
            )
        )
    }

    override suspend fun upsertArtifact(card: ArtifactCard) {
        chatDao.upsert(
            ChatMessageEntity(
                id = ARTIFACT_PREFIX + card.id,
                role = ChatRole.SYSTEM.name,
                text = ProdJson.encodeToString(ArtifactCard.serializer(), card),
                timestamp = card.createdAt,
                turnId = null,
            )
        )
    }

    override suspend fun clearHistory() {
        chatDao.clear()
        toolCallDao.clear()
    }

    private fun ChatMessage.toEntity(): ChatMessageEntity =
        ChatMessageEntity(
            id = id,
            role = role.name,
            text = text,
            timestamp = timestamp,
            source = source?.name,
            turnId = turnId,
            isStreaming = isStreaming,
        )

    private fun ChatMessageEntity.toModel(): ChatMessage =
        ChatMessage(
            id = id,
            role = runCatching { ChatRole.valueOf(role) }.getOrDefault(ChatRole.SYSTEM),
            text = text,
            timestamp = timestamp,
            source = source?.let { runCatching { AgentSource.valueOf(it) }.getOrNull() },
            turnId = turnId,
            isStreaming = isStreaming,
        )

    private fun ToolCallEntity.toTrace(): ToolTrace {
        val status = runCatching { ToolCallStatus.valueOf(status) }.getOrDefault(ToolCallStatus.PENDING)
        val preview = resultJson.orEmpty().take(160)
        return ToolTrace(
            id = id,
            turnId = turnId,
            name = name,
            summary = preview.ifBlank { name },
            status = status,
            startedAt = startedAt,
            durationMs = durationMs ?: 0L,
            argumentsJson = argumentsJson,
            resultPreview = preview,
        )
    }

    private fun <T> decodeOrNull(
        serializer: kotlinx.serialization.KSerializer<T>,
        raw: String,
    ): T? = runCatching { ProdJson.decodeFromString(serializer, raw) }.getOrNull()

    private companion object {
        const val META_PREFIX = "__meta_"
        const val TURN_PREFIX = "${META_PREFIX}turn__:"
        const val ARTIFACT_PREFIX = "${META_PREFIX}artifact__:"
        const val USER_DEDUPE_WINDOW_MS = 10_000L
    }
}
