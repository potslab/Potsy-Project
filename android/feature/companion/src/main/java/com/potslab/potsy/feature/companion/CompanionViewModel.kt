package com.potslab.potsy.feature.companion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CompanionButton
import com.potslab.potsy.core.model.CompanionButtonAction
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionGesture
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.OtaCtrlFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние пространства LINK → Компаньон: BLE-связь, превью экрана, настройки кнопок. */
data class CompanionUiState(
    val linkState: CompanionLinkState = CompanionLinkState.OFFLINE,
    val device: CompanionDevice? = null,
    val scanResults: List<CompanionDevice> = emptyList(),
    val preview: CompanionScreenPreview = CompanionScreenPreview(),
    val buttonProfile: CompanionButtonProfile = CompanionButtonProfile.THREE_BUTTONS,
    val brightness: Int = 3,
    val screenTimeoutSec: Int = 30,
    val theme: String = "cyan",
    val pairingTargetId: String? = null,
    val pairingCode: String = "",
    val pairingMode: Boolean = false,
    val buttonActions: Map<CompanionButton, CompanionButtonAction> =
        mapOf(
            CompanionButton.TALK to CompanionButtonAction.PTT,
            CompanionButton.UP to CompanionButtonAction.NEXT_SCREEN,
            CompanionButton.DOWN to CompanionButtonAction.PREV_SCREEN,
        ),
    val otaInfo: OtaCtrlFrame? = null,
    val eventLog: List<String> = emptyList(),
    val scanning: Boolean = false,
    val message: String? = null,
) {
    companion object {
        val THEMES = listOf("cyan", "violet", "amber", "mint")
        val TIMEOUTS = listOf(10, 15, 30, 60)
        const val CODE_LENGTH = 6
    }
}

/**
 * ViewModel Компаньона: сканирование и спаривание BLE (6-значный код), живое превью
 * экрана ESP32-S3, профили кнопок и назначение действий, яркость/таймаут/тема,
 * «Найти устройство», OTA, показ уведомления звонка на устройстве.
 */
