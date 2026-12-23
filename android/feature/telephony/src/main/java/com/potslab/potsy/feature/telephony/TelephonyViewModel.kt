package com.potslab.potsy.feature.telephony

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.model.AudioRoute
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
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние телефонии: режимы A/B/C, звонок, транскрипт, секретарь, журнал, расписание. */
data class TelephonyUiState(
    val subTab: Int = 0,
    val roleState: TelephonyRoleState = TelephonyRoleState(),
    val incoming: CallSession? = null,
    val active: CallSession? = null,
    val transcript: List<CallTranscriptEntry> = emptyList(),
    val callLog: List<CallLogEntry> = emptyList(),
    val schedules: List<ScheduledCall> = emptyList(),
    val secretary: SecretarySettings = SecretarySettings(),
    val contacts: List<Contact> = emptyList(),
    val filteringContacts: List<Contact> = emptyList(),
    val screening: ScreeningDecision? = null,
    val selectedMode: CallMode = CallMode.SIP_VOIP,
    val sipHost: String = "sip.potsy.local",
    val sipUser: String = "alexey",
    val sipPassword: String = "",
    val ttsVoice: String = "ru_irina_medium",
    val sttVariant: String = "gigaam-v4-ctc-int8",
    val voipEngineAvailable: Boolean = true,
    val pluginEngineAvailable: Boolean = true,
    val allowedData: Set<String> = CallPreviewOptions.DEFAULT_ALLOWED_DATA,
    val callLimitIndex: Int = CallPreviewOptions.DEFAULT_LIMIT_INDEX,
    val simRestrictionsAck: Boolean = false,
    val busyEnabled: Boolean = false,
    val greetingDraft: String = "",
    val contactQuery: String = "",
    val draftContactName: String = "",
    val draftPhone: String = "",
    val draftGoal: String = "Уточнить время и детали",
    val outgoingPreview: CallSession? = null,
    val scheduleContact: String = "",
    val schedulePhone: String = "",
    val scheduleGoal: String = "",
    val scheduleWhenIndex: Int = 2,
    val scheduleRepeatIndex: Int = 0,
    val scheduleLimitIndex: Int = 1,
    val permissionsTick: Int = 0,
    val supportsSimulation: Boolean = false,
    val screeningPolicy: ScreeningPolicy = ScreeningPolicy(),
    val blacklistDraft: String = "",
    val whitelistDraft: String = "",
    val message: String? = null,
) {
    companion object {
        val SUB_TABS = listOf("Режимы", "Журнал", "Расписание")
        val UNKNOWN_POLICY_OPTIONS = listOf("Пропускать (обычный звонок)", "Приглушать (тихий ринг)", "Отклонять", "Пропуск без уведомления")
        val TTS_VOICES = listOf("ru_irina_medium", "ru_dmitry_medium", "ru_openvoice_high", "cloud:alloy")
        val STT_VARIANTS = listOf("gigaam-v4-ctc-int8", "gigaam-v4-rnnt-int8", "gigaam-v4-multilingual-v2")
        val TTS_LABELS = TTS_VOICES.map(::ttsHumanLabel)
        val STT_LABELS = STT_VARIANTS.map(::sttHumanLabel)
        val WHEN_OPTIONS = listOf("Через 15 мин", "Через 30 мин", "Через 1 час", "Через 2 часа", "Завтра 10:00")
        val WHEN_MINUTES = listOf(15L, 30L, 60L, 120L, 24L * 60L)
        val REPEAT_OPTIONS = listOf("Один раз", "Ежедневно", "По будням", "Еженедельно")
        val REPEAT_RULES = listOf<String?>(null, "daily", "weekdays", "weekly")
        val LIMIT_OPTIONS = listOf("60 с", "120 с", "300 с")
        val LIMIT_SECONDS = listOf(60, 120, 300)
        val ROUTE_OPTIONS = listOf("Телефон", "ESP32", "BT-гарнитура")
        val ROUTES = listOf(AudioRoute.PHONE_MIC, AudioRoute.ESP32_HANDSFREE, AudioRoute.BT_HEADSET)

        /** Индекс опции маршрута в [ROUTE_OPTIONS] для состояния активного звонка. */
        fun routeIndex(route: AudioRoute): Int =
            when (route) {
                AudioRoute.PHONE_MIC, AudioRoute.PHONE_SPEAKER -> 0
                AudioRoute.ESP32_HANDSFREE -> 1
                AudioRoute.BT_HEADSET -> 2
            }
    }
}

