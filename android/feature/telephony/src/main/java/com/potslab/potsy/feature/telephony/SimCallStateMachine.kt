package com.potslab.potsy.feature.telephony

import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState

/**
 * Результат события системного CALL_STATE для SIM-звонка: новые `incoming`/`active`
 * и завершённая сессия (если звонок закончился). `missedIncoming=true`, когда входящий
 * ringing завершился без ответа — тогда шлётся «Пропущенный звонок» (для тихого режима
 * «Занят» это происходит только здесь, а не в момент скрининга).
 */
data class SimCallTransition(
    val incoming: CallSession? = null,
    val active: CallSession? = null,
    val ended: CallSession? = null,
    val missedIncoming: Boolean = false,
)

/**
 * Жизненный цикл SIM-звонка по событиям `TelephonyManager` CALL_STATE (docs/07 §6):
 * RINGING (скрининг) → OFFHOOK (ответил пользователь / пошёл исходящий) → IDLE (ENDED);
 * RINGING → IDLE/таймаут (пропущен, durationMs=0). Чистая логика без Android API.
 */
object SimCallStateMachine {
    /** Страховочный таймаут рингера: если CALL_STATE не пришёл, сессия не «залипнет» в RINGING. */
    const val RING_TIMEOUT_MS = 60_000L

    /** Страховочный таймаут исходящего SIM-звонка в DIALING, если CALL_STATE недоступен. */
    const val DIAL_TIMEOUT_MS = 120_000L

    fun onOffhook(incoming: CallSession?, active: CallSession?, now: Long): SimCallTransition {
        if (incoming != null) {
            val answered =
                incoming.copy(
                    state = CallState.ACTIVE_USER,
                    startedAt = now,
                    endedAt = null,
                    durationMs = 0,
                    summary = incoming.summary.ifBlank { "Пользователь ответил на звонок" },
                )
            return SimCallTransition(incoming = null, active = answered)
        }
        if (active != null && active.state == CallState.DIALING) {
            return SimCallTransition(incoming = null, active = active.copy(state = CallState.ACTIVE_USER, startedAt = now))
        }
        return SimCallTransition(incoming = incoming, active = active)
    }

    fun onIdle(incoming: CallSession?, active: CallSession?, now: Long): SimCallTransition {
        if (active != null) {
            val durationMs = if (active.state == CallState.DIALING) 0L else (now - active.startedAt).coerceAtLeast(0)
            val ended = active.copy(state = CallState.ENDED, endedAt = now, durationMs = durationMs)
            return SimCallTransition(incoming = null, active = null, ended = ended)
        }
        if (incoming != null) {
            val ended =
                incoming.copy(
                    state = CallState.ENDED,
                    endedAt = now,
                    durationMs = 0,
                    summary = incoming.summary.ifBlank { "Пропущенный звонок (SIM)" },
                )
            return SimCallTransition(incoming = null, active = null, ended = ended, missedIncoming = true)
        }
        return SimCallTransition(incoming = null, active = null)
    }

    fun onRingTimeout(incoming: CallSession?, now: Long): SimCallTransition {
        if (incoming == null || incoming.direction != CallDirection.INCOMING) return SimCallTransition(incoming = incoming)
        val ended =
            incoming.copy(
                state = CallState.ENDED,
                endedAt = now,
                durationMs = 0,
                summary = incoming.summary.ifBlank { "Пропущенный звонок (SIM)" },
            )
        return SimCallTransition(incoming = null, active = null, ended = ended, missedIncoming = true)
    }
}
