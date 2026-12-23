package com.potslab.potsy.feature.telephony

import android.os.Build
import android.telecom.Call
import android.telecom.CallScreeningService
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import kotlinx.coroutines.launch

/** Результат фонового лукапа скрининга: вызывающий и занятость календаря. */
data class ScreeningLookupResult(
    val party: CallParty,
    val calendarBusy: Boolean,
)

/** Бюджет фонового лукапа: система ждёт `respondToCall` до ~5 секунд. */
const val SCREENING_LOOKUP_BUDGET_MS: Long = 2_000L

/**
 * Реальный Режим B (SIM): системный `CallScreeningService` (роль ROLE_CALL_SCREENING).
 * `onScreenCall` применяет локальные правила (списки/контакты/«Занят»/календарь),
 * строго один раз вызывает `respondToCall`, затем фиксирует решение в шлюзе/журнале,
 * прокидывает `CALL_STATE` в `CompanionBleClient` и показывает уведомление.
 *
 * Ограничение платформы: аудио SIM-звонка приложению недоступно — секретарь с голосом
 * работает только в Режиме A (VoIP/SIP, прод-адаптер — заглушка NotImplementedError).
 */
class PotsyCallScreeningService : CallScreeningService() {

    override fun onScreenCall(callDetails: Call.Details) {
        val direction =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                runCatching { callDetails.callDirection }.getOrDefault(Call.Details.DIRECTION_INCOMING)
            } else {
                Call.Details.DIRECTION_INCOMING
            }
        if (direction == Call.Details.DIRECTION_OUTGOING) {
            respondToCall(callDetails, buildResponse(ScreeningResponse.ALLOW))
            return
        }

        val number = runCatching { callDetails.handle?.schemeSpecificPart }.getOrNull()?.takeIf { it.isNotBlank() }
        // Лукап контактов и календаря — на фоне с общим бюджетом, чтобы уложиться в ~5 с на respondToCall.
        val fallback = ScreeningLookupResult(CallParty(name = number ?: "Неизвестный номер", number = number), calendarBusy = false)
        val lookup =
            lookupWithTimeout(SCREENING_LOOKUP_BUDGET_MS, fallback) {
                ScreeningLookupResult(
                    party = ContactsResolver.resolveParty(applicationContext, number),
                    calendarBusy = CalendarBusyChecker.isBusy(applicationContext),
                )
            }
        val party = lookup.party
        val gateway = TelephonyRuntime.gatewayOrNull()
        val settings = gateway?.secretarySettings?.value ?: SecretarySettings()
        val stored = ScreeningPolicyStore(applicationContext).load()
        val policy =
            stored.copy(
                busyAutoAnswerEnabled = settings.busyAutoAnswerEnabled,
                calendarBusy = lookup.calendarBusy,
            )
        val outcome = ScreeningRuleEngine.decide(number, knownContact = party.contactId != null, policy = policy)
        respondToCall(callDetails, buildResponse(outcome.response))

        val now = TelephonyRuntime.clock().nowMillis()
        val callId = "sim_${now}_${(number ?: "unknown").hashCode()}"
        val ringing = outcome.response == ScreeningResponse.ALLOW || outcome.response == ScreeningResponse.SILENCE
        val call =
            CallSession(
                id = callId,
                party = party,
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = if (ringing) CallState.RINGING else CallState.ENDED,
                startedAt = now,
                goal = "Входящий SIM-звонок",
                summary = "${outcome.reason}${if (outcome.rule == "busy_auto_answer") " · разговор не записан" else ""}",
                recorded = false,
                endedAt = if (ringing) null else now,
            )
        val action =
            when (outcome.response) {
                ScreeningResponse.ALLOW, ScreeningResponse.SKIP -> CallAction.CALLBACK
                ScreeningResponse.REJECT, ScreeningResponse.SILENCE -> CallAction.DECLINE
            }
        val decision = ScreeningDecision(callId = callId, action = action, reason = outcome.reason, rule = outcome.rule)

        TelephonyRuntime.backgroundScope.launch {
            runCatching { gateway?.onIncomingScreened(call, decision) }
            val notifications = TelephonyNotificationManager(applicationContext)
            notifications.ensureChannels()
            when (outcome.response) {
                ScreeningResponse.ALLOW -> notifications.notifyIncoming(call, decision)
                // REJECT система сбрасывает сразу; SILENCE тихо звонит до конца — «Пропущенный»
                // уйдёт из шлюза по CALL_STATE IDLE, а не сейчас.
                ScreeningResponse.REJECT -> notifications.notifyMissed(call, decision)
                ScreeningResponse.SILENCE, ScreeningResponse.SKIP -> Unit
            }
            if (settings.notifyCompanion) {
                runCatching { TelephonyRuntime.companionOrNull()?.sendCallState(call) }
            }
            if (settings.createStickers && outcome.response == ScreeningResponse.REJECT) {
                val sticker = SecretaryController(settings).buildCallbackSticker(call, now)
                if (settings.notifyCompanion) {
                    runCatching { TelephonyRuntime.companionOrNull()?.sendStickerAlert(sticker) }
                }
            }
        }
    }

    private fun buildResponse(response: ScreeningResponse): CallScreeningService.CallResponse =
        when (response) {
            ScreeningResponse.ALLOW ->
                CallScreeningService.CallResponse.Builder()
                    .setDisallowCall(false)
                    .setRejectCall(false)
                    .setSilenceCall(false)
                    .setSkipCallLog(false)
                    .setSkipNotification(false)
                    .build()
            ScreeningResponse.REJECT ->
                CallScreeningService.CallResponse.Builder()
                    .setDisallowCall(true)
                    .setRejectCall(true)
                    .setSilenceCall(false)
                    .setSkipCallLog(false)
                    .setSkipNotification(false)
                    .build()
            ScreeningResponse.SILENCE ->
                CallScreeningService.CallResponse.Builder()
                    .setDisallowCall(false)
                    .setRejectCall(false)
                    .setSilenceCall(true)
                    .setSkipCallLog(false)
                    .setSkipNotification(false)
                    .build()
            ScreeningResponse.SKIP ->
                CallScreeningService.CallResponse.Builder()
                    .setDisallowCall(false)
                    .setRejectCall(false)
                    .setSilenceCall(false)
                    .setSkipCallLog(true)
                    .setSkipNotification(true)
                    .build()
        }
}