class CompanionViewModel(
    private val repository: CompanionRepository,
    private val ble: CompanionBleClient,
) : ViewModel() {

    private val _ui = MutableStateFlow(CompanionUiState())
    val uiState: StateFlow<CompanionUiState> = _ui.asStateFlow()
    private var callCounter = 0

    init {
        viewModelScope.launch { repository.linkState.collect { s -> _ui.update { it.copy(linkState = s) } } }
        viewModelScope.launch { repository.device.collect { d -> _ui.update { it.copy(device = d) } } }
        viewModelScope.launch { repository.scanResults.collect { list -> _ui.update { it.copy(scanResults = list) } } }
        viewModelScope.launch { repository.preview.collect { p -> _ui.update { it.copy(preview = p) } } }
        viewModelScope.launch { repository.buttonProfile.collect { p -> _ui.update { it.copy(buttonProfile = p) } } }
        viewModelScope.launch { repository.brightness.collect { b -> _ui.update { it.copy(brightness = b) } } }
        viewModelScope.launch { repository.screenTimeoutSec.collect { t -> _ui.update { it.copy(screenTimeoutSec = t) } } }
        viewModelScope.launch {
            repository.events.collect { event ->
                val pairingNote =
                    when (event) {
                        is BleEvent.Paired -> "Привязка подтверждена"
                        is BleEvent.Connected -> "Устройство подключено"
                        is BleEvent.Error -> event.message
                        else -> null
                    }
                _ui.update { state ->
                    state.copy(
                        eventLog = (listOf(describeEvent(event)) + state.eventLog).take(12),
                        message = if (state.pairingMode && pairingNote != null) pairingNote else state.message,
                        pairingMode = if (event is BleEvent.Paired || event is BleEvent.Connected) false else state.pairingMode,
                    )
                }
            }
        }
    }

    /** Режим привязки Potsy Link: телефон поднимает GATT server + рекламу сервиса Potsy. */
    fun startPairingMode() {
        if (_ui.value.pairingMode) return
        _ui.update { it.copy(message = "Включение режима привязки…") }
        viewModelScope.launch {
            when (val result = ble.startPairing()) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            pairingMode = true,
                            pairingTargetId = null,
                            pairingCode = "",
                            message = "Введите код с экрана устройства",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(pairingMode = false, message = result.message) }
            }
        }
    }

    /** Подтверждение 6-значного кода с экрана устройства (сверяется с PAIR_HELLO). */
    fun submitPairingCode() {
        val code = _ui.value.pairingCode
        if (code.length != CompanionUiState.CODE_LENGTH) {
            _ui.update { it.copy(message = "Код должен состоять из 6 цифр") }
            return
        }
        viewModelScope.launch {
            when (val result = ble.submitPairingCode(code)) {
                is AppResult.Success -> _ui.update { it.copy(message = "Код принят. Ожидание подключения устройства…") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun cancelPairingMode() {
        ble.stopPairing()
        _ui.update { it.copy(pairingMode = false, pairingCode = "", message = "Режим привязки выключен") }
    }

    fun onBlePermissionsDenied() {
        _ui.update {
            it.copy(
                pairingMode = false,
                message = "Нужны разрешения Bluetooth (рядом с устройствами): разрешите доступ и повторите",
            )
        }
    }

    fun startScan() {
        if (_ui.value.scanning) return
        _ui.update { it.copy(scanning = true, message = "Поиск устройств BLE…") }
        viewModelScope.launch {
            repository.startScan()
            _ui.update { it.copy(scanning = false, message = "Найдено устройств: ${repoScanSize()}") }
        }
    }

    private fun repoScanSize(): Int = _ui.value.scanResults.size

    fun beginPair(deviceId: String) {
        _ui.update { it.copy(pairingTargetId = deviceId, pairingCode = "", message = "Введите 6-значный код с экрана устройства") }
    }

    fun cancelPair() {
        _ui.update { it.copy(pairingTargetId = null, pairingCode = "") }
    }

    fun updatePairingCode(value: String) {
        val digits = value.filter { it.isDigit() }.take(CompanionUiState.CODE_LENGTH)
        _ui.update { it.copy(pairingCode = digits) }
    }

    fun submitPair() {
        val state = _ui.value
        val target = state.pairingTargetId ?: return
        if (state.pairingCode.length != CompanionUiState.CODE_LENGTH) {
            _ui.update { it.copy(message = "Код должен состоять из 6 цифр") }
            return
        }
        viewModelScope.launch {
            when (val result = repository.pair(target, state.pairingCode)) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            pairingTargetId = null,
                            pairingCode = "",
                            message = "Спаривание успешно: ${result.value.name}",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun forgetDevice() {
        viewModelScope.launch {
            repository.forget()
            _ui.update { it.copy(message = "Устройство отвязано", otaInfo = null) }
        }
    }

    fun selectButtonProfile(profile: CompanionButtonProfile) {
        viewModelScope.launch {
            repository.updateConfig(
                profile = profile,
                brightness = _ui.value.brightness,
                screenTimeoutSec = _ui.value.screenTimeoutSec,
            )
            _ui.update { it.copy(message = "Профиль кнопок: ${profile.label}") }
        }
    }

    fun selectButtonProfileByIndex(index: Int) {
        CompanionButtonProfile.entries.getOrNull(index)?.let(::selectButtonProfile)
    }

    fun setBrightness(value: Int) {
        val clamped = value.coerceIn(1, 5)
        viewModelScope.launch {
            repository.updateConfig(
                profile = _ui.value.buttonProfile,
                brightness = clamped,
                screenTimeoutSec = _ui.value.screenTimeoutSec,
            )
        }
    }

    fun setScreenTimeout(seconds: Int) {
        viewModelScope.launch {
            repository.updateConfig(
                profile = _ui.value.buttonProfile,
                brightness = _ui.value.brightness,
                screenTimeoutSec = seconds,
            )
        }
    }

    fun setScreenTimeoutByIndex(index: Int) {
        CompanionUiState.TIMEOUTS.getOrNull(index)?.let(::setScreenTimeout)
    }

    fun setTheme(theme: String) {
        _ui.update { it.copy(theme = theme, message = "Тема устройства: $theme") }
    }

    fun setThemeByIndex(index: Int) {
        CompanionUiState.THEMES.getOrNull(index)?.let(::setTheme)
    }

    fun assignAction(button: CompanionButton, action: CompanionButtonAction) {
        _ui.update { it.copy(buttonActions = it.buttonActions + (button to action), message = "${button.label} → ${action.label}") }
    }

    fun findDevice() {
        viewModelScope.launch {
            repository.findDevice()
            _ui.update { it.copy(message = "Команда «Найти устройство» отправлена") }
        }
    }

    fun requestOtaInfo() {
        viewModelScope.launch {
            when (val result = repository.requestOtaInfo()) {
                is AppResult.Success ->
                    _ui.update { it.copy(otaInfo = result.value, message = "OTA: ${result.value.fw ?: "—"} · слот ${result.value.slot ?: "—"}") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun rebootDevice() {
        viewModelScope.launch {
            repository.reboot()
            _ui.update { it.copy(message = "Команда перезагрузки отправлена") }
        }
    }

    /** Показ уведомления входящего звонка на экране ESP32-S3 (через UI_STATE фрейм). */
    fun notifyIncomingCallOnDevice() {
        callCounter += 1
        val call =
            CallSession(
                id = "call_notify_$callCounter",
                party = CallParty(name = "Курьер (доставка)", number = "+7 (926) 000-11-22"),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.RINGING,
                goal = "Уведомить о звонке",
                agentGreeting = "Курьер, уточняет время доставки",
                isSecretary = true,
            )
        viewModelScope.launch {
            ble.sendCallState(call)
            _ui.update { it.copy(message = "Звонок показан на устройстве: ${call.party.name}") }
        }
    }

    fun simulatePreviewState() {
        val current = _ui.value.preview
        val next =
            current.copy(
                avatar = if (current.avatar == AvatarState.IDLE) AvatarState.LISTENING else AvatarState.IDLE,
                unreadBadge = (current.unreadBadge + 1) % 5,
            )
        viewModelScope.launch {
            ble.sendUiState(next)
            _ui.update { it.copy(message = "Превью экрана обновлено и отправлено на устройство") }
        }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }
}

internal fun describeEvent(event: BleEvent): String =
    when (event) {
        is BleEvent.Button ->
            "Кнопка ${event.button.label} · ${
                when (event.gesture) {
                    CompanionGesture.CLICK -> "клик"
                    CompanionGesture.DOUBLE -> "двойной клик"
                    CompanionGesture.LONG -> "долгое нажатие"
                    CompanionGesture.HOLD_START -> "удержание"
                    CompanionGesture.HOLD_RELEASE -> "отпущено"
                }
            } · #${event.seq}"
        is BleEvent.CallAction -> "Звонок: ${event.action}"
        is BleEvent.StickerAction -> "Стикер ${event.stickerId ?: "—"}: ${event.action}"
        is BleEvent.PttFrame ->
            "PTT: ${
                when (event.state) {
                    com.potslab.potsy.core.model.PttState.START -> "нажатие"
                    com.potslab.potsy.core.model.PttState.STOP -> "отпущено"
                    com.potslab.potsy.core.model.PttState.CANCEL -> "отменено"
                }
            }"
        is BleEvent.ChatFromDevice -> "Чат: ${event.text.take(40)}"
        is BleEvent.Paired -> "Спаривание: код ${event.code}"
        is BleEvent.Connected -> "Подключено: ${event.deviceId ?: "—"}"
        is BleEvent.Disconnected -> "Отключено${event.reason?.let { ": $it" }.orEmpty()}"
        is BleEvent.OtaInfo -> "OTA: ${event.firmwareVersion} · слот ${event.slot} · свободно ${event.freeBytes} Б"
        is BleEvent.Error -> "Ошибка: ${event.message}"
    }
