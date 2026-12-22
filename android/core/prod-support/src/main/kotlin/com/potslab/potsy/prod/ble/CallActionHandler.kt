package com.potslab.potsy.prod.ble

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallSession

/** Обработка `CALL_ACTION (0x21)` с устройства (docs/08 §4.2): кнопки экрана звонка. */
fun interface CallActionHandler {
    suspend fun handle(action: CallAction, call: CallSession?): AppResult<Unit>

    companion object {
        val NO_OP = CallActionHandler { _, _ -> AppResult.Success(Unit) }
    }
}

/**
 * Prod-маршрутизация действий звонка через [TelephonyGateway]. Исходящее действие
 * `CALLBACK` (набор номера) блокируется в Air-Gap; права проверяет сам шлюз
 * (например, отсутствие `CALL_PHONE` вернёт явную ошибку, а не краш).
 */
class ProdCallActionDispatcher(
    private val telephony: TelephonyGateway,
    private val airGap: suspend () -> Boolean,
    private val clock: ClockProvider,
) : CallActionHandler {
    override suspend fun handle(action: CallAction, call: CallSession?): AppResult<Unit> =
        when (action) {
            CallAction.ANSWER -> {
                val incoming = telephony.incomingCall.value ?: return AppResult.Error("Нет входящего звонка")
                telephony.answerCall(incoming.id)
            }
            CallAction.DECLINE -> {
                val incoming = telephony.incomingCall.value ?: return AppResult.Error("Нет входящего звонка")
                telephony.declineCall(incoming.id)
            }
            CallAction.END -> telephony.endCall()
            CallAction.INTERCEPT -> telephony.intercept()
            CallAction.SPEAKER -> {
                val active = telephony.activeCall.value ?: return AppResult.Error("Нет активного звонка")
                telephony.setHandsfree(!(active.handsfree || active.speakerOn))
            }
            CallAction.CALLBACK -> callback(call)
        }

    private suspend fun callback(call: CallSession?): AppResult<Unit> {
        if (airGap()) return AppResult.Error("Air-Gap: обратный звонок заблокирован")
        val party = call?.party ?: return AppResult.Error("Нет данных о звонке для обратного вызова")
        if (party.number.isNullOrBlank()) return AppResult.Error("Нет номера для обратного звонка")
        val draft =
            CallDraft(
                id = "ble_callback_${clock.nowMillis()}",
                contactName = party.name,
                phoneNumber = party.number,
                goal = "Перезвонить: ${party.name}",
                mode = CallMode.SIM_SCREENING,
            )
        val prepared = telephony.prepareCall(draft)
        val session =
            when (prepared) {
                is AppResult.Success -> prepared.value
                is AppResult.Error -> return prepared
            }
        return telephony.confirmCall(session.id).map { Unit }
    }
}
