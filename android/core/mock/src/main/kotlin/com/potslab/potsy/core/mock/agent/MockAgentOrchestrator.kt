package com.potslab.potsy.core.mock.agent

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.ArtifactType
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.PendingConfirmation
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.ToolCallStatus
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow

/**
 * Демо-оркестратор агента: потоковые дельты (25 мс/токен), сценарии трейсов
 * инструментов, артефакты, предпросмотр звонка и предложение стикера.
 */
class MockAgentOrchestrator @Inject constructor(
    private val clock: ClockProvider,
    private val repository: AgentRepository,
) : AgentOrchestrator {

    private val turnCounter = AtomicInteger(0)
    private val cancelledTurns = ConcurrentHashMap.newKeySet<String>()

    override fun activeProfile(): RoutingProfile = RoutingProfile.LOCAL_CLOUD

    override fun send(text: String, chips: List<ContextChip>): Flow<AgentEvent> =
        flow {
            val turnId = "turn_${turnCounter.incrementAndGet()}"
            if (text.isNotBlank()) repository.appendUserMessage(text.trim(), turnId)
            val lower = text.lowercase()
            when {
                lower.contains("сравн") || lower.contains("таблиц") -> comparisonScenario(turnId, text, chips)
                lower.contains("столик") ||
                    lower.contains("позвон") ||
                    lower.contains("ресторан") ||
                    lower.contains("брон") -> callScenario(turnId, text, chips)
                else -> answerScenario(turnId, text, chips)
            }
        }

    override fun confirmTool(callId: String): Flow<AgentEvent> =
        flow {
            val turnId = "turn_confirm_$callId"
            emit(
                AgentEvent.ToolStarted(
                    turnId = turnId,
                    traceId = "tr_${turnId}_confirm",
                    name = "phone_confirm_call",
                    argumentsJson = """{"confirmationId":"$callId"}""",
                )
            )
            delay(160)
            emit(
                AgentEvent.ToolFinished(
                    turnId = turnId,
                    traceId = "tr_${turnId}_confirm",
                    name = "phone_confirm_call",
                    status = ToolCallStatus.SUCCEEDED,
                    durationMs = 620,
                    resultPreview = "Звонок подтверждён: столик на 20:00 в «Пряном»",
                )
            )
            val answer = "Подтверждаю звонок: столик на двоих на 20:00 в «Пряном» забронирован. Жду подтверждение ресторана в ленте."
            emitTokens(turnId, answer)
            emit(AgentEvent.Done(turnId, answer, AgentSource.LOCAL))
        }

    override fun cancelTurn(turnId: String) {
        cancelledTurns.add(turnId)
    }

    override fun askAbout(recordingId: String): Flow<AgentEvent> =
        flow {
            val turnId = "turn_${turnCounter.incrementAndGet()}"
            val recording = MockFixtures.recordingById(recordingId)
            if (recording == null) {
                emit(AgentEvent.Error(turnId, "Запись не найдена: $recordingId"))
                return@flow
            }
            runTool(
                turnId = turnId,
                traceId = "tr_${turnId}_search",
                name = "search_transcripts",
                argsJson = """{"recordingId":"$recordingId"}""",
                delayMs = 110,
                durationMs = 340,
                result = "Найдено сегментов: ${MockFixtures.segmentsFor(recordingId).size}",
            )
            recording.vaultPath?.let { path ->
                runTool(
                    turnId = turnId,
                    traceId = "tr_${turnId}_vault",
                    name = "vault_read_note",
                    argsJson = """{"path":"$path"}""",
                    delayMs = 90,
                    durationMs = 210,
                    result = "Заметка «${recording.title}» прочитана",
                )
            }
            val answer = "Запись «${recording.title}»: ${recording.summary}"
            emitTokens(turnId, answer)
            emit(
                AgentEvent.Artifact(
                    turnId,
                    ArtifactCard(
                        id = "art_${turnId}_summary",
                        type = ArtifactType.MARKDOWN,
                        title = "Саммари: ${recording.title}",
                        subtitle = "Источник • ${recording.source.name}",
                        markdown = buildRecordingSummary(recordingId),
                        createdAt = clock.nowMillis(),
                    ),
                )
            )
            emit(AgentEvent.Done(turnId, answer, AgentSource.LOCAL))
        }

    private suspend fun FlowCollector<AgentEvent>.callScenario(
        turnId: String,
        text: String,
        chips: List<ContextChip>,
    ) {
        val sourceHint = if (chips.isNotEmpty()) " (учитываю чипы: ${chips.joinToString { it.label }})" else ""
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_1",
            name = "search_transcripts",
            argsJson = """{"query":"столик","limit":10}""",
            delayMs = 120,
            durationMs = 420,
            result = "Найдено 3 записи, лучшая — «Заказ столика в «Пряном»»$sourceHint",
        )
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_2",
            name = "vault_read_note",
            argsJson = """{"path":"Meetings/2026-12-21-restaurant.md"}""",
            delayMs = 90,
            durationMs = 260,
            result = "«Пряный», стол на двоих на 20:00, у окна, депозит 1 000 ₽",
        )
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_3",
            name = "calendar_find_free_slots",
            argsJson = """{"day":"2026-12-21","duration_min":120}""",
            delayMs = 100,
            durationMs = 310,
            result = "Свободно окно 19:30–22:00",
        )
        val confirmationId = "conf_${turnId}_call"
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_4",
            name = "phone_prepare_call",
            argsJson =
                """{"contact":"Ресторан «Пряный»","phone":"+7 (495) 120-20-20",""" +
                    """"goal":"Забронировать столик на двоих на 20:00","at":"2026-12-21T20:00:00+03:00"}""",
            delayMs = 140,
            durationMs = 480,
            result = "Звонок подготовлен и ждёт подтверждения пользователя",
            pendingConfirmation =
                PendingConfirmation(
                    toolCallId = confirmationId,
                    toolName = "phone_prepare_call",
                    description = "Позвонить в «Ресторан «Пряный»» и забронировать столик на двоих на 20:00",
                    argumentsJson = """{"contact":"Ресторан «Пряный»","goal":"Забронировать столик на 20:00"}""",
                    dangerLevel = PermissionLevel.ASK,
                ),
        )
        val answer =
            "Проверил записи и календарь: в «Пряном» есть стол на 20:00 у окна. " +
                "Подготовил звонок — подтвердите, и агент подтвердит бронь. Депозит 1 000 ₽."
        emitTokens(turnId, answer)
        emit(
            AgentEvent.Artifact(
                turnId,
                ArtifactCard(
                    id = "art_${turnId}_plan",
                    type = ArtifactType.PLAN,
                    title = "План звонка в «Пряный»",
                    subtitle = "Цель: бронь столика на 20:00",
                    markdown =
                        """
                        ## План звонка
                        1. Поприветствовать администратора и назвать имя.
                        2. Уточнить столик на двоих на 20:00 у окна.
                        3. Подтвердить депозит 1 000 ₽ и время.
                        4. Зафиксировать бронь и попросить подтверждение.

                        > Запрос: ${text.take(80)}
                        """.trimIndent(),
                    createdAt = clock.nowMillis(),
                ),
            )
        )
        emit(
            AgentEvent.CallPreview(
                turnId = turnId,
                draft =
                    CallDraft(
                        id = "call_draft_${turnId}",
                        contactName = "Ресторан «Пряный»",
                        phoneNumber = "+7 (495) 120-20-20",
                        goal = "Забронировать столик на двоих на 20:00",
                        scheduledAt = MockFixtures.DINNER_AT,
                    ),
                confirmationId = confirmationId,
            )
        )
        val proposal =
            MockFixtures.stickerById("stk_101")?.copy(
                id = "stk_${turnId}_call",
                status = StickerStatus.PENDING,
                title = "Подтвердить бронь в «Пряном»",
                subtitle = "Столик на 20:00, ждёт подтверждения",
                createdAt = clock.nowMillis(),
                updatedAt = clock.nowMillis(),
            )
                ?: Sticker(
                    id = "stk_${turnId}_call",
                    type = StickerType.CALL_DRAFT,
                    title = "Подтвердить бронь в «Пряном»",
                    subtitle = "Столик на 20:00",
                    confidence = 0.87f,
                    createdAt = clock.nowMillis(),
                )
        emit(AgentEvent.StickerProposal(turnId, proposal))
        emit(AgentEvent.Done(turnId, answer, AgentSource.LOCAL))
    }

    private suspend fun FlowCollector<AgentEvent>.comparisonScenario(
        turnId: String,
        text: String,
        chips: List<ContextChip>,
    ) {
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_1",
            name = "vault_search",
            argsJson = """{"query":"локальные модели"}""",
            delayMs = 100,
            durationMs = 300,
            result = "Найдено 4 заметки: Qwen3, Gemma-3, Phi-4-mini",
        )
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_2",
            name = "search_transcripts",
            argsJson = """{"query":"модели","limit":5}""",
            delayMs = 90,
            durationMs = 240,
            result = "Упоминания в 2 записях: планёрка и встреча с инвестором",
        )
        val answer = "Собрал сравнительную таблицу локальных моделей: Qwen3 1.7B — баланс, Gemma-3 1B — скорость, Phi-4-mini — сложные задачи."
        emitTokens(turnId, answer)
        emit(
            AgentEvent.Artifact(
                turnId,
                ArtifactCard(
                    id = "art_${turnId}_table",
                    type = ArtifactType.COMPARISON_TABLE,
                    title = "Сравнение локальных моделей",
                    subtitle = if (chips.isEmpty()) "LiteRT-LM" else "Контекст: ${chips.joinToString { it.label }}",
                    markdown =
                        """
                        | Модель | Размер | RAM | Инструменты | Сценарий |
                        |---|---|---|---|---|
                        | Qwen3 1.7B | 1.1 ГБ | 2.4 ГБ | да | основной агент |
                        | Gemma-3 1B | 760 МБ | 1.8 ГБ | да | фоновые саммари |
                        | Phi-4-mini | 2.2 ГБ | 4.2 ГБ | да | сложные задачи |

                        > Запрос: ${text.take(80)}
                        """.trimIndent(),
                    createdAt = clock.nowMillis(),
                ),
            )
        )
        emit(AgentEvent.Done(turnId, answer, AgentSource.LOCAL))
    }

    private suspend fun FlowCollector<AgentEvent>.answerScenario(
        turnId: String,
        text: String,
        chips: List<ContextChip>,
    ) {
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_1",
            name = "search_transcripts",
            argsJson = """{"query":"${text.take(40).replace("\"", "")}","limit":5}""",
            delayMs = 100,
            durationMs = 280,
            result = "Найдено 2 релевантные записи",
        )
        runTool(
            turnId = turnId,
            traceId = "tr_${turnId}_2",
            name = "vault_read_note",
            argsJson = """{"path":"Daily/2026-12-21.md"}""",
            delayMs = 80,
            durationMs = 190,
            result = "Итоги дня 21 декабря прочитаны",
        )
        val answer =
            "Разобрал запрос «${text.trim().take(60)}»: сегодня 7 записей, 148 минут аудио и 6 стикеров. " +
                "Главное — бронь столика на 20:00 и план релиза 0.1.0."
        emitTokens(turnId, answer)
        if (text.contains("напомн", ignoreCase = true) || text.contains("задач", ignoreCase = true)) {
            val task =
                MockFixtures.stickerById("stk_106")?.copy(
                    id = "stk_${turnId}_task",
                    status = StickerStatus.PENDING,
                    title = "Напомнить: ${text.trim().take(48)}",
                    createdAt = clock.nowMillis(),
                    updatedAt = clock.nowMillis(),
                )
            if (task != null) emit(AgentEvent.StickerProposal(turnId, task))
        }
        emit(AgentEvent.Done(turnId, answer, AgentSource.LOCAL))
    }

    private suspend fun FlowCollector<AgentEvent>.runTool(
        turnId: String,
        traceId: String,
        name: String,
        argsJson: String,
        delayMs: Long,
        durationMs: Long,
        result: String,
        pendingConfirmation: PendingConfirmation? = null,
    ) {
        emit(AgentEvent.ToolStarted(turnId, traceId, name, argsJson))
        delay(delayMs)
        emit(
            AgentEvent.ToolFinished(
                turnId = turnId,
                traceId = traceId,
                name = name,
                status = ToolCallStatus.SUCCEEDED,
                durationMs = durationMs,
                resultPreview = result,
                pendingConfirmation = pendingConfirmation,
            )
        )
    }

    private suspend fun FlowCollector<AgentEvent>.emitTokens(turnId: String, answer: String) {
        val words = answer.split(" ")
        words.forEachIndexed { index, word ->
            if (cancelledTurns.contains(turnId)) return
            val chunk = if (index == 0) word else " $word"
            emit(AgentEvent.Delta(turnId, chunk))
            delay(25)
        }
    }

    private fun buildRecordingSummary(recordingId: String): String {
        val recording = MockFixtures.recordingById(recordingId) ?: return ""
        val segments = MockFixtures.segmentsFor(recordingId)
        return buildString {
            appendLine("## ${recording.title}")
            appendLine(recording.summary)
            appendLine()
            if (segments.isNotEmpty()) {
                appendLine("### Ключевые реплики")
                segments.take(4).forEach { appendLine("- **${it.speaker.name}**: ${it.text}") }
            }
        }.trim()
    }
}
