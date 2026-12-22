package com.potslab.potsy.di

import android.Manifest
import android.content.Context
import android.provider.CallLog
import android.provider.ContactsContract
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.database.PotsyDatabase
import com.potslab.potsy.core.database.entity.CallSessionEntity
import com.potslab.potsy.core.database.entity.ScheduledCallEntity
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.TelephonyRoleState
import com.potslab.potsy.feature.telephony.AudioRouteController
import com.potslab.potsy.feature.telephony.CallLogMapper
import com.potslab.potsy.feature.telephony.CallLogRow
import com.potslab.potsy.feature.telephony.PotsyCallForegroundService
import com.potslab.potsy.feature.telephony.ScheduledCallWorker
import com.potslab.potsy.feature.telephony.TelephonyPermissions
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Production-телефония (Режим B): реальные Android API — `CallLog.Calls`,
 * `ContactsContract`, `TelecomManager`-роли через [TelephonyPermissions],
 * `AudioManager` через [AudioRouteController], Room (`call_sessions`, `scheduled_calls`)
 * и WorkManager ([ScheduledCallWorker]). Режим A (VoIP/SIP) честно не подключён:
 * `confirmCall` для SIP бросает `NotImplementedError` (адаптер SIP — отдельный движок).
 */
class AndroidTelephonyGateway(
    context: Context,
    private val database: PotsyDatabase,
    private val dispatchers: DispatcherProvider,
    private val clock: ClockProvider,
) : TelephonyGateway {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val audioRouteController = AudioRouteController(appContext)
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val pending = ConcurrentHashMap<String, CallSession>()
    private val counter = AtomicInteger(0)

    private val _roleState = MutableStateFlow(TelephonyRoleState())
    private val _callLog = MutableStateFlow<List<CallLogEntry>>(emptyList())
    private val _contacts = MutableStateFlow<List<Contact>>(emptyList())
    private val _incomingCall = MutableStateFlow<CallSession?>(null)
    private val _activeCall = MutableStateFlow<CallSession?>(null)
    private val _transcript = MutableStateFlow<List<CallTranscriptEntry>>(emptyList())
    private val _screening = MutableStateFlow<ScreeningDecision?>(null)
    private val _schedules = MutableStateFlow<List<ScheduledCall>>(emptyList())
    private val _secretary = MutableStateFlow(loadSecretarySettings())
    private var systemLogEntries: List<CallLogEntry> = emptyList()
    private var dbSessions: List<CallSessionEntity> = emptyList()

    init {
        refreshRoleState()
        scope.launch {
            database.scheduledCallDao().observeAll().collect { rows ->
                _schedules.value = rows.map { it.toModel() }
            }
        }
        scope.launch {
            database.callDao().observeSessions().collect { rows ->
                dbSessions = rows
                rebuildCallLog()
            }
        }
    }

    override fun roleState(): StateFlow<TelephonyRoleState> = _roleState.asStateFlow()

    override fun refreshRoleState() {
        _roleState.value = TelephonyPermissions.read(appContext)
        scope.launch {
            refreshCallLog()
            refreshContacts()
        }
    }

    override fun callLog(): Flow<List<CallLogEntry>> = _callLog

    override fun contacts(query: String): Flow<List<Contact>> =
        _contacts.map { list ->
            val q = query.trim().lowercase()
            if (q.isEmpty()) list
            else list.filter { it.name.lowercase().contains(q) || it.phoneNumber.contains(q) || it.organization.orEmpty().lowercase().contains(q) }
        }

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> {
        if (draft.contactName.isBlank() && draft.phoneNumber.isNullOrBlank()) {
            return AppResult.Error("Укажите контакт или номер")
        }
        if (draft.goal.isBlank()) return AppResult.Error("Укажите цель звонка")
        val id = "call_${counter.incrementAndGet()}"
        val session =
            CallSession(
                id = id,
                party = CallParty(draft.contactName, draft.phoneNumber),
                direction = CallDirection.OUTGOING,
                mode = CallMode.SIP_VOIP,
                state = CallState.IDLE,
                startedAt = clock.nowMillis(),
                goal = draft.goal,
                draftId = draft.id,
                summary = "Ожидает подтверждения: ${draft.goal}",
                recorded = false,
            )
        pending[id] = session
        return AppResult.Success(session)
    }

    override suspend fun confirmCall(id: String): AppResult<CallSession> {
        val prepared = pending.remove(id) ?: return AppResult.Error("Нет подготовленного звонка: $id")
        if (prepared.mode == CallMode.SIP_VOIP) {
            throw NotImplementedError("подключить движок: SIP/VoIP (Режим A, полный дуплекс)")
        }
        return AppResult.Error("Режим «${prepared.mode.label}» не поддерживает агентский звонок")
    }

    override suspend fun endCall(): AppResult<Unit> {
        val call = _activeCall.value ?: _incomingCall.value ?: return AppResult.Error("Нет активного звонка")
        val now = clock.nowMillis()
        val duration = if (call.durationMs > 0) call.durationMs else (now - call.startedAt).coerceAtLeast(0)
        val ended = call.copy(state = CallState.ENDED, endedAt = now, durationMs = duration)
        _activeCall.value = null
        _incomingCall.value = null
        _transcript.value = emptyList()
        persistSession(ended)
        audioRouteController.reset()
        PotsyCallForegroundService.stop(appContext)
        return AppResult.Success(Unit)
    }

    override suspend fun intercept(): AppResult<Unit> {
        val call = _activeCall.value ?: return AppResult.Error("Нет активного звонка")
        val applied = audioRouteController.apply(AudioRoute.PHONE_MIC)
        if (applied is AppResult.Error) return applied
        val updated =
            call.copy(
                state = CallState.ACTIVE_USER,
                handsfree = false,
                audioRoute = AudioRoute.PHONE_MIC,
                summary = "Пользователь перехватил звонок",
            )
        _activeCall.value = updated
        persistSession(updated)
        return AppResult.Success(Unit)
    }

    override suspend fun answerCall(id: String): AppResult<Unit> {
        val call = _incomingCall.value?.takeIf { it.id == id } ?: return AppResult.Error("Входящий звонок не найден: $id")
        val active =
            call.copy(
                state = CallState.ACTIVE_USER,
                startedAt = clock.nowMillis(),
                handsfree = false,
                audioRoute = AudioRoute.PHONE_MIC,
                summary = call.summary.ifBlank { "Пользователь ответил на звонок" },
            )
        _incomingCall.value = null
        _activeCall.value = active
        _screening.value = ScreeningDecision(id, CallAction.ANSWER, "Пользователь ответил вручную", rule = "user_answer")
        persistSession(active)
        runCatching { PotsyCallForegroundService.start(appContext, active) }
        return AppResult.Success(Unit)
    }

    override suspend fun declineCall(id: String): AppResult<Unit> {
        val call = _incomingCall.value?.takeIf { it.id == id } ?: return AppResult.Error("Входящий звонок не найден: $id")
        _screening.value = ScreeningDecision(id, CallAction.DECLINE, "Отклонён пользователем", rule = "user_decline")
        _incomingCall.value = null
        val ended = call.copy(state = CallState.ENDED, endedAt = clock.nowMillis(), summary = "Звонок отклонён")
        persistSession(ended)
        return AppResult.Success(Unit)
    }

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> =
        setAudioRoute(if (enabled) AudioRoute.ESP32_HANDSFREE else AudioRoute.PHONE_MIC)

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> {
        val call = _activeCall.value ?: return AppResult.Error("Нет активного звонка")
        val applied = audioRouteController.apply(route)
        if (applied is AppResult.Error) return applied
        val updated =
            call.copy(
                audioRoute = route,
                handsfree = route == AudioRoute.ESP32_HANDSFREE,
                speakerOn = route == AudioRoute.PHONE_SPEAKER,
            )
        _activeCall.value = updated
        persistSession(updated)
        return AppResult.Success(Unit)
    }

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) {
        val updated =
            _secretary.value.copy(
                busyAutoAnswerEnabled = enabled,
                greetingTemplate = greeting.ifBlank { _secretary.value.greetingTemplate },
            )
        _secretary.value = updated
        saveSecretarySettings(updated)
    }

    override suspend fun setSecretarySettings(settings: SecretarySettings) {
        _secretary.value = settings
        saveSecretarySettings(settings)
    }

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> {
        val now = clock.nowMillis()
        if (request.goal.isBlank()) return AppResult.Error("Укажите цель звонка")
        if (request.contactName.isBlank() && request.phoneNumber.isNullOrBlank()) {
            return AppResult.Error("Укажите контакт или номер")
        }
        if (request.scheduledAt <= now) return AppResult.Error("Время звонка должно быть в будущем")
        val saved =
            request.copy(
                id = request.id.ifBlank { "sch_$now" },
                status = request.status.ifBlank { ScheduledCallWorker.STATUS_SCHEDULED },
                maxDurationSec = request.maxDurationSec.coerceIn(15, 3600),
            )
        withContext(dispatchers.io) { database.scheduledCallDao().upsert(saved.toEntity(now)) }
        ScheduledCallWorker.enqueue(appContext, saved)
        return AppResult.Success(saved)
    }

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> {
        val existing = withContext(dispatchers.io) { database.scheduledCallDao().getById(id) }
            ?: return AppResult.Error("Расписание не найдено: $id")
        withContext(dispatchers.io) { database.scheduledCallDao().deleteById(existing.id) }
        ScheduledCallWorker.cancel(appContext, id)
        return AppResult.Success(Unit)
    }

    override suspend fun scheduledCall(id: String): ScheduledCall? =
        withContext(dispatchers.io) { database.scheduledCallDao().getById(id)?.toModel() }

    override suspend fun updateScheduledCall(schedule: ScheduledCall) {
        withContext(dispatchers.io) { database.scheduledCallDao().upsert(schedule.toEntity(clock.nowMillis())) }
    }

    override suspend fun onIncomingScreened(call: CallSession, decision: ScreeningDecision) {
        _screening.value = decision
        _incomingCall.value = if (call.state == CallState.RINGING) call else null
        if (call.state == CallState.RINGING) _transcript.value = emptyList()
        persistSession(call)
    }

    override val incomingCall: StateFlow<CallSession?> = _incomingCall.asStateFlow()

    override val activeCall: StateFlow<CallSession?> = _activeCall.asStateFlow()

    override val callTranscript: StateFlow<List<CallTranscriptEntry>> = _transcript.asStateFlow()

    override val screeningDecision: StateFlow<ScreeningDecision?> = _screening.asStateFlow()

    override val schedules: StateFlow<List<ScheduledCall>> = _schedules.asStateFlow()

    override val secretarySettings: StateFlow<SecretarySettings> = _secretary.asStateFlow()

    private suspend fun persistSession(call: CallSession) {
        withContext(dispatchers.io) { database.callDao().upsertSession(call.toEntity()) }
    }

    private fun rebuildCallLog() {
        val appEntries = dbSessions.map { it.toLogEntry() }
        _callLog.value = (appEntries + systemLogEntries).distinctBy { it.id }.sortedByDescending { it.startedAt }
    }

    private suspend fun refreshCallLog() {
        withContext(dispatchers.io) {
            if (!TelephonyPermissions.has(appContext, Manifest.permission.READ_CALL_LOG)) {
                systemLogEntries = emptyList()
                rebuildCallLog()
                return@withContext
            }
            val rows = mutableListOf<CallLogRow>()
            runCatching {
                appContext.contentResolver
                    .query(
                        CallLog.Calls.CONTENT_URI,
                        arrayOf(
                            CallLog.Calls._ID,
                            CallLog.Calls.NUMBER,
                            CallLog.Calls.CACHED_NAME,
                            CallLog.Calls.TYPE,
                            CallLog.Calls.DATE,
                            CallLog.Calls.DURATION,
                        ),
                        null,
                        null,
                        "${CallLog.Calls.DATE} DESC",
                    )?.use { cursor ->
                        val idIndex = cursor.getColumnIndex(CallLog.Calls._ID)
                        val numberIndex = cursor.getColumnIndex(CallLog.Calls.NUMBER)
                        val nameIndex = cursor.getColumnIndex(CallLog.Calls.CACHED_NAME)
                        val typeIndex = cursor.getColumnIndex(CallLog.Calls.TYPE)
                        val dateIndex = cursor.getColumnIndex(CallLog.Calls.DATE)
                        val durationIndex = cursor.getColumnIndex(CallLog.Calls.DURATION)
                        while (cursor.moveToNext() && rows.size < MAX_CALL_LOG_ROWS) {
                            rows +=
                                CallLogRow(
                                    id = if (idIndex >= 0) cursor.getLong(idIndex) else rows.size.toLong(),
                                    number = if (numberIndex >= 0) cursor.getString(numberIndex) else null,
                                    cachedName = if (nameIndex >= 0) cursor.getString(nameIndex) else null,
                                    type = if (typeIndex >= 0) cursor.getInt(typeIndex) else CallLogMapper.TYPE_INCOMING,
                                    date = if (dateIndex >= 0) cursor.getLong(dateIndex) else 0L,
                                    durationSec = if (durationIndex >= 0) cursor.getLong(durationIndex) else 0L,
                                )
                        }
                    }
            }
            systemLogEntries = CallLogMapper.mapAll(rows)
            rebuildCallLog()
        }
    }

    private suspend fun refreshContacts() {
        withContext(dispatchers.io) {
            if (!TelephonyPermissions.has(appContext, Manifest.permission.READ_CONTACTS)) {
                _contacts.value = emptyList()
                return@withContext
            }
            val result = mutableListOf<Contact>()
            runCatching {
                appContext.contentResolver
                    .query(
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                        arrayOf(
                            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER,
                        ),
                        null,
                        null,
                        "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME} ASC",
                    )?.use { cursor ->
                        val idIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                        val nameIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
                        val numberIndex = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                        while (cursor.moveToNext() && result.size < MAX_CONTACTS) {
                            val name = if (nameIndex >= 0) cursor.getString(nameIndex).orEmpty() else ""
                            val number = if (numberIndex >= 0) cursor.getString(numberIndex).orEmpty() else ""
                            if (name.isBlank() || number.isBlank()) continue
                            val contactId = if (idIndex >= 0) cursor.getString(idIndex) ?: "c${result.size}" else "c${result.size}"
                            result += Contact(id = contactId, name = name, phoneNumber = number)
                        }
                    }
            }
            _contacts.value = result.distinctBy { it.id + "|" + it.phoneNumber }
        }
    }

    private fun loadSecretarySettings(): SecretarySettings {
        val defaults = SecretarySettings()
        return SecretarySettings(
            busyAutoAnswerEnabled = prefs.getBoolean(KEY_BUSY, defaults.busyAutoAnswerEnabled),
            greetingTemplate = prefs.getString(KEY_GREETING, defaults.greetingTemplate) ?: defaults.greetingTemplate,
            maxDurationSec = prefs.getInt(KEY_MAX_DURATION, defaults.maxDurationSec),
            createStickers = prefs.getBoolean(KEY_CREATE_STICKERS, defaults.createStickers),
            notifyCompanion = prefs.getBoolean(KEY_NOTIFY_COMPANION, defaults.notifyCompanion),
        )
    }

    private fun saveSecretarySettings(settings: SecretarySettings) {
        prefs.edit()
            .putBoolean(KEY_BUSY, settings.busyAutoAnswerEnabled)
            .putString(KEY_GREETING, settings.greetingTemplate)
            .putInt(KEY_MAX_DURATION, settings.maxDurationSec)
            .putBoolean(KEY_CREATE_STICKERS, settings.createStickers)
            .putBoolean(KEY_NOTIFY_COMPANION, settings.notifyCompanion)
            .apply()
    }

    private fun CallSession.toEntity(): CallSessionEntity =
        CallSessionEntity(
            id = id,
            partyName = party.name,
            partyNumber = party.number,
            partyContactId = party.contactId,
            direction = direction.name,
            mode = mode.name,
            state = state.name,
            startedAt = startedAt,
            endedAt = endedAt,
            goal = goal,
            summary = summary,
            handsfree = handsfree,
            audioRoute = audioRoute.name,
            speakerOn = speakerOn,
            agentGreeting = agentGreeting,
            isSecretary = isSecretary,
            durationMs = durationMs,
            draftId = draftId,
            recorded = recorded,
        )

    private fun CallSessionEntity.toLogEntry(): CallLogEntry =
        CallLogEntry(
            id = "log_$id",
            party = CallParty(partyName, partyNumber, partyContactId),
            direction = runCatching { CallDirection.valueOf(direction) }.getOrDefault(CallDirection.INCOMING),
            mode = runCatching { CallMode.valueOf(mode) }.getOrDefault(CallMode.SIM_SCREENING),
            state = runCatching { CallState.valueOf(state) }.getOrDefault(CallState.ENDED),
            startedAt = startedAt,
            durationMs = durationMs,
            summary = summary.ifBlank { goal.orEmpty() },
            stickerIds = emptyList(),
            recorded = recorded,
        )

    private fun ScheduledCallEntity.toModel(): ScheduledCall =
        ScheduledCall(
            id = id,
            contactName = contactName,
            phoneNumber = phoneNumber,
            goal = goal,
            scheduledAt = scheduledAt,
            repeatRule = repeatRule,
            enabled = enabled,
            mode = runCatching { CallMode.valueOf(mode) }.getOrDefault(CallMode.SIP_VOIP),
            status = status,
            maxDurationSec = maxDurationSec,
        )

    private fun ScheduledCall.toEntity(now: Long): ScheduledCallEntity =
        ScheduledCallEntity(
            id = id,
            contactName = contactName,
            phoneNumber = phoneNumber,
            goal = goal,
            scheduledAt = scheduledAt,
            repeatRule = repeatRule,
            enabled = enabled,
            mode = mode.name,
            status = status,
            maxDurationSec = maxDurationSec,
            createdAt = now,
            updatedAt = now,
        )

    private companion object {
        const val PREFS_NAME = "potsy_telephony_settings"
        const val KEY_BUSY = "busy_auto_answer"
        const val KEY_GREETING = "greeting_template"
        const val KEY_MAX_DURATION = "max_duration_sec"
        const val KEY_CREATE_STICKERS = "create_stickers"
        const val KEY_NOTIFY_COMPANION = "notify_companion"
        const val MAX_CALL_LOG_ROWS = 200
        const val MAX_CONTACTS = 500
    }
}
