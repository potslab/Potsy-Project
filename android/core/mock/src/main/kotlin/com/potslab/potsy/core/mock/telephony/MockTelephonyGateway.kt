package com.potslab.potsy.core.mock.telephony

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallAction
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
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.TelephonyRoleState
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Демо-телефония: Режим A (SIP full-duplex с агентом), Режим B (SIM-скрининг),
 * секретарь «Занят» и handsfree через ESP32-S3.
 *
 * @Singleton: шлюз держит состояние звонка и инжектируется и как `TelephonyGateway`
 * (в VM), и как конкретный тип (в `MockTelephonyRepository`); без общей области
 * появлялись два экземпляра и события одного не доходили до подписчиков другого.
 */
@Singleton
class MockTelephonyGateway @Inject constructor(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
) : TelephonyGateway {

    private val _roleState = MutableStateFlow(SystemFixtures.roleState)
    private val _callLog = MutableStateFlow(SystemFixtures.callLog)
    private val _contacts = MutableStateFlow(SystemFixtures.contacts)
    private val _incomingCall = MutableStateFlow<CallSession?>(null)
    private val _activeCall = MutableStateFlow<CallSession?>(null)
    private val _transcript = MutableStateFlow<List<CallTranscriptEntry>>(emptyList())
    private val _screening = MutableStateFlow<ScreeningDecision?>(null)
    private val _schedules = MutableStateFlow(SystemFixtures.scheduledCalls)
    private val _secretary = MutableStateFlow(SystemFixtures.secretarySettings)

    private val pendingCalls = ConcurrentHashMap<String, CallSession>()
    private val counter = AtomicInteger(0)
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private var progressJob: Job? = null

    override fun roleState(): StateFlow<TelephonyRoleState> = _roleState.asStateFlow()

    override val supportsIncomingSimulation: Boolean = true

    override val supportsVoipEngine: Boolean = true

    override val supportsPluginTelephony: Boolean = true

    override fun callLog(): Flow<List<CallLogEntry>> = _callLog

    override fun contacts(query: String): Flow<List<Contact>> =
        _contacts.map { list ->
            val q = query.trim().lowercase()
            if (q.isEmpty()) list
            else list.filter { it.name.lowercase().contains(q) || it.phoneNumber.contains(q) || it.organization.orEmpty().lowercase().contains(q) }
        }

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> {
        val id = "call_${counter.incrementAndGet()}"
        val session =
            CallSession(
                id = id,
                party = CallParty(draft.contactName, draft.phoneNumber),
                direction = com.potslab.potsy.core.model.CallDirection.OUTGOING,
                mode = draft.mode,
                state = CallState.IDLE,
                startedAt = clock.nowMillis(),
                goal = draft.goal,
                draftId = draft.id,
                summary = "Ожидает подтверждения: ${draft.goal}",
            )
        pendingCalls[id] = session
        return AppResult.Success(session)
    }

    override suspend fun confirmCall(id: String): AppResult<CallSession> {
        val prepared = pendingCalls.remove(id) ?: return AppResult.Error("Нет подготовленного звонка: $id")
        val now = clock.nowMillis()
        if (prepared.mode == CallMode.SIM_SCREENING) {
            // Режим B: аудио остаётся у пользователя (системный набор), агент ведёт только суфлёр.
            val simActive =
                prepared.copy(
                    state = CallState.ACTIVE_USER,
                    startedAt = now,
                    handsfree = false,
                    audioRoute = AudioRoute.PHONE_MIC,
                    summary = "SIM-звонок: аудио у пользователя, агент — суфлёр",
                    recorded = false,
                )
            _activeCall.value = simActive
            _transcript.value = emptyList()
            return AppResult.Success(simActive)
        }
        if (prepared.mode != CallMode.SIP_VOIP) {
            return AppResult.Error("Режим «${prepared.mode.label}» не подключён")
        }
        val active =
            prepared.copy(
                state = CallState.ACTIVE_AGENT,
                startedAt = now,
                handsfree = true,
                audioRoute = AudioRoute.ESP32_HANDSFREE,
                summary = "Агент ведёт звонок: ${prepared.goal.orEmpty()}",
            )
        _incomingCall.value = null
        _activeCall.value = active
        _transcript.value = seedTranscript(active)
        startCallProgress(active.id)
        return AppResult.Success(active)
    }

    override suspend fun endCall(): AppResult<Unit> {
        val call = _activeCall.value ?: _incomingCall.value ?: return AppResult.Error("Нет активного звонка")
        finishCall(call)
        return AppResult.Success(Unit)
    }

    override suspend fun intercept(): AppResult<Unit> {
        val call = _activeCall.value ?: return AppResult.Error("Нет активного звонка")
        _activeCall.value =
            call.copy(
                state = CallState.ACTIVE_USER,
                handsfree = false,
                audioRoute = AudioRoute.PHONE_MIC,
                summary = "Пользователь перехватил звонок",
            )
        return AppResult.Success(Unit)
    }

    override suspend fun answerCall(id: String): AppResult<Unit> {
        val call = _incomingCall.value?.takeIf { it.id == id } ?: return AppResult.Error("Входящий звонок не найден: $id")
        val now = clock.nowMillis()
        val active =
            call.copy(
                state = CallState.ACTIVE_USER,
                startedAt = now,
                handsfree = true,
                audioRoute = AudioRoute.ESP32_HANDSFREE,
                summary = call.summary.ifBlank { "Пользователь ответил на звонок" },
            )
        _incomingCall.value = null
        _activeCall.value = active
        _transcript.value = seedTranscript(active)
        _screening.value = ScreeningDecision(id, CallAction.ANSWER, "Пользователь ответил вручную", rule = "user_answer")
        startCallProgress(active.id)
        return AppResult.Success(Unit)
    }

    override suspend fun declineCall(id: String): AppResult<Unit> {
        val call = _incomingCall.value?.takeIf { it.id == id } ?: return AppResult.Error("Входящий звонок не найден: $id")
        _screening.value = ScreeningDecision(id, CallAction.DECLINE, "Отклонён пользователем", rule = "user_decline")
        _incomingCall.value = null
        appendLog(call.copy(state = CallState.ENDED, endedAt = clock.nowMillis(), summary = "Звонок отклонён"))
        return AppResult.Success(Unit)
    }

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> {
        val call = _activeCall.value ?: return AppResult.Error("Нет активного звонка")
        _activeCall.value =
            call.copy(
                handsfree = enabled,
                audioRoute = if (enabled) AudioRoute.ESP32_HANDSFREE else AudioRoute.PHONE_MIC,
            )
        return AppResult.Success(Unit)
    }

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> {
        val call = _activeCall.value ?: return AppResult.Error("Нет активного звонка")
        _activeCall.value = call.copy(audioRoute = route, handsfree = route == AudioRoute.ESP32_HANDSFREE)
        return AppResult.Success(Unit)
    }

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) {
        _secretary.update {
            it.copy(
                busyAutoAnswerEnabled = enabled,
                greetingTemplate = greeting.ifBlank { it.greetingTemplate },
            )
        }
    }

    override suspend fun setSecretarySettings(settings: SecretarySettings) {
        _secretary.value = settings
    }

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> {
        val scheduled =
            if (request.id.isBlank()) request.copy(id = "sch_${counter.incrementAndGet()}") else request
        _schedules.update { list -> list.filterNot { it.id == scheduled.id } + scheduled }
        return AppResult.Success(scheduled)
    }

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> {
        val exists = _schedules.value.any { it.id == id }
        if (!exists) return AppResult.Error("Расписание не найдено: $id")
        _schedules.update { list -> list.filterNot { it.id == id } }
        return AppResult.Success(Unit)
    }

    override suspend fun simulateIncomingCall(party: CallParty, mode: CallMode): CallSession? {
        val secretaryEnabled = _secretary.value.busyAutoAnswerEnabled
        val id = "call_in_${counter.incrementAndGet()}"
        val now = clock.nowMillis()
        val isCourier = party.name.contains("Курьер", ignoreCase = true)
        val summary = if (isCourier) "Курьер, уточняет время доставки" else "Входящий звонок: ${party.name}"
        val call =
            CallSession(
                id = id,
                party = party,
                direction = com.potslab.potsy.core.model.CallDirection.INCOMING,
                mode = mode,
                state = CallState.RINGING,
                startedAt = now,
                goal = if (isCourier) "Уточнить время доставки" else "Входящий звонок",
                summary = summary,
                agentGreeting = if (secretaryEnabled) _secretary.value.greetingTemplate else null,
                isSecretary = secretaryEnabled,
                recorded = !secretaryEnabled && mode == CallMode.SIP_VOIP,
            )
        _incomingCall.value = call
        _screening.value =
            if (secretaryEnabled) {
                ScreeningDecision(
                    callId = id,
                    action = CallAction.ANSWER,
                    reason = "Режим «Занят»: отвечает агент-секретарь",
                    rule = "busy_auto_answer",
                )
            } else {
                ScreeningDecision(callId = id, action = CallAction.CALLBACK, reason = "Обычный входящий звонок", rule = "default")
            }
        if (secretaryEnabled) {
            scope.launch {
                delay(400)
                val current = _incomingCall.value
                if (current != null && current.id == id) {
                    val active =
                        current.copy(
                            state = CallState.ACTIVE_AGENT,
                            startedAt = clock.nowMillis(),
                            summary = if (isCourier) "Секретарь принял: курьер уточняет время доставки" else "Секретарь принял звонок",
                        )
                    _incomingCall.value = null
                    _activeCall.value = active
                    _transcript.value = seedTranscript(active)
                    if (isActive) startCallProgress(active.id)
                }
            }
        }
        return call
    }

    override val incomingCall: StateFlow<CallSession?> = _incomingCall.asStateFlow()

    override val activeCall: StateFlow<CallSession?> = _activeCall.asStateFlow()

    override val callTranscript: StateFlow<List<CallTranscriptEntry>> = _transcript.asStateFlow()

    override val screeningDecision: StateFlow<ScreeningDecision?> = _screening.asStateFlow()

    override val schedules: StateFlow<List<ScheduledCall>> = _schedules.asStateFlow()

    override val secretarySettings: StateFlow<SecretarySettings> = _secretary.asStateFlow()

    fun cancelScope() {
        scope.cancel()
    }

    private fun seedTranscript(call: CallSession): List<CallTranscriptEntry> {
        val name = call.party.name.lowercase()
        return when {
            name.contains("прян") -> SystemFixtures.restaurantTranscript.map { it.copy(callId = call.id) }
            name.contains("курьер") -> SystemFixtures.courierTranscript.map { it.copy(callId = call.id) }
            call.state == CallState.ACTIVE_USER ->
                listOf(
                    CallTranscriptEntry("${call.id}_t1", call.id, "Вы", SpeakerRole.USER, "Алло, слушаю.", 0, 1_800, clock.nowMillis()),
                    CallTranscriptEntry("${call.id}_t2", call.id, call.party.name, SpeakerRole.CONTACT, "Здравствуйте! Это по поводу вашего обращения.", 2_000, 5_000, clock.nowMillis()),
                )
            else -> emptyList()
        }
    }

    private fun startCallProgress(callId: String) {
        progressJob?.cancel()
        progressJob =
            scope.launch {
                while (isActive) {
                    delay(LIVE_TICK_MS)
                    val active = _activeCall.value ?: break
                    if (active.id != callId) break
                    val now = clock.nowMillis()
                    val elapsed = (now - active.startedAt).coerceAtLeast(0)
                    _activeCall.value = active.copy(durationMs = elapsed)
                    _transcript.update { list ->
                        // Живой дуплексный транскрипт: дописываем реплики до лимита.
                        if (list.size >= MAX_LIVE_TRANSCRIPT_LINES) return@update list
                        val last = list.lastOrNull() ?: return@update list
                        list +
                            last.copy(
                                id = "${callId}_live_${list.size + 1}",
                                startMs = last.endMs + 200,
                                endMs = last.endMs + 2_600,
                                timestamp = now,
                            )
                    }
                }
            }
    }

    private fun finishCall(call: CallSession) {
        progressJob?.cancel()
        progressJob = null
        val now = clock.nowMillis()
        val duration = if (call.durationMs > 0) call.durationMs else (now - call.startedAt).coerceAtLeast(1_000)
        val ended = call.copy(state = CallState.ENDED, endedAt = now, durationMs = duration)
        _activeCall.value = null
        _incomingCall.value = null
        appendLog(ended)
    }

    private fun appendLog(call: CallSession) {
        val entry =
            CallLogEntry(
                id = "log_${call.id}",
                party = call.party,
                direction = call.direction,
                mode = call.mode,
                state = CallState.ENDED,
                startedAt = call.startedAt,
                durationMs = call.durationMs,
                summary = call.summary.ifBlank { call.goal.orEmpty() },
                stickerIds = emptyList(),
                recorded = call.recorded,
            )
        _callLog.update { list -> listOf(entry) + list.filterNot { it.id == entry.id } }
    }

    private companion object {
        const val LIVE_TICK_MS = 700L
        const val MAX_LIVE_TRANSCRIPT_LINES = 8
    }
}
