package com.potslab.potsy.core.model

/**
 * Единый источник истины GATT-профиля Potsy Link (синхронно с docs/08_ESP32_S3_BLE_SPEC.md §4).
 * Телефон — GATT server (peripheral), ESP32-S3 — GATT client (central).
 */
object PotsyGatt {
    const val DEVICE_NAME = "Potsy"
    const val FIRMWARE_VERSION = "0.1.0"
    const val RECOMMENDED_MTU = 247
    const val PAIRING_CODE_LENGTH = 6
    const val PAIRING_WINDOW_SEC = 120

    const val SERVICE_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01"
    const val AUDIO_UPLINK_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e02"
    const val AUDIO_DOWNLINK_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e03"
    const val CTRL_EVENTS_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e04"
    const val UI_STATE_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e05"
    const val CHAT_STREAM_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e06"
    const val STICKER_ALERT_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e07"
    const val OTA_CTRL_UUID = "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e08"

    const val CTRL_MAX_PAYLOAD = 512
    const val JSON_MAX_PAYLOAD = 2048

    object Opcodes {
        const val PING = 0x01
        const val PONG = 0x02
        const val BUTTON = 0x10
        const val TIME_SYNC = 0x11
        const val CALL_STATE = 0x20
        const val CALL_ACTION = 0x21
        const val PAIR_HELLO = 0x30
        const val PAIR_ACCEPT = 0x31
        const val PAIR_REJECT = 0x32
        const val PTT_STATE = 0x40
        const val ACK = 0x7F
    }

    /** `CALL_STATE.state` (docs/08 §4.2). */
    object CallStateWire {
        const val IDLE = 0
        const val RINGING = 1
        const val ACTIVE_AGENT = 2
        const val ACTIVE_USER = 3
        const val ENDED = 4
    }

    /** `CALL_ACTION.action` (docs/08 §4.2). */
    object CallActionWire {
        const val ANSWER = 0
        const val DECLINE = 1
        const val END = 2
        const val INTERCEPT = 3
        const val SPEAKER = 4
        const val CALLBACK = 5
    }
}
