package com.potslab.potsy.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ClockFrame(
    val epoch: Long = 0,
    val tzMin: Int = 180,
)

@Serializable
data class BadgeFrame(
    val stickers: Int = 0,
    val unread: Int = 0,
)

/** `UI_STATE` (телефон → устройство). */
@Serializable
data class UiStateFrame(
    val screen: String = "idle",
    val avatar: String = "idle",
    val link: String = "linked",
    val battery: Int = 100,
    val fw: String = PotsyGatt.FIRMWARE_VERSION,
    val clock: ClockFrame = ClockFrame(),
    val title: String = "Сегодня",
    val subtitle: String? = null,
    val badge: BadgeFrame = BadgeFrame(),
) {
    companion object {
        fun fromPreview(preview: CompanionScreenPreview): UiStateFrame =
            UiStateFrame(
                screen = preview.screen,
                avatar = preview.avatar.name.lowercase(),
                link =
                    when (preview.link) {
                        CompanionLinkState.LINKED -> "linked"
                        CompanionLinkState.PAIRING, CompanionLinkState.SCANNING -> "pairing"
                        else -> "offline"
                    },
                battery = preview.batteryPct,
                fw = preview.firmwareVersion,
                clock = ClockFrame(preview.clockEpochSec, preview.tzOffsetMin),
                title = preview.title,
                subtitle = preview.subtitle,
                badge = BadgeFrame(preview.stickerBadge, preview.unreadBadge),
            )
    }
}

/** `CHAT_STREAM` (оба направления): поля зависят от `t` (user|delta|done|tool|error). */
@Serializable
data class ChatStreamFrame(
    @SerialName("t") val type: String,
    val text: String? = null,
    val source: String? = null,
    val name: String? = null,
    val status: String? = null,
    val ms: Long? = null,
    val message: String? = null,
) {
    companion object {
        const val TYPE_USER = "user"
        const val TYPE_DELTA = "delta"
        const val TYPE_DONE = "done"
        const val TYPE_TOOL = "tool"
        const val TYPE_ERROR = "error"
    }
}

/** `STICKER_ALERT` (телефон → устройство и ответ устройства → телефон). */
@Serializable
data class StickerAlertFrame(
    val id: String? = null,
    val type: String? = null,
    val title: String? = null,
    val subtitle: String? = null,
    val confidence: Float? = null,
    val actions: List<String> = emptyList(),
    val action: String? = null,
)

/** `OTA_CTRL` (оба направления). */
@Serializable
data class OtaCtrlFrame(
    val cmd: String,
    val fw: String? = null,
    val slot: String? = null,
    val free: Int? = null,
    val reason: String? = null,
) {
    companion object {
        const val CMD_INFO = "info"
        const val CMD_INFO_RESULT = "info_result"
        const val CMD_REBOOT = "reboot"
        const val CMD_BEGIN = "begin"
        const val CMD_CHUNK = "chunk"
        const val CMD_END = "end"
        const val CMD_ERROR = "error"
        const val REASON_OTA_NOT_SUPPORTED = "ota_not_supported"
    }
}

/** Разобранный кадр CTRL_EVENTS: `[opcode:u8][args]`. */
data class CtrlFrame(
    val opcode: Int,
    val args: ByteArray = ByteArray(0),
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CtrlFrame) return false
        return opcode == other.opcode && args.contentEquals(other.args)
    }

    override fun hashCode(): Int = 31 * opcode + args.contentHashCode()
}
