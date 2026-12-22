package com.potslab.potsy.di

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.TelephonyRoleState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** UI-обёртка production-шлюза телефонии (аналог MockTelephonyRepository). */
class ProductionTelephonyRepository(
    private val gateway: AndroidTelephonyGateway,
    dispatchers: DispatcherProvider,
    @Suppress("UNUSED_PARAMETER") clock: ClockProvider,
) : TelephonyRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val _callLog = MutableStateFlow<List<CallLogEntry>>(emptyList())
    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())

    init {
        scope.launch { gateway.callLog().collect { _callLog.value = it } }
        scope.launch { gateway.contacts("").collect { _contacts.value = it } }
    }

    override val roleState: StateFlow<TelephonyRoleState> = gateway.roleState()

    override val incomingCall: StateFlow<CallSession?> = gateway.incomingCall

    override val activeCall: StateFlow<CallSession?> = gateway.activeCall

    override val transcript: StateFlow<List<CallTranscriptEntry>> = gateway.callTranscript

    override val callLog: StateFlow<List<CallLogEntry>> = _callLog.asStateFlow()

    override val schedules: StateFlow<List<ScheduledCall>> = gateway.schedules

    override val secretary: StateFlow<SecretarySettings> = gateway.secretarySettings

    override val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    override val screeningDecision: StateFlow<ScreeningDecision?> = gateway.screeningDecision

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> = gateway.prepareCall(draft)

    override suspend fun confirmCall(id: String): AppResult<CallSession> = gateway.confirmCall(id)

    override suspend fun endCall(): AppResult<Unit> = gateway.endCall()

    override suspend fun intercept(): AppResult<Unit> = gateway.intercept()

    override suspend fun answerIncoming(id: String): AppResult<Unit> = gateway.answerCall(id)

    override suspend fun declineIncoming(id: String): AppResult<Unit> = gateway.declineCall(id)

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> = gateway.setHandsfree(enabled)

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> = gateway.setAudioRoute(route)

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) =
        gateway.setBusyAutoAnswer(enabled, greeting)

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> = gateway.scheduleCall(request)

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> = gateway.cancelScheduledCall(id)

    override suspend fun searchContacts(query: String): List<Contact> = gateway.contacts(query).first()
}
