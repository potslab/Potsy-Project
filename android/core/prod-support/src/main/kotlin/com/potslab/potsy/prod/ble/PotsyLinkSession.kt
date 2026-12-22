package com.potslab.potsy.prod.ble

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.BadgeFrame
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.BleFrameCodec
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.ChatStreamFrame
import com.potslab.potsy.core.model.ClockFrame
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PotsyCtrlCodec
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerAlertFrame
import com.potslab.potsy.core.model.TimeSyncMsg
import com.potslab.potsy.core.model.UiStateFrame
import kotlinx.serialization.encodeToString

/**
 * Протокольный движок Potsy Link v1 (без Android API): разбор входящих write'ов
 * (`CTRL_EVENTS`, `CHAT_STREAM`, `STICKER_ALERT`, `OTA_CTRL`, `AUDIO_UPLINK`),
 * конечный автомат привязки, сборка исходящих сообщений (UI_STATE, CALL_STATE,
 * TIME_SYNC, PONG, PAIR_ACCEPT/REJECT, CHAT_STREAM, STICKER_ALERT, OTA_CTRL).
 */
class PotsyLinkSession(
    private val clock: ClockProvider,
    val pairing: PairingMachine = PairingMachine(clock),
) {
    var onOutgoing: ((OutgoingMessage) -> Unit)? = null
    var onEvent: ((BleEvent) -> Unit)? = null
    var onCallAction: ((CallAction) -> Unit)? = null
    var onAudioUplink: ((ByteArray) -> Unit)? = null
    var onTimeSync: ((TimeSyncMsg) -> Unit)? = null

    private val ctrlDecoder = BleFrameCodec.StreamDecoder(PotsyGatt.CTRL_MAX_PAYLOAD)
    private val uiDecoder = BleFrameCodec.StreamDecoder(PotsyGatt.JSON_MAX_PAYLOAD)
    private val chatDecoder = BleFrameCodec.StreamDecoder(PotsyGatt.JSON_MAX_PAYLOAD)
    private val stickerDecoder = BleFrameCodec.StreamDecoder(PotsyGatt.JSON_MAX_PAYLOAD)
    private val otaDecoder = BleFrameCodec.StreamDecoder(PotsyGatt.JSON_MAX_PAYLOAD)
    private var pongSeq = 0L

    var linked: Boolean = false
        private set
    var deviceIdHex: String? = null
        private set
    var firmwareVersion: String = PotsyGatt.FIRMWARE_VERSION
        private set
    var lastCall: CallSession? = null
        private set

    /** Код, подтверждённый в PAIR_HELLO (для события Paired). */
    private var acceptedCode: String? = null

    fun startPairingWindow(nowMs: Long = clock.nowMillis()) {
        pairing.start(nowMs)
    }

    fun stopPairingWindow() {
        pairing.stop()
    }

    fun expirePairingIfNeeded(nowMs: Long = clock.nowMillis()): Boolean = pairing.expireIfNeeded(nowMs)

    fun submitPairingCode(code: String, nowMs: Long = clock.nowMillis()): PairingCodeOutcome {
        val outcome = pairing.submitCode(code, nowMs)
        when (outcome) {
            is PairingCodeOutcome.Accepted -> completePairing(outcome.deviceId, pairing.expectedCode ?: code)
            is PairingCodeOutcome.Rejected -> {
                sendCtrl(PotsyGatt.Opcodes.PAIR_REJECT, PotsyCtrlCodec.encodePairReject())
                emitEvent(BleEvent.Error("Привязка отклонена: код не совпадает с экраном устройства"))
            }
            is PairingCodeOutcome.Error, PairingCodeOutcome.Armed -> Unit
        }
        return outcome
    }

    /** Входящий write в характеристику (может быть куском фрейма — сборка потоковая). */
    fun onWrite(characteristic: BleCharacteristic, value: ByteArray) {
        if (value.isEmpty()) return
        when (characteristic) {
            BleCharacteristic.AUDIO_UPLINK -> onAudioUplink?.invoke(value.copyOf())
            BleCharacteristic.CTRL_EVENTS -> ctrlDecoder.feed(value).forEach(::handleCtrlPayload)
            BleCharacteristic.UI_STATE -> uiDecoder.feed(value) // опциональный write от устройства — не обязателен
            BleCharacteristic.CHAT_STREAM -> chatDecoder.feed(value).forEach(::handleChatPayload)
            BleCharacteristic.STICKER_ALERT -> stickerDecoder.feed(value).forEach(::handleStickerPayload)
            BleCharacteristic.OTA_CTRL -> otaDecoder.feed(value).forEach(::handleOtaPayload)
            BleCharacteristic.AUDIO_DOWNLINK -> Unit // телефон → устройство
        }
    }

    /** Сброс потоковых декодеров при разрыве связи. */
    fun onLinkDown() {
        linked = false
        ctrlDecoder.reset()
        uiDecoder.reset()
        chatDecoder.reset()
        stickerDecoder.reset()
        otaDecoder.reset()
    }

    /** После разрыва ноги устройство могло перезапустить сессию — сбросить прикладное состояние. */
    fun resetAll() {
        onLinkDown()
        pairing.reset()
        acceptedCode = null
    }

    fun sendUiState(preview: CompanionScreenPreview): Boolean {
        val frame = UiStateFrame.fromPreview(preview).let { ui ->
            if (ui.clock.epoch > 0) ui else ui.copy(clock = ClockFrame(epoch = clock.epochSeconds(), tzMin = ui.clock.tzMin))
        }
        return emitJson(BleCharacteristic.UI_STATE, frame)
    }

    /**
     * `sendCallState` шлёт и `UI_STATE` (экран call), и CTRL `CALL_STATE (0x20)`:
     * caller/summary/state/dir/флаг bit0 = handsfree || speakerOn (docs/08 §4.2–4.3).
     */
    fun sendCallState(call: CallSession, preview: CompanionScreenPreview): Boolean {
        lastCall = call
        val avatar =
            when (call.state) {
                CallState.ACTIVE_AGENT, CallState.ACTIVE_USER -> AvatarState.CALL_ACTIVE
                else -> AvatarState.IDLE
            }
        val linkLabel =
            when (preview.link) {
                CompanionLinkState.LINKED -> "linked"
                CompanionLinkState.PAIRING, CompanionLinkState.SCANNING -> "pairing"
                else -> "offline"
            }
        val frame =
            UiStateFrame(
                screen = "call",
                avatar = avatar.name.lowercase(),
                link = linkLabel,
                battery = preview.batteryPct,
                fw = preview.firmwareVersion,
                clock = ClockFrame(epoch = clock.epochSeconds(), tzMin = preview.tzOffsetMin),
                title = call.party.name,
                subtitle = call.goal?.takeIf { it.isNotBlank() } ?: call.summary.takeIf { it.isNotBlank() },
                badge = BadgeFrame(preview.stickerBadge, preview.unreadBadge),
            )
        val uiOk = emitJson(BleCharacteristic.UI_STATE, frame)
        val ctrlOk = sendCtrl(PotsyGatt.Opcodes.CALL_STATE, PotsyCtrlCodec.encodeCallState(call))
        return uiOk && ctrlOk
    }

    fun sendChat(text: String, fromUser: Boolean): Boolean {
        val frame =
            ChatStreamFrame(
                type = if (fromUser) ChatStreamFrame.TYPE_USER else ChatStreamFrame.TYPE_DELTA,
                text = text,
            )
        return emitJson(BleCharacteristic.CHAT_STREAM, frame)
    }

    fun sendStickerAlert(sticker: Sticker): Boolean {
        val frame =
            StickerAlertFrame(
                id = sticker.id,
                type = sticker.type.name,
                title = sticker.title,
                subtitle = sticker.subtitle,
                confidence = sticker.confidence,
                actions = listOf("accept", "decline"),
            )
        return emitJson(BleCharacteristic.STICKER_ALERT, frame)
    }

    fun sendTimeSync(epochSec: Long = clock.epochSeconds(), tzOffsetMin: Int): Boolean =
        sendCtrl(PotsyGatt.Opcodes.TIME_SYNC, PotsyCtrlCodec.encodeTimeSync(epochSec, tzOffsetMin))

    fun requestOtaInfo(): Boolean = emitJson(BleCharacteristic.OTA_CTRL, OtaCtrlFrame(cmd = OtaCtrlFrame.CMD_INFO))

    fun rebootDevice(): Boolean = emitJson(BleCharacteristic.OTA_CTRL, OtaCtrlFrame(cmd = OtaCtrlFrame.CMD_REBOOT))

    fun sendPing(): Boolean = sendCtrl(PotsyGatt.Opcodes.PING, PotsyCtrlCodec.encodePing())

    fun sendPong(): Boolean {
        pongSeq = (pongSeq + 1) and PotsyWireMask.U32
        return sendCtrl(PotsyGatt.Opcodes.PONG, PotsyCtrlCodec.encodePong(pongSeq))
    }

    private fun completePairing(deviceId: ByteArray, code: String) {
        val alreadyLinked = linked && pairedAlready(deviceId)
        if (!alreadyLinked) {
            sendCtrl(PotsyGatt.Opcodes.PAIR_ACCEPT, PotsyCtrlCodec.encodePairAccept(deviceId))
            acceptedCode = code
            deviceIdHex = deviceId.joinToString("") { "%02X".format(it) }
            linked = true
            emitEvent(BleEvent.Paired(deviceId.copyOf(), code))
            emitEvent(BleEvent.Connected(deviceIdHex))
        }
    }

    private fun pairedAlready(deviceId: ByteArray): Boolean {
        val hex = deviceIdHex ?: return false
        return hex == deviceId.joinToString("") { "%02X".format(it) }
    }

    private fun handleCtrlPayload(payload: ByteArray) {
        if (payload.isEmpty()) return
        val opcode = payload[0].toInt() and 0xFF
        val args = payload.copyOfRange(1, payload.size)
        when (opcode) {
            PotsyGatt.Opcodes.PING -> {
                if (args.isNotEmpty()) return
                sendPong()
                // Bonded reconnect: устройство шлёт PING после шифрования сохранённым LTK.
                if (!linked && !pairing.isWindowOpen() && pairing.phase != PairingMachine.Phase.WAITING_CODE) {
                    linked = true
                    emitEvent(BleEvent.Connected(deviceIdHex))
                }
            }
            PotsyGatt.Opcodes.PAIR_HELLO -> {
                val hello =
                    try {
                        PotsyCtrlCodec.decodePairHello(args)
                    } catch (_: IllegalArgumentException) {
                        return
                    }
                when (val outcome = pairing.onHello(hello.deviceId, hello.code)) {
                    is PairHelloOutcome.Accept -> completePairing(outcome.deviceId, hello.code)
                    is PairHelloOutcome.Reject -> {
                        sendCtrl(PotsyGatt.Opcodes.PAIR_REJECT, PotsyCtrlCodec.encodePairReject())
                        emitEvent(BleEvent.Error("Привязка отклонена (${outcome.reason})"))
                    }
                    PairHelloOutcome.WaitForCode -> Unit
                }
            }
            PotsyGatt.Opcodes.BUTTON -> {
                val button = runCatching { PotsyCtrlCodec.decodeButton(args) }.getOrNull() ?: return
                emitEvent(BleEvent.Button(button.button, button.gesture, button.seq))
            }
            PotsyGatt.Opcodes.PTT_STATE -> {
                val state = runCatching { PotsyCtrlCodec.decodePttState(args) }.getOrNull() ?: return
                emitEvent(BleEvent.PttFrame(state))
            }
            PotsyGatt.Opcodes.CALL_ACTION -> {
                val action = runCatching { PotsyCtrlCodec.decodeCallAction(args) }.getOrNull() ?: return
                emitEvent(BleEvent.CallAction(action))
                onCallAction?.invoke(action)
            }
            PotsyGatt.Opcodes.TIME_SYNC -> {
                val sync = runCatching { PotsyCtrlCodec.decodeTimeSync(args) }.getOrNull() ?: return
                onTimeSync?.invoke(sync)
            }
            PotsyGatt.Opcodes.PONG,
            PotsyGatt.Opcodes.PAIR_ACCEPT,
            PotsyGatt.Opcodes.PAIR_REJECT,
            PotsyGatt.Opcodes.ACK,
            -> Unit
            else -> Unit
        }
    }

    private fun handleChatPayload(payload: ByteArray) {
        val frame =
            runCatching { BleFrameCodec.json.decodeFromString(ChatStreamFrame.serializer(), payload.toString(Charsets.UTF_8)) }
                .getOrNull() ?: return
        if (frame.type == ChatStreamFrame.TYPE_USER) {
            frame.text?.let { emitEvent(BleEvent.ChatFromDevice(it)) }
        }
    }

    private fun handleStickerPayload(payload: ByteArray) {
        val frame =
            runCatching { BleFrameCodec.json.decodeFromString(StickerAlertFrame.serializer(), payload.toString(Charsets.UTF_8)) }
                .getOrNull() ?: return
        val action = frame.action ?: return
        emitEvent(BleEvent.StickerAction(frame.id, action))
    }

    private fun handleOtaPayload(payload: ByteArray) {
        val frame =
            runCatching { BleFrameCodec.json.decodeFromString(OtaCtrlFrame.serializer(), payload.toString(Charsets.UTF_8)) }
                .getOrNull() ?: return
        when (frame.cmd) {
            OtaCtrlFrame.CMD_INFO_RESULT -> {
                frame.fw?.takeIf { it.isNotBlank() }?.let { firmwareVersion = it }
                emitEvent(
                    BleEvent.OtaInfo(
                        firmwareVersion = frame.fw.orEmpty(),
                        slot = frame.slot.orEmpty(),
                        freeBytes = frame.free ?: 0,
                    )
                )
            }
            OtaCtrlFrame.CMD_ERROR -> emitEvent(BleEvent.Error("OTA: ${frame.reason ?: "ошибка"}"))
            else -> Unit
        }
    }

    private fun sendCtrl(opcode: Int, args: ByteArray): Boolean {
        val payload = ByteArray(1 + args.size)
        payload[0] = opcode.toByte()
        args.copyInto(payload, 1)
        if (payload.size > PotsyGatt.CTRL_MAX_PAYLOAD) {
            emitEvent(BleEvent.Error("CTRL-кадр ${payload.size} Б превышает лимит ${PotsyGatt.CTRL_MAX_PAYLOAD} Б"))
            return false
        }
        onOutgoing?.invoke(OutgoingMessage(BleCharacteristic.CTRL_EVENTS, payload))
        return true
    }

    private inline fun <reified T> emitJson(characteristic: BleCharacteristic, value: T): Boolean {
        val payload =
            try {
                BleFrameCodec.json.encodeToString(value).toByteArray(Charsets.UTF_8)
            } catch (_: Exception) {
                return false
            }
        val limit = PotsyGattSpec.maxPayloadFor(characteristic)
        if (payload.isEmpty() || payload.size > limit) {
            emitEvent(BleEvent.Error("JSON-кадр ${characteristic.name} (${payload.size} Б) превышает лимит $limit Б"))
            return false
        }
        onOutgoing?.invoke(OutgoingMessage(characteristic, payload))
        return true
    }

    private fun emitEvent(event: BleEvent) {
        onEvent?.invoke(event)
    }

    private object PotsyWireMask {
        const val U32 = 0xFFFF_FFFFL
    }
}
