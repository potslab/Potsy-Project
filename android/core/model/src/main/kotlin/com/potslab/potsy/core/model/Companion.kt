package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class CompanionLinkState { OFFLINE, SCANNING, PAIRING, LINKED, ERROR }

@Serializable
enum class CompanionButtonProfile(val label: String) {
    THREE_BUTTONS("3 кнопки"),
    TOUCH_ONE_BUTTON("Тач + 1 кнопка"),
}

@Serializable
enum class CompanionButton(val id: Int, val label: String) {
    TALK(0, "TALK"),
    UP(1, "UP"),
    DOWN(2, "DOWN"),
}

@Serializable
enum class CompanionGesture(val id: Int) {
    CLICK(0),
    DOUBLE(1),
    LONG(2),
    HOLD_START(3),
    HOLD_RELEASE(4),
}

@Serializable
enum class CompanionButtonAction(val label: String) {
    PTT("PTT"),
    NEXT_SCREEN("Следующий экран"),
    PREV_SCREEN("Предыдущий экран"),
    OPEN_AGENT("Агент"),
    ACCEPT_STICKER("Принять стикер"),
    DECLINE_STICKER("Отклонить стикер"),
    CALL_ANSWER("Ответить"),
    CALL_DECLINE("Отклонить звонок"),
    SPEAKER("Спикер"),
    VOLUME_UP("Громкость +"),
    VOLUME_DOWN("Громкость −"),
    MENU("Меню"),
    NONE("—"),
}

@Serializable
enum class PttState(val id: Int) {
    START(0),
    STOP(1),
    CANCEL(2),
}

@Serializable
data class CompanionScreenPreview(
    val screen: String = "idle",
    val avatar: AvatarState = AvatarState.IDLE,
    val link: CompanionLinkState = CompanionLinkState.LINKED,
    val batteryPct: Int = 74,
    val firmwareVersion: String = PotsyGatt.FIRMWARE_VERSION,
    val clockEpochSec: Long = 0,
    val tzOffsetMin: Int = 180,
    val title: String = "Сегодня",
    val subtitle: String? = null,
    val stickerBadge: Int = 0,
    val unreadBadge: Int = 0,
    val lastChatText: String? = null,
    val callState: CallState? = null,
    val callParty: String? = null,
    val transcriptLine: String? = null,
)

@Serializable
data class CompanionDevice(
    val id: String,
    val name: String,
    val address: String,
    val firmwareVersion: String = PotsyGatt.FIRMWARE_VERSION,
    val batteryPct: Int = 74,
    val bufferBytes: Int = 12 * 1024,
    val lastSeenAt: Long = 0,
    val buttonProfile: CompanionButtonProfile = CompanionButtonProfile.THREE_BUTTONS,
    val paired: Boolean = true,
    val rssi: Int = -54,
)

data class BleFrame(
    val characteristic: BleCharacteristic,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is BleFrame) return false
        return characteristic == other.characteristic && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * characteristic.hashCode() + payload.contentHashCode()
}

enum class BleCharacteristic(val uuid: String) {
    AUDIO_UPLINK(PotsyGatt.AUDIO_UPLINK_UUID),
    AUDIO_DOWNLINK(PotsyGatt.AUDIO_DOWNLINK_UUID),
    CTRL_EVENTS(PotsyGatt.CTRL_EVENTS_UUID),
    UI_STATE(PotsyGatt.UI_STATE_UUID),
    CHAT_STREAM(PotsyGatt.CHAT_STREAM_UUID),
    STICKER_ALERT(PotsyGatt.STICKER_ALERT_UUID),
    OTA_CTRL(PotsyGatt.OTA_CTRL_UUID),
}

sealed class BleEvent {
    data class Button(
        val button: CompanionButton,
        val gesture: CompanionGesture,
        val seq: Int,
    ) : BleEvent()

    data class CallAction(
        val action: com.potslab.potsy.core.model.CallAction,
    ) : BleEvent()

    data class StickerAction(val stickerId: String?, val action: String) : BleEvent()

    data class PttFrame(val state: PttState) : BleEvent()

    /** Текстовое сообщение с устройства (`CHAT_STREAM` `{"t":"user"}`). */
    data class ChatFromDevice(val text: String) : BleEvent()

    data class Paired(val deviceId: ByteArray, val code: String) : BleEvent() {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Paired) return false
            return deviceId.contentEquals(other.deviceId) && code == other.code
        }

        override fun hashCode(): Int = 31 * deviceId.contentHashCode() + code.hashCode()
    }

    data class Connected(val deviceId: String?) : BleEvent()

    data class Disconnected(val reason: String? = null) : BleEvent()

    data class OtaInfo(
        val firmwareVersion: String,
        val slot: String,
        val freeBytes: Int,
    ) : BleEvent()

    data class Error(val message: String) : BleEvent()
}
