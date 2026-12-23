package com.potslab.potsy.prod.audio

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CalendarEventDraft
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.QuoteCard
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerDraft
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TaskItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Результат авто-саммари и извлечения стикеров (docs/05 §8.1–8.2). */
sealed class SummaryResult {
    data class Success(
        val summary: MeetingSummary,
        val stickers: List<Sticker>,
    ) : SummaryResult()

    data class Unavailable(val reason: String) : SummaryResult()
}

fun interface SessionSummarizer {
    suspend fun generate(sessionId: String, transcriptText: String): SummaryResult
}

/**
 * Авто-саммари записанной сессии и предложения стикеров через фоновую LLM-модель
 * (`backgroundLlmConfig`) по строгим JSON-схемам docs/05 §8.1/8.2: один повтор «исправь JSON»,
 * фильтр `confidence ≥ 0.5`, лимиты 7 тезисов и 12 стикеров, устойчивость к таймаутам,
 * ошибкам и Air-Gap (→ [SummaryResult.Unavailable]).
 */
class SessionSummaryGenerator(
    private val llm: LlmProvider,
    private val configStore: AiProviderConfigStore,
    private val clock: ClockProvider,
    private val timeoutMs: Long = DEFAULT_TIMEOUT_MS,
) : SessionSummarizer {

    private val strictJson = Json {
        ignoreUnknownKeys = false
        isLenient = false
        allowTrailingComma = false
        explicitNulls = true
    }

    override suspend fun generate(sessionId: String, transcriptText: String): SummaryResult {
        val text = transcriptText.trim()
        if (text.isEmpty()) return SummaryResult.Unavailable(REASON_EMPTY)
        val config = configStore.llmConfig(main = false)
        val summary = requestSummary(config, text) ?: return SummaryResult.Unavailable(REASON_MODEL)
        val generatedAt = clock.nowMillis()
        val stickers = requestStickers(config, text, sessionId, generatedAt).orEmpty()
        return SummaryResult.Success(
            summary = MeetingSummary(
                title = summary.title.trim(),
                summary = summary.summary.trim(),
                bullets = summary.bullets.map { it.trim() }.filter { it.isNotEmpty() },
                actionItems = summary.actionItems.map { it.trim() }.filter { it.isNotEmpty() },
                generatedAt = generatedAt,
            ),
            stickers = stickers,
        )
    }

    private suspend fun requestSummary(config: com.potslab.potsy.core.model.LlmProviderConfig, transcriptText: String): SummaryJson? {
        val messages =
            listOf(
                systemMessage(SUMMARY_SYSTEM_PROMPT),
                userMessage("Стенограмма:\n$transcriptText"),
            )
        return requestValidJson(messages, config) { raw ->
            val dto = strictJson.decodeFromString(SummaryJson.serializer(), raw)
            if (!validSummary(dto)) null else dto
        }
    }

    private suspend fun requestStickers(
        config: com.potslab.potsy.core.model.LlmProviderConfig,
        transcriptText: String,
        sessionId: String,
        now: Long,
    ): List<Sticker>? {
        val messages =
            listOf(
                systemMessage(STICKERS_SYSTEM_PROMPT),
                userMessage("Стенограмма:\n$transcriptText"),
            )
        val dto =
            requestValidJson(messages, config) { raw ->
                val list = strictJson.decodeFromString(StickerListJson.serializer(), raw)
                if (!validStickers(list)) null else list
            } ?: return null
        return dto.stickers
            .filter { it.confidence >= MIN_CONFIDENCE }
            .take(MAX_STICKERS)
            .mapIndexedNotNull { index, item -> toSticker(item, sessionId, index + 1, now) }
    }

    private suspend fun <T> requestValidJson(
        messages: List<ChatMessage>,
        config: com.potslab.potsy.core.model.LlmProviderConfig,
        parse: (String) -> T?,
    ): T? {
        val first = complete(messages, config) ?: return null
        runCatching { parse(extractJsonObject(first)) }.getOrNull()?.let { return it }
        val retryMessages =
            messages +
                ChatMessage(
                    id = "msg_retry_${clock.nowMillis()}",
                    role = ChatRole.ASSISTANT,
                    text = first,
                    timestamp = clock.nowMillis(),
                ) +
                userMessage(RETRY_PROMPT)
        val second = complete(retryMessages, config) ?: return null
        return runCatching { parse(extractJsonObject(second)) }.getOrNull()
    }

    private suspend fun complete(
        messages: List<ChatMessage>,
        config: com.potslab.potsy.core.model.LlmProviderConfig,
    ): String? {
        val result =
            withTimeoutOrNull(timeoutMs) {
                val builder = StringBuilder()
                var error: String? = null
                try {
                    llm.streamChat(messages, emptyList(), config).collect { event ->
                        when (event) {
                            is LlmStreamEvent.Token -> builder.append(event.text)
                            is LlmStreamEvent.Done -> {
                                val full = event.fullText.ifBlank { builder.toString() }
                                builder.setLength(0)
                                builder.append(full)
                            }
                            is LlmStreamEvent.Error -> error = event.message
                            is LlmStreamEvent.ToolCallRequest -> Unit
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Throwable) {
                    error = e.message ?: "Ошибка модели"
                }
                if (error != null) null else builder.toString().takeIf { it.isNotBlank() }
            }
        return result
    }

    private fun extractJsonObject(raw: String): String {
        var text = raw.trim()
        if (text.startsWith("```")) {
            text =
                text.removePrefix("```json").removePrefix("```")
                    .let { body ->
                        val end = body.lastIndexOf("```")
                        if (end >= 0) body.substring(0, end) else body
                    }
                    .trim()
        }
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start >= 0 && end > start) text.substring(start, end + 1) else text
    }

    private fun validSummary(dto: SummaryJson): Boolean {
        if (dto.title.isBlank() || dto.title.length > 120) return false
        if (dto.summary.isBlank() || dto.summary.length > 2000) return false
        if (dto.bullets.size > 7) return false
        if (dto.bullets.any { it.length > 300 }) return false
        if (dto.actionItems.size > 7) return false
        if (dto.actionItems.any { it.length > 300 }) return false
        return true
    }

    private fun validStickers(dto: StickerListJson): Boolean {
        if (dto.stickers.size > MAX_STICKERS) return false
        return dto.stickers.all { item ->
            val type = StickerType.entries.firstOrNull { it.name == item.type } ?: return@all false
            if (item.title.isBlank() || item.title.length > 120) return@all false
            if (item.subtitle.length > 200) return@all false
            if (item.confidence < 0.0 || item.confidence > 1.0) return@all false
            if (item.sourceQuote != null && item.sourceQuote.length > 300) return@all false
            if (item.type == type.name && item.contactName != null && item.contactName.length > 200) return@all false
            if (item.callDraft != null && (item.callDraft.contactName.isBlank() || item.callDraft.goal.isBlank())) {
                return@all false
            }
            if (item.calendarEvent != null && item.calendarEvent.startAt <= 0L) return@all false
            if (item.quote != null && item.quote.text.isBlank()) return@all false
            true
        }
    }

    private fun toSticker(item: StickerJson, sessionId: String, index: Int, now: Long): Sticker? {
        val type = StickerType.entries.firstOrNull { it.name == item.type } ?: return null
        val id = "stk_${sessionId}_$index"
        return Sticker(
            id = id,
            type = type,
            status = StickerStatus.PENDING,
            title = item.title.trim(),
            subtitle = item.subtitle.trim(),
            confidence = item.confidence.toFloat().coerceIn(0f, 1f),
            recordingId = sessionId,
            createdAt = now,
            updatedAt = now,
            task =
                item.task?.let { task ->
                    TaskItem(
                        id = "task_${sessionId}_$index",
                        title = item.title.trim(),
                        dueAt = task.dueAt,
                        priority = task.priority?.takeIf { it in PRIORITIES } ?: "normal",
                    )
                },
            calendarEvent =
                item.calendarEvent?.let { event ->
                    CalendarEventDraft(
                        id = "cal_${sessionId}_$index",
                        title = item.title.trim(),
                        startAt = event.startAt,
                        endAt = event.endAt ?: event.startAt,
                        location = event.location,
                        notes = event.notes,
                    )
                },
            promise =
                item.promise?.let { promise ->
                    PromiseItem(
                        id = "prom_${sessionId}_$index",
                        text = item.title.trim(),
                        dueAt = promise.dueAt,
                        contact = promise.contact,
                    )
                },
            callDraft =
                item.callDraft?.let { call ->
                    CallDraft(
                        id = "call_${sessionId}_$index",
                        contactName = call.contactName.trim(),
                        phoneNumber = call.phoneNumber ?: item.contactPhone,
                        goal = call.goal.trim(),
                        scheduledAt = call.scheduledAt,
                        mode = CallMode.SIP_VOIP,
                    )
                },
            quote =
                item.quote?.let { quote ->
                    QuoteCard(
                        id = "quote_${sessionId}_$index",
                        text = quote.text.trim(),
                        author = quote.author,
                        context = quote.context,
                    )
                },
            contactName = item.contactName,
            contactPhone = item.contactPhone,
            notePath = item.notePath,
            sourceQuote = item.sourceQuote,
            draft = StickerDraft(title = item.title.trim(), subtitle = item.subtitle.trim()),
        )
    }

    private fun systemMessage(text: String): ChatMessage =
        ChatMessage(
            id = "sys_${clock.nowMillis()}_${idCounter++}",
            role = ChatRole.SYSTEM,
            text = text,
            timestamp = clock.nowMillis(),
        )

    private fun userMessage(text: String): ChatMessage =
        ChatMessage(
            id = "usr_${clock.nowMillis()}_${idCounter++}",
            role = ChatRole.USER,
            text = text,
            timestamp = clock.nowMillis(),
        )

    private var idCounter = 0

    companion object {
        const val DEFAULT_TIMEOUT_MS = 20_000L
        const val MIN_CONFIDENCE = 0.5
        const val MAX_STICKERS = 12
        const val REASON_EMPTY = "пустая стенограмма"
        const val REASON_MODEL = "модель недоступна"
        private val PRIORITIES = setOf("low", "normal", "high")

        private const val RETRY_PROMPT =
            "Ответ не соответствует схеме. Верни строго один валидный JSON-объект по схеме, без Markdown и пояснений."

        private const val SUMMARY_SYSTEM_PROMPT =
            """Ты — Potsy, локальный ассистент. Составь саммари стенограммы встречи на языке диалога.
Опирайся только на текст стенограммы. Не придумывай факты, имена, суммы и даты.
Верни строго один JSON-объект без Markdown и пояснений по схеме:
{"title": string, "summary": string, "bullets": string[0..7], "action_items": string[0..7]}
- title: короткий заголовок (до 80 символов).
- summary: 2–5 предложений о сути.
- bullets: ключевые тезисы, по одному в строке (до 7).
- action_items: только явные договорённости/поручения из текста; иначе [].
Поля title, summary, bullets, action_items обязательны; других полей быть не должно."""

        private const val STICKERS_SYSTEM_PROMPT =
            """Ты — Potsy. По стенограмме найди предложения действий для пользователя.
Типы: TASK (задача/напоминание), CALENDAR_EVENT (событие с датой/временем),
NOTE_IDEA (идея/заметка), CONTACT (новый контакт или человек с именем/телефоном),
PROMISE (обещание пользователя «я сделаю…»), CALL_DRAFT (нужно позвонить: кому и зачем),
QUOTE (сильная цитата/фраза дня).
Не выдумывай: каждое поле должно опираться на текст. confidence — 0..1 (ниже 0.5 — не предлагай).
Верни строго один JSON-объект без Markdown и пояснений по схеме:
{"stickers": [{"type": "TASK|CALENDAR_EVENT|NOTE_IDEA|CONTACT|PROMISE|CALL_DRAFT|QUOTE",
"title": string, "subtitle": string, "confidence": number, "source_quote": string,
"task": {"due_at": integer|null, "priority": "low|normal|high"},
"calendar_event": {"start_at": integer, "end_at": integer|null, "location": string|null, "notes": string|null},
"promise": {"due_at": integer|null, "contact": string|null},
"call_draft": {"contact_name": string, "phone_number": string|null, "goal": string, "scheduled_at": integer|null},
"quote": {"text": string, "author": string|null, "context": string|null},
"contact_name": string|null, "contact_phone": string|null, "note_path": string|null}]}
Максимум 12 стикеров. Поля type, title, subtitle, confidence обязательны; других полей быть не должно."""
    }
}

@Serializable
internal data class SummaryJson(
    val title: String,
    val summary: String,
    val bullets: List<String>,
    @SerialName("action_items") val actionItems: List<String>,
)

@Serializable
internal data class StickerListJson(
    val stickers: List<StickerJson>,
)

@Serializable
internal data class StickerJson(
    val type: String,
    val title: String,
    val subtitle: String,
    val confidence: Double,
    @SerialName("source_quote") val sourceQuote: String? = null,
    val task: TaskJson? = null,
    @SerialName("calendar_event") val calendarEvent: CalendarEventJson? = null,
    val promise: PromiseJson? = null,
    @SerialName("call_draft") val callDraft: CallDraftJson? = null,
    val quote: QuoteJson? = null,
    @SerialName("contact_name") val contactName: String? = null,
    @SerialName("contact_phone") val contactPhone: String? = null,
    @SerialName("note_path") val notePath: String? = null,
)

@Serializable
internal data class TaskJson(
    @SerialName("due_at") val dueAt: Long? = null,
    val priority: String? = null,
)

@Serializable
internal data class CalendarEventJson(
    @SerialName("start_at") val startAt: Long,
    @SerialName("end_at") val endAt: Long? = null,
    val location: String? = null,
    val notes: String? = null,
)

@Serializable
internal data class PromiseJson(
    @SerialName("due_at") val dueAt: Long? = null,
    val contact: String? = null,
)

@Serializable
internal data class CallDraftJson(
    @SerialName("contact_name") val contactName: String,
    @SerialName("phone_number") val phoneNumber: String? = null,
    val goal: String,
    @SerialName("scheduled_at") val scheduledAt: Long? = null,
)

@Serializable
internal data class QuoteJson(
    val text: String,
    val author: String? = null,
    val context: String? = null,
)
