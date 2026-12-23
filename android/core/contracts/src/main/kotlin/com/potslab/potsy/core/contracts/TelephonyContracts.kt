package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.TelephonyRoleState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Телефония: Режим A (VoIP/SIP full-duplex), Режим B (SIM: CallScreening + суфлёр),
 * Режим C (плагин). Секретарь и handsfree через ESP32 — часть того же шлюза.
 */
interface TelephonyGateway {
    fun roleState(): StateFlow<TelephonyRoleState>

    fun callLog(): Flow<List<CallLogEntry>>

    fun contacts(query: String): Flow<List<Contact>>

    suspend fun prepareCall(draft: CallDraft): AppResult<CallSession>

    suspend fun confirmCall(id: String): AppResult<CallSession>

    suspend fun endCall(): AppResult<Unit>

    suspend fun intercept(): AppResult<Unit>

    suspend fun answerCall(id: String): AppResult<Unit>

    suspend fun declineCall(id: String): AppResult<Unit>

    suspend fun setHandsfree(enabled: Boolean): AppResult<Unit>

    /** Переключение маршрута аудио активного звонка: телефон / ESP32 / BT-гарнитура. */
    suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit>

    suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String)

    suspend fun setSecretarySettings(settings: SecretarySettings)

    suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall>

    suspend fun cancelScheduledCall(id: String): AppResult<Unit>

    /** Демо-триггер входящего вызова (в prod — реальный CallScreeningService). */
    suspend fun simulateIncomingCall(
        party: CallParty,
        mode: CallMode = CallMode.SIM_SCREENING,
    ): CallSession? = null

    /** Демо-симуляция входящего звонка доступна только mock-шлюзу (в prod — реальный CallScreeningService). */
    val supportsIncomingSimulation: Boolean get() = false

    /** Доступен ли движок Режима A (VoIP/SIP) в этой сборке: false → UI disabled + причина. */
    val supportsVoipEngine: Boolean get() = false

    /** Доступен ли плагин-мост Режима C в этой сборке. */
    val supportsPluginTelephony: Boolean get() = false

    /** Перечитать роли и runtime-разрешения (после системного запроса из UI). */
    fun refreshRoleState() {}

    /** Решение CallScreeningService: запись в журнал/UI и событие компаньону. */
    suspend fun onIncomingScreened(call: CallSession, decision: ScreeningDecision) {}

    /** Запланированный звонок по id — читает WorkManager. */
    suspend fun scheduledCall(id: String): ScheduledCall? = null

    /** Обновление записи расписания (статус/следующее срабатывание) из WorkManager. */
    suspend fun updateScheduledCall(schedule: ScheduledCall) {}

    val incomingCall: StateFlow<CallSession?>

    val activeCall: StateFlow<CallSession?>

    val callTranscript: StateFlow<List<CallTranscriptEntry>>

    val screeningDecision: StateFlow<ScreeningDecision?>

    val schedules: StateFlow<List<ScheduledCall>>

    val secretarySettings: StateFlow<SecretarySettings>
}
