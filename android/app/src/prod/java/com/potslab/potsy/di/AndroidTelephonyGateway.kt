package com.potslab.potsy.di

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.provider.ContactsContract
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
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
import com.potslab.potsy.feature.telephony.CallLogDeduper
import com.potslab.potsy.feature.telephony.CallLogMapper
import com.potslab.potsy.feature.telephony.CallLogRow
import com.potslab.potsy.feature.telephony.PotsyCallForegroundService
import com.potslab.potsy.feature.telephony.ScheduledCallWorker
import com.potslab.potsy.feature.telephony.SecretaryController
import com.potslab.potsy.feature.telephony.SimCallStateMachine
import com.potslab.potsy.feature.telephony.SimCallTransition
import com.potslab.potsy.feature.telephony.SimDialIntents
import com.potslab.potsy.feature.telephony.TelephonyNotificationManager
import com.potslab.potsy.feature.telephony.TelephonyPermissions
import com.potslab.potsy.feature.telephony.TelephonyRuntime
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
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
 * `AudioManager` через [AudioRouteController], Room (`call_sessions`, `scheduled_calls`),
 * WorkManager ([ScheduledCallWorker]) и слушатель CALL_STATE для жизненного цикла SIM-звонка.
 * Режим A (VoIP/SIP) честно не подключён: `confirmCall` для SIP бросает `NotImplementedError`
 * (адаптер SIP — отдельный движок), а UI ловит его и показывает ошибку.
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
    private val telephonyManager = appContext.getSystemService(TelephonyManager::class.java)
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
    private var callStateCallback: Any? = null
    private var callStateWatchRequested = false
    private var callTimeoutJob: Job? = null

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
        if (draft.mode == CallMode.PLUGIN) return AppResult.Error("Режим «Плагин» не подключён")
        val id = "call_${counter.incrementAndGet()}"
        val session =
            CallSession(
                id = id,
                party = CallParty(draft.contactName, draft.phoneNumber),
                direction = CallDirection.OUTGOING,
                mode = draft.mode,
                state = CallState.IDLE,
                startedAt = clock.nowMillis(),
                goal = draft.goal,
                draftId = draft.id,
                summary = "Ожидает подтверждения: ${draft.goal}",
                recorded = draft.mode == CallMode.SIP_VOIP,
            )
        pending[id] = session
        return AppResult.Success(session)
    }

    override suspend fun confirmCall(id: String): AppResult<CallSession> {
        val prepared = pending.remove(id) ?: return AppResult.Error("Нет подготовленного звонка: $id")
        return when (prepared.mode) {
            CallMode.SIM_SCREENING -> confirmSimCall(prepared)
            CallMode.PLUGIN -> AppResult.Error("Режим «Плагин» не подключён")
            CallMode.SIP_VOIP -> throw NotImplementedError("подключить движок: SIP/VoIP (Режим A, полный дуплекс)")
        }
    }

    /** Режим B (docs/07 §4.2): ACTION_CALL при CALL_PHONE, иначе явная ошибка (UI предложит ACTION_DIAL). */
    private suspend fun confirmSimCall(prepared: CallSession): AppResult<CallSession> {
        val number = prepared.party.number?.trim().orEmpty()
        if (number.isEmpty()) return AppResult.Error("Укажите номер телефона для SIM-звонка")
        if (!TelephonyPermissions.has(appContext, Manifest.permission.CALL_PHONE)) {
            return AppResult.Error("Нет разрешения CALL_PHONE — используйте системный набор (ACTION_DIAL)")
        }
        val launched =
            runCatching {
                appContext.startActivity(SimDialIntents.callIntent(number).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        if (launched.isFailure) {
            return AppResult.Error("Не удалось запустить ACTION_CALL: ${launched.exceptionOrNull()?.message.orEmpty()}")
        }
        val active =
            prepared.copy(
                state = CallState.DIALING,
                startedAt = clock.nowMillis(),
                handsfree = false,
                audioRoute = AudioRoute.PHONE_MIC,
                summary = "SIM: набираем $number (аудио у пользователя)",
                recorded = false,
            )
        _activeCall.value = active
        _screening.value = ScreeningDecision(active.id, CallAction.CALLBACK, "Исходящий SIM-звонок (системный набор)", rule = "sim_outgoing")
        persistSession(active)
        TelephonyNotificationManager(appContext).notifyActive(active)
        startCallStateWatch()
        startTimeout(active.id, SimCallStateMachine.DIAL_TIMEOUT_MS, incoming = false)
        return AppResult.Success(active)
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
        TelephonyNotificationManager(appContext).apply {
            cancelIncoming(call.id)
            cancelActive(call.id)
        }
        stopCallStateWatch()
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
        TelephonyNotificationManager(appContext).notifyActive(updated)
        return AppResult.Success(Unit)
    }

    override suspend fun answerCall(id: String): AppResult<Unit> {
        val call = _incomingCall.value?.takeIf { it.id == id } ?: return AppResult.Error("Входящий звонок не найден: $id")
        val active =
            call.copy(
                state = CallState.ACTIVE_USER,
                startedAt = clock.nowMillis(),
                endedAt = null,
                durationMs = 0,
                handsfree = false,
                audioRoute = AudioRoute.PHONE_MIC,
                summary = call.summary.ifBlank { "Пользователь ответил на звонок" },
                recorded = false,
            )
        cancelTimeout()
        _incomingCall.value = null
        _activeCall.value = active
        _screening.value = ScreeningDecision(id, CallAction.ANSWER, "Пользователь ответил вручную", rule = "user_answer")
        persistSession(active)
        TelephonyNotificationManager(appContext).apply {
            cancelIncoming(call.id)
            notifyActive(active)
        }
        startCallStateWatch()
        return AppResult.Success(Unit)
    }

    override suspend fun declineCall(id: String): AppResult<Unit> {
        val call = _incomingCall.value?.takeIf { it.id == id } ?: return AppResult.Error("Входящий звонок не найден: $id")
        _screening.value = ScreeningDecision(id, CallAction.DECLINE, "Отклонён пользователем", rule = "user_decline")
        _incomingCall.value = null
        cancelTimeout()
        val ended = call.copy(state = CallState.ENDED, endedAt = clock.nowMillis(), durationMs = 0, summary = "Звонок отклонён")
        persistSession(ended)
        TelephonyNotificationManager(appContext).cancelIncoming(call.id)
        if (_activeCall.value == null) stopCallStateWatch()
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
        TelephonyNotificationManager(appContext).notifyActive(updated)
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
        if (call.state == CallState.RINGING) {
            _incomingCall.value = call
            _transcript.value = emptyList()
            startCallStateWatch()
            startTimeout(call.id, SimCallStateMachine.RING_TIMEOUT_MS, incoming = true)
        }
        persistSession(call)
    }

    override val incomingCall: StateFlow<CallSession?> = _incomingCall.asStateFlow()

    override val activeCall: StateFlow<CallSession?> = _activeCall.asStateFlow()

    override val callTranscript: StateFlow<List<CallTranscriptEntry>> = _transcript.asStateFlow()

    override val screeningDecision: StateFlow<ScreeningDecision?> = _screening.asStateFlow()

    override val schedules: StateFlow<List<ScheduledCall>> = _schedules.asStateFlow()

    override val secretarySettings: StateFlow<SecretarySettings> = _secretary.asStateFlow()

    // ---------- Жизненный цикл SIM-звонка по CALL_STATE ----------

    private fun onSystemCallState(state: Int) {
        scope.launch {
            val now = clock.nowMillis()
            val transition =
                when (state) {
                    TelephonyManager.CALL_STATE_OFFHOOK -> SimCallStateMachine.onOffhook(_incomingCall.value, _activeCall.value, now)
                    TelephonyManager.CALL_STATE_IDLE -> SimCallStateMachine.onIdle(_incomingCall.value, _activeCall.value, now)
                    else -> return@launch
                }
            applyTransition(transition)
        }
    }

    private suspend fun applyTransition(transition: SimCallTransition) {
        if (transition.incoming != _incomingCall.value) _incomingCall.value = transition.incoming
        val active = transition.active
        if (active != null) {
            if (active != _activeCall.value) {
                _activeCall.value = active
                persistSession(active)
            }
            TelephonyNotificationManager(appContext).apply {
                cancelIncoming(active.id)
                notifyActive(active)
            }
            if (active.state != CallState.DIALING) cancelTimeout()
            if (_secretary.value.notifyCompanion) runCatching { TelephonyRuntime.companionOrNull()?.sendCallState(active) }
        }
        val ended = transition.ended
        if (ended == null) {
            if (_incomingCall.value == null && _activeCall.value == null) stopCallStateWatch()
            return
        }
        cancelTimeout()
        _activeCall.value = null
        persistSession(ended)
        val notifications = TelephonyNotificationManager(appContext)
        notifications.cancelIncoming(ended.id)
        notifications.cancelActive(ended.id)
        if (transition.missedIncoming) {
            val decision = _screening.value?.takeIf { it.callId == ended.id }
            // Тихий ринг (режим «Занят»/unknown_silence) становится «Пропущенным» только по IDLE.
            if (decision != null && decision.action == CallAction.DECLINE) {
                notifications.notifyMissed(ended, decision)
                if (_secretary.value.createStickers && _secretary.value.notifyCompanion) {
                    val sticker = SecretaryController(_secretary.value).buildCallbackSticker(ended, clock.nowMillis())
                    runCatching { TelephonyRuntime.companionOrNull()?.sendStickerAlert(sticker) }
                }
            }
        }
        if (_secretary.value.notifyCompanion) runCatching { TelephonyRuntime.companionOrNull()?.sendCallState(ended) }
        if (_incomingCall.value == null && _activeCall.value == null) stopCallStateWatch()
    }

    private fun startCallStateWatch() {
        callStateWatchRequested = true
        if (callStateCallback != null) return
        val manager = telephonyManager ?: return
        if (!TelephonyPermissions.has(appContext, Manifest.permission.READ_PHONE_STATE)) return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val callback =
                    object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                        override fun onCallStateChanged(state: Int) {
                            onSystemCallState(state)
                        }
                    }
                manager.registerTelephonyCallback(appContext.mainExecutor, callback)
                callStateCallback = callback
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                @Suppress("DEPRECATION")
                val listener =
                    object : PhoneStateListener(appContext.mainExecutor) {
                        @Deprecated("Deprecated in Java")
                        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                            onSystemCallState(state)
                        }
                    }
                @Suppress("DEPRECATION")
                manager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                callStateCallback = listener
            } else {
                // API 26–27: у PhoneStateListener нет конструктора с Executor — без-аргументный
                // привязывается к Looper текущего потока, поэтому подписываемся с main-потока.
                Handler(Looper.getMainLooper()).post {
                    if (!callStateWatchRequested || callStateCallback != null) return@post
                    @Suppress("DEPRECATION")
                    val listener =
                        object : PhoneStateListener() {
                            @Deprecated("Deprecated in Java")
                            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                                onSystemCallState(state)
                            }
                        }
                    @Suppress("DEPRECATION")
                    manager.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                    callStateCallback = listener
                }
            }
        }
    }

    private fun stopCallStateWatch() {
        callStateWatchRequested = false
        val callback = callStateCallback ?: return
        runCatching {
            val manager = telephonyManager ?: return@runCatching
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (callback as? TelephonyCallback)?.let { manager.unregisterTelephonyCallback(it) }
            } else {
                @Suppress("DEPRECATION")
                (callback as? PhoneStateListener)?.let { manager.listen(it, PhoneStateListener.LISTEN_NONE) }
            }
        }
        callStateCallback = null
    }

    private fun startTimeout(callId: String, delayMs: Long, incoming: Boolean) {
        cancelTimeout()
        callTimeoutJob =
            scope.launch {
                delay(delayMs)
                if (incoming) {
                    val current = _incomingCall.value
                    if (current?.id == callId) {
                        applyTransition(SimCallStateMachine.onRingTimeout(current, clock.nowMillis()))
                    }
                } else {
                    val current = _activeCall.value
                    if (current?.id == callId && current.state == CallState.DIALING) {
                        applyTransition(SimCallStateMachine.onIdle(_incomingCall.value, current, clock.nowMillis()))
                    }
                }
            }
    }

    private fun cancelTimeout() {
        callTimeoutJob?.cancel()
        callTimeoutJob = null
    }

    // ---------- Персистентность и журналы ----------

    private suspend fun persistSession(call: CallSession) {
        withContext(dispatchers.io) { database.callDao().upsertSession(call.toEntity()) }
    }

    private fun rebuildCallLog() {
        val appEntries = dbSessions.map { it.toLogEntry() }
        _callLog.value = CallLogDeduper.merge(appEntries, systemLogEntries)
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
