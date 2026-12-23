package com.potslab.potsy.feature.telephony

import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.ScreeningDecision

/** Человеческие выборы предпросмотра звонка (docs/02 §8, docs/ORIGINAL_BRIEF §3.8). */
object CallPreviewOptions {
    val ALLOWED_DATA = listOf("Имя", "Адрес", "Детали заказа", "Сумма и оплата", "Время и дата")
    val DEFAULT_ALLOWED_DATA = setOf("Имя", "Детали заказа", "Время и дата")
    val LIMIT_LABELS = listOf("60 с", "120 с", "180 с")
    val LIMIT_SECONDS = listOf(60, 120, 180)
    const val DEFAULT_LIMIT_INDEX = 1
}

/** Человекочитаемые названия голосов/распознавания вместо snake_case-идентификаторов. */
fun ttsHumanLabel(voice: String): String =
    when (voice) {
        "ru_irina_medium" -> "Ирина · средний"
        "ru_dmitry_medium" -> "Дмитрий · средний"
        "ru_openvoice_high" -> "OpenVoice · выразительный"
        "cloud:alloy" -> "Alloy · облачный"
        else -> "Голос: $voice"
    }

fun sttHumanLabel(variant: String): String =
    when (variant) {
        "gigaam-v4-ctc-int8" -> "GigaAM v4 CTC · быстрая"
        "gigaam-v4-rnnt-int8" -> "GigaAM v4 RNN-T · точная"
        "gigaam-v4-multilingual-v2" -> "GigaAM v4 Multilingual"
        else -> "Распознавание: $variant"
    }

/** Шаблон приветствия с именем собеседника и дисклеймером ИИ (P1-5). */
fun outgoingGreetingTemplate(partyName: String, goal: String?): String {
    val name = partyName.trim().ifEmpty { "здравствуйте" }
    val purpose = goal?.trim()?.trimEnd('.')?.ifEmpty { null } ?: "уточнить детали"
    return "Здравствуйте, $name! Вас беспокоит ИИ-ассистент Алексея. Цель звонка: $purpose. " +
        "Удобно ли вам сейчас говорить?"
}

/**
 * Причина, по которой подтверждение звонка недоступно (disabled CTA + объяснение).
 * `null` — звонок можно подтверждать.
 */
fun previewUnavailableReason(
    mode: CallMode,
    voipAvailable: Boolean,
    pluginAvailable: Boolean,
    hasPhoneNumber: Boolean,
): String? =
    when (mode) {
        CallMode.SIP_VOIP ->
            if (voipAvailable) null else "VoIP-звонки в этой сборке недоступны — подключим движок позже"
        CallMode.PLUGIN ->
            if (pluginAvailable) null else "Плагин-телефония в этой сборке недоступна — подключим позже"
        CallMode.SIM_SCREENING ->
            if (hasPhoneNumber) null else "Укажите номер телефона для звонка по SIM"
    }

/** Один статус-чип активного звонка вместо тройного кодирования состояния. */
fun callStatusLabel(call: CallSession): String =
    when {
        call.isSecretary -> "Секретарь отвечает"
        call.mode == CallMode.SIM_SCREENING && call.state == CallState.ACTIVE_USER -> "Суфлёр · разговор идёт"
        call.state == CallState.ACTIVE_AGENT -> "Агент отвечает"
        else -> call.state.label
    }

/**
 * Единый call-clock: заголовок и таймкоды транскрипта считаются от одной величины —
 * длительности звонка, но не меньше последней реплики (фикстура может опережать таймер).
 */
fun callClockMs(call: CallSession?, transcript: List<CallTranscriptEntry>): Long =
    maxOf(call?.durationMs ?: 0L, transcript.maxOfOrNull { it.endMs } ?: 0L)

/** Таймкод реплики в шкале call-clock: не выходит за пределы текущей позиции звонка. */
fun transcriptTimecodeMs(entryStartMs: Long, clockMs: Long): Long =
    entryStartMs.coerceIn(0L, clockMs.coerceAtLeast(0L))

/** Человеческая подпись правила скрининга (без внутренних идентификаторов). */
fun screeningRuleLabel(rule: String?): String? =
    when (rule) {
        null -> null
        "busy_auto_answer" -> "Режим «Занят»"
        "whitelist" -> "Белый список"
        "blacklist" -> "Чёрный список"
        "calendar_busy" -> "Занятость в календаре"
        "contact" -> "Контакт в записной книжке"
        "unknown" -> "Правило для неизвестных номеров"
        else -> "Дополнительное правило"
    }

fun screeningSummary(decision: ScreeningDecision): String = "${decision.action.label} · ${decision.reason}"