/**
 * ViewModel телефонии: режимы A (VoIP/SIP) / B (SIM CallScreening) / C (плагин),
 * подготовка и подтверждение исходящего звонка, активный AI-звонок с перехватом,
 * секретарь «Занят», журнал вызовов и расписание звонков.
 */
class TelephonyViewModel(
    private val repository: TelephonyRepository,
    private val gateway: TelephonyGateway,
    private val policyStorage: ScreeningPolicyStorage,
) : ViewModel() {

    private val _ui = MutableStateFlow(TelephonyUiState())
    val uiState: StateFlow<TelephonyUiState> = _ui.asStateFlow()
    private val counter = AtomicInteger(0)

    init {
        _ui.update {
            it.copy(
                screeningPolicy = policyStorage.load(),
                supportsSimulation = gateway.supportsIncomingSimulation,
                voipEngineAvailable = gateway.supportsVoipEngine,
                pluginEngineAvailable = gateway.supportsPluginTelephony,
            )
        }
        gateway.refreshRoleState()
        viewModelScope.launch { repository.roleState.collect { s -> _ui.update { it.copy(roleState = s) } } }
        viewModelScope.launch { repository.incomingCall.collect { c -> _ui.update { it.copy(incoming = c) } } }
        viewModelScope.launch { repository.activeCall.collect { c -> _ui.update { it.copy(active = c) } } }
        viewModelScope.launch { repository.transcript.collect { t -> _ui.update { it.copy(transcript = t) } } }
        viewModelScope.launch { repository.callLog.collect { l -> _ui.update { it.copy(callLog = l) } } }
        viewModelScope.launch { repository.schedules.collect { s -> _ui.update { it.copy(schedules = s) } } }
        viewModelScope.launch {
            repository.secretary.collect { s ->
                _ui.update { state ->
                    state.copy(
                        secretary = s,
                        busyEnabled = s.busyAutoAnswerEnabled,
                        greetingDraft = if (state.greetingDraft.isBlank()) s.greetingTemplate else state.greetingDraft,
                    )
                }
            }
        }
        viewModelScope.launch { repository.contacts.collect { c -> _ui.update { it.copy(contacts = c, filteringContacts = if (it.contactQuery.isBlank()) c else it.filteringContacts) } } }
        viewModelScope.launch { repository.screeningDecision.collect { d -> _ui.update { it.copy(screening = d) } } }
    }

    fun setSubTab(index: Int) {
        _ui.update { it.copy(subTab = index.coerceIn(0, TelephonyUiState.SUB_TABS.lastIndex)) }
    }

    /** Перечитывает роли/разрешения после системного диалога и обновляет статусы в UI. */
    fun refreshRoles() {
        gateway.refreshRoleState()
        _ui.update { it.copy(permissionsTick = it.permissionsTick + 1) }
    }

    fun postMessage(text: String) {
        _ui.update { it.copy(message = text) }
    }

    // ---------- Правила скрининга: списки и неизвестные номера ----------

    fun updateBlacklistDraft(value: String) {
        _ui.update { it.copy(blacklistDraft = value) }
    }

    fun updateWhitelistDraft(value: String) {
        _ui.update { it.copy(whitelistDraft = value) }
    }

    fun addToBlacklist() {
        val number = _ui.value.blacklistDraft.trim()
        if (number.isEmpty()) {
            _ui.update { it.copy(message = "Введите номер для чёрного списка") }
            return
        }
        if (number in _ui.value.screeningPolicy.blacklist) {
            _ui.update { it.copy(message = "Номер уже в чёрном списке") }
            return
        }
        updatePolicy { it.copy(blacklist = it.blacklist + number) }
        _ui.update { it.copy(blacklistDraft = "", message = "Добавлено в чёрный список: $number") }
    }

    fun addToWhitelist() {
        val number = _ui.value.whitelistDraft.trim()
        if (number.isEmpty()) {
            _ui.update { it.copy(message = "Введите номер для белого списка") }
            return
        }
        if (number in _ui.value.screeningPolicy.whitelist) {
            _ui.update { it.copy(message = "Номер уже в белом списке") }
            return
        }
        updatePolicy { it.copy(whitelist = it.whitelist + number) }
        _ui.update { it.copy(whitelistDraft = "", message = "Добавлено в белый список: $number") }
    }

    fun removeFromBlacklist(number: String) {
        updatePolicy { it.copy(blacklist = it.blacklist - number) }
        _ui.update { it.copy(message = "Убрано из чёрного списка: $number") }
    }

    fun removeFromWhitelist(number: String) {
        updatePolicy { it.copy(whitelist = it.whitelist - number) }
        _ui.update { it.copy(message = "Убрано из белого списка: $number") }
    }

    fun setUnknownCallerPolicyByIndex(index: Int) {
        val policy = UnknownCallerPolicy.entries.getOrNull(index) ?: return
        updatePolicy { it.copy(unknownCallerPolicy = policy) }
        _ui.update { it.copy(message = "Неизвестные номера: ${TelephonyUiState.UNKNOWN_POLICY_OPTIONS[index]}") }
    }

    private fun updatePolicy(transform: (ScreeningPolicy) -> ScreeningPolicy) {
        val updated = transform(_ui.value.screeningPolicy)
        policyStorage.save(updated)
        _ui.update { it.copy(screeningPolicy = updated) }
    }

    fun selectMode(mode: CallMode) {
        _ui.update { it.copy(selectedMode = mode, message = "Режим телефонии: ${mode.label}") }
    }

    fun selectModeByIndex(index: Int) {
        CallMode.entries.getOrNull(index)?.let(::selectMode)
    }

    fun updateSipHost(value: String) = _ui.update { it.copy(sipHost = value) }
    fun updateSipUser(value: String) = _ui.update { it.copy(sipUser = value) }
    fun updateSipPassword(value: String) = _ui.update { it.copy(sipPassword = value) }

    fun setTtsVoiceByIndex(index: Int) {
        TelephonyUiState.TTS_VOICES.getOrNull(index)?.let { voice -> _ui.update { it.copy(ttsVoice = voice) } }
    }

    fun setSttVariantByIndex(index: Int) {
        TelephonyUiState.STT_VARIANTS.getOrNull(index)?.let { variant -> _ui.update { it.copy(sttVariant = variant) } }
    }

    /** Чип «Разрешённые данные» в предпросмотре звонка: что агенту можно озвучивать. */
    fun toggleAllowedData(label: String) {
        _ui.update { state ->
            val next = if (label in state.allowedData) state.allowedData - label else state.allowedData + label
            state.copy(allowedData = next)
        }
    }

    fun setCallLimitByIndex(index: Int) {
        if (index in CallPreviewOptions.LIMIT_LABELS.indices) {
            _ui.update { it.copy(callLimitIndex = index) }
        }
    }

    fun setSimRestrictionsAck(ack: Boolean) {
        _ui.update { it.copy(simRestrictionsAck = ack) }
    }

    fun updateGreeting(value: String) {
        _ui.update { it.copy(greetingDraft = value) }
    }

    fun setBusy(enabled: Boolean) {
        val greeting = _ui.value.greetingDraft.ifBlank { _ui.value.secretary.greetingTemplate }
        _ui.update { it.copy(busyEnabled = enabled, message = if (enabled) "Секретарь принимает звонки" else "Автоприём выключен") }
        viewModelScope.launch { repository.setBusyAutoAnswer(enabled, greeting) }
    }

    fun saveGreeting() {
        val greeting = _ui.value.greetingDraft.trim()
        if (greeting.isEmpty()) {
            _ui.update { it.copy(message = "Приветствие не может быть пустым") }
            return
        }
        viewModelScope.launch {
            repository.setBusyAutoAnswer(_ui.value.busyEnabled, greeting)
            _ui.update { it.copy(message = "Приветствие сохранено") }
        }
    }

    // ---------- Исходящий звонок ----------

    fun updateContactQuery(value: String) {
        _ui.update { it.copy(contactQuery = value, filteringContacts = if (value.isBlank()) it.contacts else it.filteringContacts) }
        viewModelScope.launch {
            val found = repository.searchContacts(value)
            _ui.update { it.copy(filteringContacts = found) }
        }
    }

    fun pickContact(contact: Contact) {
        _ui.update { it.copy(draftContactName = contact.name, draftPhone = contact.phoneNumber, contactQuery = "") }
    }

    fun updateDraftName(value: String) = _ui.update { it.copy(draftContactName = value) }
    fun updateDraftPhone(value: String) = _ui.update { it.copy(draftPhone = value) }
    fun updateDraftGoal(value: String) = _ui.update { it.copy(draftGoal = value) }

    fun prepareCall() {
        val state = _ui.value
        val name = state.draftContactName.trim()
        val goal = state.draftGoal.trim()
        if (name.isEmpty()) {
            _ui.update { it.copy(message = "Укажите контакт или имя для звонка") }
            return
        }
        if (goal.isEmpty()) {
            _ui.update { it.copy(message = "Укажите цель звонка — агент будет следовать ей") }
            return
        }
        val draft =
            CallDraft(
                id = "draft_${counter.incrementAndGet()}",
                contactName = name,
                phoneNumber = state.draftPhone.trim().ifEmpty { null },
                goal = goal,
                scheduledAt = null,
                mode = state.selectedMode,
            )
        viewModelScope.launch {
            when (val result = repository.prepareCall(draft)) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            outgoingPreview = result.value,
                            message = "Предпросмотр звонка готов: ${result.value.party.name}",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun cancelPreview() {
        _ui.update { it.copy(outgoingPreview = null, message = null) }
    }

    fun confirmCall() {
        val preview = _ui.value.outgoingPreview ?: return
        viewModelScope.launch {
            // Прод-заглушка движка Режима A кидает NotImplementedError: не выпускаем его
            // из viewModelScope (иначе краш Main), а показываем пользовательскую причину.
            val result =
                try {
                    repository.confirmCall(preview.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NotImplementedError) {
                    AppResult.Error("VoIP-звонки в этой сборке недоступны — подключим движок позже")
                } catch (e: Throwable) {
                    AppResult.Error(e.message ?: "Не удалось начать звонок — попробуйте ещё раз")
                }
            when (result) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            outgoingPreview = null,
                            active = result.value,
                            draftContactName = "",
                            draftPhone = "",
                            message = "Звонок агенту поручен: ${result.value.party.name}",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun endCall() {
        viewModelScope.launch {
            when (val result = repository.endCall()) {
                is AppResult.Success -> _ui.update { it.copy(message = "Звонок завершён") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun intercept() {
        viewModelScope.launch {
            when (val result = repository.intercept()) {
                is AppResult.Success -> _ui.update { it.copy(message = "Вы перехватили звонок") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun toggleHandsfree() {
        val enabled = !(_ui.value.active?.handsfree ?: false)
        viewModelScope.launch {
            when (val result = repository.setHandsfree(enabled)) {
                is AppResult.Success -> _ui.update { it.copy(message = if (enabled) "Handsfree (ESP32) включён" else "Handsfree выключен") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    /** Переключает маршрут аудио активного звонка (телефон / ESP32 / BT-гарнитура). */
    fun setAudioRoute(route: AudioRoute) {
        viewModelScope.launch {
            when (val result = repository.setAudioRoute(route)) {
                is AppResult.Success ->
                    _ui.update { state ->
                        state.copy(
                            active =
                                state.active?.copy(
                                    audioRoute = route,
                                    handsfree = route == AudioRoute.ESP32_HANDSFREE,
                                ),
                            message = "Маршрут аудио: ${TelephonyUiState.ROUTE_OPTIONS[TelephonyUiState.routeIndex(route)]}",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun setAudioRouteByIndex(index: Int) {
        TelephonyUiState.ROUTES.getOrNull(index)?.let(::setAudioRoute)
    }

    fun answerIncoming() {
        val id = _ui.value.incoming?.id ?: return
        viewModelScope.launch {
            when (val result = repository.answerIncoming(id)) {
                is AppResult.Success -> _ui.update { it.copy(message = "Входящий звонок принят") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun declineIncoming() {
        val id = _ui.value.incoming?.id ?: return
        viewModelScope.launch {
            when (val result = repository.declineIncoming(id)) {
                is AppResult.Success -> _ui.update { it.copy(message = "Входящий звонок отклонён") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun simulateIncomingCall() {
        if (!_ui.value.supportsSimulation) {
            _ui.update { it.copy(message = "Входящие звонки обрабатывает системный скрининг звонков") }
            return
        }
        viewModelScope.launch {
            val call = gateway.simulateIncomingCall(CallParty("Курьер (доставка)", "+7 (926) 000-11-22", "c_2"), CallMode.SIM_SCREENING)
            _ui.update { it.copy(message = if (call != null) "Входящий звонок: ${call.party.name}" else "Не удалось смоделировать звонок") }
        }
    }

    fun reuseLogEntry(entry: CallLogEntry) {
        _ui.update {
            it.copy(
                draftContactName = entry.party.name,
                draftPhone = entry.party.number.orEmpty(),
                subTab = 0,
                message = "Черновик из журнала: ${entry.party.name}",
            )
        }
    }

    // ---------- Расписание ----------

    fun updateScheduleContact(value: String) = _ui.update { it.copy(scheduleContact = value) }
    fun updateSchedulePhone(value: String) = _ui.update { it.copy(schedulePhone = value) }
    fun updateScheduleGoal(value: String) = _ui.update { it.copy(scheduleGoal = value) }
    fun setScheduleWhenByIndex(index: Int) {
        TelephonyUiState.WHEN_OPTIONS.getOrNull(index)?.let { _ui.update { state -> state.copy(scheduleWhenIndex = index) } }
    }
    fun setScheduleRepeatByIndex(index: Int) {
        TelephonyUiState.REPEAT_OPTIONS.getOrNull(index)?.let { _ui.update { state -> state.copy(scheduleRepeatIndex = index) } }
    }
    fun setScheduleLimitByIndex(index: Int) {
        TelephonyUiState.LIMIT_OPTIONS.getOrNull(index)?.let { _ui.update { state -> state.copy(scheduleLimitIndex = index) } }
    }

    fun pickScheduleContact(contact: Contact) {
        _ui.update { it.copy(scheduleContact = contact.name, schedulePhone = contact.phoneNumber) }
    }

    fun createSchedule() {
        val state = _ui.value
        val contact = state.scheduleContact.trim()
        val goal = state.scheduleGoal.trim()
        if (contact.isEmpty()) {
            _ui.update { it.copy(message = "Укажите, кому звонить") }
            return
        }
        if (goal.isEmpty()) {
            _ui.update { it.copy(message = "Укажите цель звонка") }
            return
        }
        val request =
            ScheduledCall(
                id = "sched_${counter.incrementAndGet()}",
                contactName = contact,
                phoneNumber = state.schedulePhone.trim().ifEmpty { null },
                goal = goal,
                scheduledAt = System.currentTimeMillis() + TelephonyUiState.WHEN_MINUTES[state.scheduleWhenIndex] * 60_000L,
                repeatRule = TelephonyUiState.REPEAT_RULES[state.scheduleRepeatIndex],
                enabled = true,
                mode = state.selectedMode,
                maxDurationSec = TelephonyUiState.LIMIT_SECONDS[state.scheduleLimitIndex],
            )
        viewModelScope.launch {
            when (val result = repository.scheduleCall(request)) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            scheduleContact = "",
                            schedulePhone = "",
                            scheduleGoal = "",
                            message = "Звонок запланирован: ${result.value.contactName} (${TelephonyUiState.WHEN_OPTIONS[state.scheduleWhenIndex]})",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun cancelSchedule(id: String) {
        viewModelScope.launch {
            when (val result = repository.cancelScheduledCall(id)) {
                is AppResult.Success -> _ui.update { it.copy(message = "Расписание отменено: $id") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }

    internal fun isCallActive(): Boolean = _ui.value.active?.state != null && _ui.value.active?.state != CallState.ENDED
}
