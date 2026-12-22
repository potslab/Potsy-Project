package com.potslab.potsy.feature.telephony

import com.potslab.potsy.core.model.CallAction

/** Ответ CallScreeningService системе (`respondToCall`). */
enum class ScreeningResponse { ALLOW, REJECT, SILENCE, SKIP }

/** Политика для неизвестных (не из контактов) номеров. */
enum class UnknownCallerPolicy { ALLOW, SILENCE, REJECT, SKIP }

/** Настройки локальных правил скрининга SIM-звонков (без сети — работает и в Air-Gap). */
data class ScreeningPolicy(
    val blacklist: Set<String> = emptySet(),
    val whitelist: Set<String> = emptySet(),
    val busyAutoAnswerEnabled: Boolean = false,
    val calendarBusy: Boolean = false,
    val unknownCallerPolicy: UnknownCallerPolicy = UnknownCallerPolicy.ALLOW,
)

/** Решение скрининга: что ответить системе и что записать в ScreeningDecision. */
data class ScreeningOutcome(
    val response: ScreeningResponse,
    val action: CallAction,
    val reason: String,
    val rule: String,
)

/** Нормализация телефонных номеров для сравнения списков. */
object PhoneNumberNormalizer {
    fun digits(raw: String?): String = raw.orEmpty().filter { it.isDigit() }

    /** Последние 10 цифр (РФ: +7/8 → один и тот же канонический номер). */
    fun canonical(raw: String?): String {
        val d = digits(raw)
        return if (d.length > 10) d.takeLast(10) else d
    }

    fun same(a: String?, b: String?): Boolean {
        val ca = canonical(a)
        val cb = canonical(b)
        return ca.isNotEmpty() && ca == cb
    }
}

/**
 * Локальные правила скрининга SIM-звонков (docs/07 §4.1):
 * белый список → чёрный список → контакт → «Занят» → календарь → неизвестные → пропуск.
 * Чистая логика без Android API — покрывается unit-тестами.
 */
object ScreeningRuleEngine {
    private val DEFAULT_ALLOW =
        ScreeningOutcome(
            response = ScreeningResponse.ALLOW,
            action = CallAction.CALLBACK,
            reason = "Обычный входящий звонок",
            rule = "default",
        )

    fun decide(
        number: String?,
        knownContact: Boolean,
        policy: ScreeningPolicy,
    ): ScreeningOutcome {
        val canonical = PhoneNumberNormalizer.canonical(number)
        val white = policy.whitelist.map { PhoneNumberNormalizer.canonical(it) }.toSet()
        val black = policy.blacklist.map { PhoneNumberNormalizer.canonical(it) }.toSet()

        if (canonical.isNotEmpty() && canonical in white) {
            return ScreeningOutcome(ScreeningResponse.ALLOW, CallAction.CALLBACK, "Номер в белом списке", "whitelist")
        }
        if (canonical.isNotEmpty() && canonical in black) {
            return ScreeningOutcome(ScreeningResponse.REJECT, CallAction.DECLINE, "Номер в чёрном списке", "blacklist")
        }
        if (knownContact) {
            return ScreeningOutcome(ScreeningResponse.ALLOW, CallAction.CALLBACK, "Контакт из адресной книги", "contact")
        }
        if (policy.busyAutoAnswerEnabled) {
            return ScreeningOutcome(
                ScreeningResponse.SILENCE,
                CallAction.DECLINE,
                "Режим «Занят»: звонок приглушён (в SIM-режиме аудио недоступно)",
                "busy_auto_answer",
            )
        }
        if (policy.calendarBusy) {
            return ScreeningOutcome(ScreeningResponse.REJECT, CallAction.DECLINE, "Занят по календарю: звонок отклонён", "calendar_busy")
        }
        if (canonical.isNotEmpty()) {
            return when (policy.unknownCallerPolicy) {
                UnknownCallerPolicy.ALLOW -> DEFAULT_ALLOW
                UnknownCallerPolicy.SILENCE ->
                    ScreeningOutcome(ScreeningResponse.SILENCE, CallAction.DECLINE, "Неизвестный номер приглушён", "unknown_silence")
                UnknownCallerPolicy.REJECT ->
                    ScreeningOutcome(ScreeningResponse.REJECT, CallAction.DECLINE, "Неизвестный номер отклонён", "unknown_reject")
                UnknownCallerPolicy.SKIP ->
                    ScreeningOutcome(ScreeningResponse.SKIP, CallAction.CALLBACK, "Неизвестный номер пропущен без уведомления", "unknown_skip")
            }
        }
        return DEFAULT_ALLOW
    }
}
