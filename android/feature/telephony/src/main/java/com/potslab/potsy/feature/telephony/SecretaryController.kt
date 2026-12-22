package com.potslab.potsy.feature.telephony

import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerDraft
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TaskItem

enum class SecretaryStep { GREETING, ASK_NAME, ASK_PURPOSE, CONFIRM, FAREWELL, DONE }

data class SecretaryState(
    val callId: String,
    val step: SecretaryStep = SecretaryStep.GREETING,
    val callerName: String? = null,
    val purpose: String? = null,
    val notes: List<String> = emptyList(),
)

data class SecretaryReply(
    val state: SecretaryState,
    val text: String,
    val done: Boolean = false,
)

/**
 * Сценарий секретаря «Занят» (docs/07 §3.3): приветствие → кто звонит → цель →
 * подтверждение → саммари + стикеры. Чистая логика без Android/LLM — для Режима A
 * (полный дуплекс VoIP/SIP); в SIM-режиме аудио недоступно (Режим B).
 */
class SecretaryController(val settings: SecretarySettings) {
    fun greeting(): String = settings.greetingTemplate.ifBlank { DEFAULT_GREETING }

    fun start(callId: String): SecretaryReply {
        val state = SecretaryState(callId = callId, step = SecretaryStep.ASK_NAME)
        return SecretaryReply(state, "${greeting()} Подскажите, пожалуйста, как к вам обращаться?")
    }

    fun onCallerSpeech(state: SecretaryState, text: String): SecretaryReply {
        val clean = text.trim()
        val next = state.copy(notes = state.notes + clean)
        return when (state.step) {
            SecretaryStep.GREETING, SecretaryStep.ASK_NAME -> {
                val name = clean.ifEmpty { "Звонящий" }
                SecretaryReply(
                    next.copy(step = SecretaryStep.ASK_PURPOSE, callerName = name),
                    "Приятно познакомиться, $name. По какому вопросу вы звоните?",
                )
            }
            SecretaryStep.ASK_PURPOSE -> {
                val purpose = clean.ifEmpty { "не уточнена" }
                SecretaryReply(
                    next.copy(step = SecretaryStep.CONFIRM, purpose = purpose),
                    "Записал: $purpose. Всё верно, или хотите что-то добавить?",
                )
            }
            SecretaryStep.CONFIRM -> {
                val lower = clean.lowercase()
                if (lower.startsWith("нет") || lower.startsWith("не ")) {
                    SecretaryReply(next.copy(step = SecretaryStep.ASK_PURPOSE), "Хорошо, уточните, пожалуйста, суть вопроса.")
                } else {
                    val name = state.callerName ?: "Звонящий"
                    val purpose = state.purpose ?: "цель звонка"
                    SecretaryReply(
                        next.copy(step = SecretaryStep.DONE),
                        "Спасибо! Передам Алексею: $name — $purpose. Всего доброго!",
                        done = true,
                    )
                }
            }
            SecretaryStep.FAREWELL, SecretaryStep.DONE -> {
                SecretaryReply(next.copy(step = SecretaryStep.DONE), "Спасибо за звонок! Информация передана.", done = true)
            }
        }
    }

    fun isOverLimit(elapsedMs: Long): Boolean = elapsedMs >= settings.maxDurationSec * 1_000L

    fun buildSummary(state: SecretaryState, phoneNumber: String?): String {
        val name = state.callerName ?: "Звонящий"
        val purpose = state.purpose ?: "цель не уточнена"
        val phone = phoneNumber?.takeIf { it.isNotBlank() }?.let { " Телефон: $it." }.orEmpty()
        return "Звонил(а): $name.$phone Цель: $purpose. Перезвонить: рекомендуется."
    }

    /** Стикеры после звонка секретаря: «Перезвонить», задача, контакт, обещание. */
    fun buildStickers(
        call: CallSession,
        callerName: String,
        purpose: String,
        nowMs: Long,
    ): List<Sticker> {
        val title = "Перезвонить: $callerName"
        val result = mutableListOf<Sticker>()
        result +=
            Sticker(
                id = "stk_${call.id}_callback",
                type = StickerType.CALL_DRAFT,
                status = StickerStatus.PENDING,
                title = title,
                subtitle = purpose,
                confidence = 0.86f,
                recordingId = null,
                createdAt = nowMs,
                updatedAt = nowMs,
                callDraft =
                    CallDraft(
                        id = "draft_${call.id}",
                        contactName = callerName,
                        phoneNumber = call.party.number,
                        goal = "Перезвонить: $callerName — $purpose",
                    ),
                contactName = callerName,
                contactPhone = call.party.number,
                draft = StickerDraft(title = title, subtitle = purpose),
            )
        result +=
            Sticker(
                id = "stk_${call.id}_task",
                type = StickerType.TASK,
                status = StickerStatus.PENDING,
                title = "Ответить: $callerName",
                subtitle = purpose,
                confidence = 0.8f,
                createdAt = nowMs,
                updatedAt = nowMs,
                task = TaskItem(id = "task_${call.id}", title = "Ответить $callerName — $purpose", priority = "high"),
                contactName = callerName,
                contactPhone = call.party.number,
                draft = StickerDraft(title = "Ответить: $callerName", subtitle = purpose),
            )
        val phone = call.party.number
        if (!phone.isNullOrBlank()) {
            result +=
                Sticker(
                    id = "stk_${call.id}_contact",
                    type = StickerType.CONTACT,
                    status = StickerStatus.PENDING,
                    title = "Контакт: $callerName",
                    subtitle = phone,
                    confidence = 0.92f,
                    createdAt = nowMs,
                    updatedAt = nowMs,
                    contactName = callerName,
                    contactPhone = phone,
                    draft = StickerDraft(title = "Контакт: $callerName", subtitle = phone),
                )
        }
        result +=
            Sticker(
                id = "stk_${call.id}_promise",
                type = StickerType.PROMISE,
                status = StickerStatus.PENDING,
                title = "Передать: $purpose",
                subtitle = callerName,
                confidence = 0.78f,
                createdAt = nowMs,
                updatedAt = nowMs,
                promise = PromiseItem(id = "promise_${call.id}", text = "Передать Алексею: $callerName — $purpose", contact = callerName),
                contactName = callerName,
                contactPhone = phone,
                draft = StickerDraft(title = "Передать: $purpose", subtitle = callerName),
            )
        return result
    }

    /** Стикер «Перезвонить» для отклонённого/приглушённого SIM-звонка (без транскрипта аудио). */
    fun buildCallbackSticker(call: CallSession, nowMs: Long): Sticker {
        val name = call.party.name
        val title = "Перезвонить: $name"
        return Sticker(
            id = "stk_${call.id}_callback",
            type = StickerType.CALL_DRAFT,
            status = StickerStatus.PENDING,
            title = title,
            subtitle = "SIM-звонок отклонён/приглушён; разговор не записан",
            confidence = 0.9f,
            createdAt = nowMs,
            updatedAt = nowMs,
            callDraft = CallDraft(id = "draft_${call.id}", contactName = name, phoneNumber = call.party.number, goal = "Перезвонить: $name"),
            contactName = name,
            contactPhone = call.party.number,
            draft = StickerDraft(title = title, subtitle = "Разговор не записан (SIM-аудио недоступно)"),
        )
    }

    private companion object {
        const val DEFAULT_GREETING = "Здравствуйте! Я ассистент Алексея. Чем могу помочь?"
    }
}
