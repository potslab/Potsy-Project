package com.potslab.potsy.core.mock.companion

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.BadgeFrame
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.BleFrame
import com.potslab.potsy.core.model.BleFrameCodec
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.ChatStreamFrame
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.PotsyCtrlCodec
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerAlertFrame
import com.potslab.potsy.core.model.UiStateFrame
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Демо-BLE-клиент компаньона ESP32-S3: спаривание 6-значным кодом, батарея 74%,
 * буфер 12 КБ, прошивка 0.1.0, кадры Potsy Link кодируются реальным [BleFrameCodec].
 */
@Singleton
class MockCompanionBleClient @Inject constructor(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
) : CompanionBleClient {

    private val _state = MutableStateFlow(CompanionLinkState.LINKED)
    private val _device = MutableStateFlow<CompanionDevice?>(SystemFixtures.companionDevice)
    private val _scanResults = MutableStateFlow(SystemFixtures.scanDevices)
    private val _events = MutableSharedFlow<BleEvent>(replay = 1, extraBufferCapacity = 32)
    private val _preview = MutableStateFlow(SystemFixtures.companionPreview)

    /** Все отправленные на устройство кадры (для тестов и проверки превью). */
    val sentFrames: MutableList<BleFrame> = Collections.synchronizedList(mutableListOf())

    var brightness: Int = 3
        private set

    var screenTimeoutSec: Int = 30
        private set

    var theme: String = "cyan"
        private set

    override val state: StateFlow<CompanionLinkState> = _state.asStateFlow()

    override val device: StateFlow<CompanionDevice?> = _device.asStateFlow()

    override val scanResults: StateFlow<List<CompanionDevice>> = _scanResults.asStateFlow()

    override val events: Flow<BleEvent> = _events

    override val lastPreview: StateFlow<CompanionScreenPreview> = _preview.asStateFlow()

    override suspend fun scan(): List<CompanionDevice> {
        _state.value = CompanionLinkState.SCANNING
        delay(60)
        _scanResults.value = SystemFixtures.scanDevices
        _state.value = if (_device.value != null) CompanionLinkState.LINKED else CompanionLinkState.OFFLINE
        return _scanResults.value
    }

    override suspend fun startPairing(): AppResult<Unit> {
        _state.value = CompanionLinkState.PAIRING
        return AppResult.Success(Unit)
    }

    override suspend fun submitPairingCode(code: String): AppResult<Unit> {
        if (code.length != PotsyGatt.PAIRING_CODE_LENGTH || !code.all { it.isDigit() }) {
            return AppResult.Error("Неверный код привязки: нужны 6 цифр")
        }
        val candidate = _scanResults.value.firstOrNull() ?: SystemFixtures.scanDevices.first()
        _state.value = CompanionLinkState.PAIRING
        delay(40)
        val paired = candidate.copy(paired = true, lastSeenAt = clock.nowMillis())
        _device.value = paired
        _state.value = CompanionLinkState.LINKED
        _preview.update { it.copy(link = CompanionLinkState.LINKED, batteryPct = paired.batteryPct) }
        _events.tryEmit(BleEvent.Paired(deviceIdBytes(paired.id), code))
        _events.tryEmit(BleEvent.Connected(paired.id))
        return AppResult.Success(Unit)
    }

    override fun stopPairing() {
        if (_state.value == CompanionLinkState.PAIRING) {
            _state.value = if (_device.value != null) CompanionLinkState.LINKED else CompanionLinkState.OFFLINE
        }
    }

    override suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice> {
        if (code.length != PotsyGatt.PAIRING_CODE_LENGTH || !code.all { it.isDigit() }) {
            return AppResult.Error("Неверный код привязки: нужны 6 цифр")
        }
        val candidate =
            _scanResults.value.firstOrNull { it.id == deviceId }
                ?: SystemFixtures.scanDevices.firstOrNull { it.id == deviceId }
                ?: return AppResult.Error("Устройство не найдено: $deviceId")
        _state.value = CompanionLinkState.PAIRING
        delay(40)
        val paired = candidate.copy(paired = true, lastSeenAt = clock.nowMillis())
        _device.value = paired
        _state.value = CompanionLinkState.LINKED
        _preview.update { it.copy(link = CompanionLinkState.LINKED, batteryPct = paired.batteryPct) }
        _events.tryEmit(BleEvent.Connected(paired.id))
        return AppResult.Success(paired)
    }

    override suspend fun forget() {
        delay(20)
        _device.value = null
        _state.value = CompanionLinkState.OFFLINE
        _preview.update { it.copy(link = CompanionLinkState.OFFLINE) }
        _events.tryEmit(BleEvent.Disconnected("forgotten"))
    }

    override fun sendUiState(preview: CompanionScreenPreview) {
        _preview.value = preview
        recordFrame(BleCharacteristic.UI_STATE, BleFrameCodec.encodeJsonFrame(UiStateFrame.fromPreview(preview)))
    }

    override suspend fun sendChat(text: String, fromUser: Boolean) {
        val frame =
            ChatStreamFrame(
                type = if (fromUser) ChatStreamFrame.TYPE_USER else ChatStreamFrame.TYPE_DELTA,
                text = text,
            )
        recordFrame(BleCharacteristic.CHAT_STREAM, BleFrameCodec.encodeJsonFrame(frame))
        _preview.update { it.copy(lastChatText = text) }
    }

    override suspend fun sendStickerAlert(sticker: Sticker) {
        val frame =
            StickerAlertFrame(
                id = sticker.id,
                type = sticker.type.name,
                title = sticker.title,
                subtitle = sticker.subtitle,
                confidence = sticker.confidence,
                actions = listOf("accept", "decline"),
            )
        recordFrame(BleCharacteristic.STICKER_ALERT, BleFrameCodec.encodeJsonFrame(frame))
        _preview.update {
            it.copy(
                screen = "stickers",
                title = sticker.title,
                subtitle = sticker.subtitle,
                stickerBadge = it.stickerBadge + 1,
            )
        }
    }

    override suspend fun sendCallState(call: CallSession) {
        val avatar =
            when (call.state) {
                CallState.RINGING -> AvatarState.IDLE
                CallState.ACTIVE_AGENT, CallState.ACTIVE_USER -> AvatarState.CALL_ACTIVE
                else -> AvatarState.IDLE
            }
        // CTRL CALL_STATE (0x20): экран 240×240 рисует caller/summary/state/flags из него (docs/08 §4.2).
        recordFrame(
            BleCharacteristic.CTRL_EVENTS,
            BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.CALL_STATE, PotsyCtrlCodec.encodeCallState(call)),
        )
        val frame =
            UiStateFrame(
                screen = "call",
                avatar = avatar.name.lowercase(),
                link = if (_state.value == CompanionLinkState.LINKED) "linked" else "offline",
                battery = _preview.value.batteryPct,
                fw = PotsyGatt.FIRMWARE_VERSION,
                subtitle = call.goal ?: call.summary,
                title = call.party.name,
                badge = BadgeFrame(_preview.value.stickerBadge, _preview.value.unreadBadge),
            )
        recordFrame(BleCharacteristic.UI_STATE, BleFrameCodec.encodeJsonFrame(frame))
        _preview.update {
            it.copy(
                screen = "call",
                avatar = avatar,
                callState = call.state,
                callParty = call.party.name,
                subtitle = call.goal ?: call.summary,
                transcriptLine = if (call.state == CallState.ACTIVE_AGENT) "Агент ведёт звонок…" else null,
            )
        }
    }

    override suspend fun updateConfig(
        profile: CompanionButtonProfile,
        brightness: Int,
        screenTimeoutSec: Int,
        theme: String,
    ) {
        delay(20)
        this.brightness = brightness.coerceIn(1, 5)
        this.screenTimeoutSec = screenTimeoutSec.coerceIn(10, 120)
        this.theme = theme
        _device.update { device -> device?.copy(buttonProfile = profile) }
    }

    override suspend fun findDevice() {
        delay(50)
        _device.update { device -> device?.copy(lastSeenAt = clock.nowMillis()) }
    }

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> {
        delay(60)
        return AppResult.Success(
            OtaCtrlFrame(
                cmd = OtaCtrlFrame.CMD_INFO_RESULT,
                fw = PotsyGatt.FIRMWARE_VERSION,
                slot = "ota_0",
                free = 1_340_000,
            )
        )
    }

    override suspend fun rebootDevice(): AppResult<Unit> {
        delay(30)
        _events.tryEmit(BleEvent.Disconnected("reboot"))
        return AppResult.Success(Unit)
    }

    /** Инъекция события с устройства (кнопка/PTT/действие стикера) для демо и тестов. */
    fun emitEvent(event: BleEvent) {
        _events.tryEmit(event)
    }

    private fun recordFrame(characteristic: BleCharacteristic, frame: ByteArray) {
        sentFrames.add(BleFrame(characteristic, frame))
    }

    private fun deviceIdBytes(id: String): ByteArray {
        val raw = id.toByteArray(Charsets.UTF_8)
        return ByteArray(PotsyGatt.PAIRING_CODE_LENGTH) { i -> raw.getOrElse(i) { 0 } }
    }
}
