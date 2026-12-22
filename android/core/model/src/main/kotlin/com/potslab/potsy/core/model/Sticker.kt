package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class StickerType(val label: String) {
    TASK("Задача"),
    CALENDAR_EVENT("Событие"),
    NOTE_IDEA("Заметка"),
    CONTACT("Контакт"),
    PROMISE("Обещание"),
    CALL_DRAFT("Звонок"),
    QUOTE("Цитата"),
}

@Serializable
enum class StickerStatus { PENDING, ACCEPTED, DECLINED, ARCHIVED }

@Serializable
data class StickerDraft(
    val title: String,
    val subtitle: String = "",
    val details: Map<String, String> = emptyMap(),
)

@Serializable
data class TaskItem(
    val id: String,
    val title: String,
    val dueAt: Long? = null,
    val priority: String = "normal",
    val done: Boolean = false,
)

@Serializable
data class PromiseItem(
    val id: String,
    val text: String,
    val dueAt: Long? = null,
    val contact: String? = null,
    val fulfilled: Boolean = false,
)

@Serializable
data class CalendarEventDraft(
    val id: String,
    val title: String,
    val startAt: Long,
    val endAt: Long,
    val location: String? = null,
    val notes: String? = null,
)

@Serializable
data class CallDraft(
    val id: String,
    val contactName: String,
    val phoneNumber: String? = null,
    val goal: String,
    val scheduledAt: Long? = null,
    /** Режим, выбранный пользователем в UI (SIM — ACTION_CALL, VoIP/SIP — движок Режима A). */
    val mode: CallMode = CallMode.SIP_VOIP,
)

@Serializable
data class QuoteCard(
    val id: String,
    val text: String,
    val author: String? = null,
    val context: String? = null,
)

@Serializable
data class Sticker(
    val id: String,
    val type: StickerType,
    val status: StickerStatus = StickerStatus.PENDING,
    val title: String,
    val subtitle: String = "",
    val confidence: Float = 0.8f,
    val recordingId: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = createdAt,
    val task: TaskItem? = null,
    val calendarEvent: CalendarEventDraft? = null,
    val promise: PromiseItem? = null,
    val callDraft: CallDraft? = null,
    val quote: QuoteCard? = null,
    val contactName: String? = null,
    val contactPhone: String? = null,
    val notePath: String? = null,
    val sourceQuote: String? = null,
    val draft: StickerDraft = StickerDraft(title, subtitle),
)
