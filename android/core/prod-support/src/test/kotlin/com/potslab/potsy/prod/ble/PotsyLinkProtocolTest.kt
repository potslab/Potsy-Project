package com.potslab.potsy.prod.ble

import android.bluetooth.BluetoothGattCharacteristic
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.BleFrameCodec
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallStateMsg
import com.potslab.potsy.core.model.ChatStreamFrame
import com.potslab.potsy.core.model.CompanionButton
import com.potslab.potsy.core.model.CompanionGesture
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PotsyCtrlCodec
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.PotsyWire
import com.potslab.potsy.core.model.PttState
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerAlertFrame
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.UiStateFrame
import org.junit.Test

class PotsyGattSpecTest {
    @Test
    fun `service exposes seven characteristics with cccd on six notify chars`() {
        assertThat(PotsyGattSpec.serviceUuid.toString()).isEqualTo(PotsyGatt.SERVICE_UUID)
        assertThat(PotsyGattSpec.characteristics).hasSize(7)
        assertThat(PotsyGattSpec.characteristics.map { it.characteristic }).containsExactly(
            BleCharacteristic.AUDIO_UPLINK,
            BleCharacteristic.AUDIO_DOWNLINK,
            BleCharacteristic.CTRL_EVENTS,
            BleCharacteristic.UI_STATE,
            BleCharacteristic.CHAT_STREAM,
            BleCharacteristic.STICKER_ALERT,
            BleCharacteristic.OTA_CTRL,
        )
        assertThat(PotsyGattSpec.characteristics.map { it.uuid.toString() }).containsExactly(
            PotsyGatt.AUDIO_UPLINK_UUID,
            PotsyGatt.AUDIO_DOWNLINK_UUID,
            PotsyGatt.CTRL_EVENTS_UUID,
            PotsyGatt.UI_STATE_UUID,
            PotsyGatt.CHAT_STREAM_UUID,
            PotsyGatt.STICKER_ALERT_UUID,
            PotsyGatt.OTA_CTRL_UUID,
        )

        val uplink = PotsyGattSpec.specOf(BleCharacteristic.AUDIO_UPLINK)
        assertThat(uplink.properties and BluetoothGattCharacteristic.PROPERTY_WRITE).isNotEqualTo(0)
        assertThat(uplink.hasCccd).isFalse()
        assertThat(uplink.framed).isFalse()

        val downlink = PotsyGattSpec.specOf(BleCharacteristic.AUDIO_DOWNLINK)
        assertThat(downlink.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY).isNotEqualTo(0)
        assertThat(downlink.hasCccd).isTrue()
        assertThat(downlink.framed).isFalse()

        BleCharacteristic.entries.filter { it != BleCharacteristic.AUDIO_UPLINK && it != BleCharacteristic.AUDIO_DOWNLINK }.forEach { ch ->
            val spec = PotsyGattSpec.specOf(ch)
            assertThat(spec.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY).isNotEqualTo(0)
            assertThat(spec.hasCccd).isTrue()
            assertThat(spec.framed).isTrue()
        }
        assertThat(PotsyGattSpec.notifyCharacteristics).containsExactly(
            BleCharacteristic.AUDIO_DOWNLINK,
            BleCharacteristic.CTRL_EVENTS,
            BleCharacteristic.UI_STATE,
            BleCharacteristic.CHAT_STREAM,
            BleCharacteristic.STICKER_ALERT,
            BleCharacteristic.OTA_CTRL,
        )
        assertThat(PotsyGattSpec.cccdCharacteristics).hasSize(6)
        assertThat(PotsyGattSpec.cccdCharacteristics).doesNotContain(BleCharacteristic.AUDIO_UPLINK)
    }

    @Test
    fun `mtu chunking never exceeds mtu minus three and caps at preferred mtu`() {
        assertThat(PotsyGattSpec.DEFAULT_MTU).isEqualTo(23)
        assertThat(PotsyGattSpec.maxChunk(23)).isEqualTo(20)
        assertThat(PotsyGattSpec.maxChunk(100)).isEqualTo(97)
        assertThat(PotsyGattSpec.maxChunk(247)).isEqualTo(244)
        assertThat(PotsyGattSpec.maxChunk(517)).isEqualTo(PotsyGattSpec.MAX_CHUNK_AT_PREFERRED_MTU)
        assertThat(PotsyGattSpec.maxChunk(1)).isEqualTo(20)
        assertThat(PotsyGattSpec.maxPayloadFor(BleCharacteristic.CTRL_EVENTS)).isEqualTo(512)
        assertThat(PotsyGattSpec.maxPayloadFor(BleCharacteristic.UI_STATE)).isEqualTo(2048)
    }
}

class NotifyPumpTest {
    @Test
    fun `framed json is chunked to mtu minus three and reassembles byte exact`() {
        val pump = NotifyPump()
        pump.setMtu(23)
        val json = ByteArray(60) { (it + 1).toByte() }
        assertThat(pump.enqueue(BleCharacteristic.UI_STATE, json)).isTrue()

        val chunks = mutableListOf<ByteArray>()
        while (true) {
            val chunk = pump.poll() ?: break
            assertThat(chunk.characteristic).isEqualTo(BleCharacteristic.UI_STATE)
            assertThat(chunk.bytes.size).isAtMost(20)
            chunks += chunk.bytes
            pump.onChunkSent(true)
        }
        // 2 байта заголовка + 60 байт payload = 62 → 20+20+20+2.
        assertThat(chunks.map { it.size }).containsExactly(20, 20, 20, 2).inOrder()
        val reassembled = chunks.fold(ByteArray(0)) { acc, b -> acc + b }
        assertThat(BleFrameCodec.payloadLength(reassembled)).isEqualTo(60)
        assertThat(BleFrameCodec.decode(reassembled)).isEqualTo(json)

        pump.setMtu(247)
        assertThat(pump.enqueue(BleCharacteristic.CTRL_EVENTS, ByteArray(300) { 7 })).isTrue()
        val big = pump.poll()!!
        assertThat(big.bytes.size).isEqualTo(244)
        pump.onChunkSent(true)
        val rest = pump.poll()!!
        assertThat(rest.bytes.size).isEqualTo(58) // 302 - 244
        pump.onChunkSent(true)
        assertThat(pump.poll()).isNull()
    }

    @Test
    fun `raw audio packets are not framed and queue is capped at 32 messages`() {
        val pump = NotifyPump()
        val audio = byteArrayOf(1, 2, 3, 4, 5)
        assertThat(pump.enqueue(BleCharacteristic.AUDIO_DOWNLINK, audio)).isTrue()
        assertThat(pump.poll()?.bytes).isEqualTo(audio)
        pump.onChunkSent(true)
        assertThat(pump.enqueue(BleCharacteristic.AUDIO_DOWNLINK, ByteArray(0))).isFalse()

        for (i in 0 until 40) {
            assertThat(pump.enqueue(BleCharacteristic.CHAT_STREAM, "m$i".toByteArray())).isTrue()
        }
        assertThat(pump.queuedMessages).isEqualTo(NotifyPump.MAX_QUEUED_MESSAGES)
        assertThat(pump.droppedMessages).isEqualTo(8)
        val firstRemaining = BleFrameCodec.decode(pump.poll()!!.bytes)
        assertThat(firstRemaining.toString(Charsets.UTF_8)).isEqualTo("m8")
    }

    @Test
    fun `payload over protocol limit is rejected without throwing`() {
        val pump = NotifyPump()
        assertThat(pump.enqueue(BleCharacteristic.UI_STATE, ByteArray(2048) { 0x61 })).isTrue()
        assertThat(pump.enqueue(BleCharacteristic.UI_STATE, ByteArray(2049) { 0x61 })).isFalse()
        assertThat(pump.enqueue(BleCharacteristic.CTRL_EVENTS, ByteArray(512) { 1 })).isTrue()
        assertThat(pump.enqueue(BleCharacteristic.CTRL_EVENTS, ByteArray(513) { 1 })).isFalse()
        assertThat(pump.queuedMessages).isEqualTo(2)
    }

    @Test
    fun `failed notification drops only the current message`() {
        val pump = NotifyPump()
        assertThat(pump.enqueue(BleCharacteristic.UI_STATE, "first".toByteArray())).isTrue()
        assertThat(pump.enqueue(BleCharacteristic.UI_STATE, "second".toByteArray())).isTrue()
        assertThat(pump.poll()).isNotNull()
        pump.onChunkSent(false)
        assertThat(pump.poll()!!.bytes.let { BleFrameCodec.decode(it).toString(Charsets.UTF_8) }).isEqualTo("second")
    }
}

class PairingMachineTest {
    private val code = "482913"
    private val deviceId = byteArrayOf(0x0A, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F)

    @Test
    fun `code entered before hello accepts matching pair`() {
        val clock = FixedClockProvider(1_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        assertThat(machine.isWindowOpen()).isTrue()
        assertThat(machine.submitCode(code)).isEqualTo(PairingCodeOutcome.Armed)
        val outcome = machine.onHello(deviceId, code)
        assertThat(outcome).isInstanceOf(PairHelloOutcome.Accept::class.java)
        assertThat((outcome as PairHelloOutcome.Accept).deviceId).isEqualTo(deviceId)
        assertThat(machine.phase).isEqualTo(PairingMachine.Phase.ACCEPTED)
        assertThat(machine.isWindowOpen()).isFalse()
        // Повторный HELLO от того же устройства идемпотентен.
        assertThat(machine.onHello(deviceId, code)).isInstanceOf(PairHelloOutcome.Accept::class.java)
    }

    @Test
    fun `mismatching code rejects pairing`() {
        val clock = FixedClockProvider(1_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        machine.submitCode(code)
        val outcome = machine.onHello(deviceId, "000000")
        assertThat(outcome).isEqualTo(PairHelloOutcome.Reject(PairingMachine.REASON_CODE_MISMATCH))
        assertThat(machine.phase).isEqualTo(PairingMachine.Phase.REJECTED)
        assertThat(machine.lastRejectReason).isEqualTo(PairingMachine.REASON_CODE_MISMATCH)
        assertThat(machine.submitCode(code)).isInstanceOf(PairingCodeOutcome.Error::class.java)
    }

    @Test
    fun `hello before code waits and accepts when code arrives`() {
        val clock = FixedClockProvider(1_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        assertThat(machine.onHello(deviceId, code)).isEqualTo(PairHelloOutcome.WaitForCode)
        assertThat(machine.phase).isEqualTo(PairingMachine.Phase.OPEN)
        val submitted = machine.submitCode(code)
        assertThat(submitted).isInstanceOf(PairingCodeOutcome.Accepted::class.java)
        assertThat((submitted as PairingCodeOutcome.Accepted).deviceId).isEqualTo(deviceId)
        assertThat(machine.isAccepted).isTrue()
    }

    @Test
    fun `hello before code with mismatching code rejects on submit`() {
        val clock = FixedClockProvider(1_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        assertThat(machine.onHello(deviceId, code)).isEqualTo(PairHelloOutcome.WaitForCode)
        assertThat(machine.submitCode("111111")).isEqualTo(PairingCodeOutcome.Rejected(PairingMachine.REASON_CODE_MISMATCH))
    }

    @Test
    fun `window expires after 120 seconds and rejects hello`() {
        val clock = FixedClockProvider(2_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        clock.advance(PotsyGatt.PAIRING_WINDOW_SEC * 1000L - 1)
        assertThat(machine.isWindowOpen()).isTrue()
        assertThat(machine.onHello(deviceId, code)).isEqualTo(PairHelloOutcome.WaitForCode)
        clock.advance(2)
        assertThat(machine.isWindowOpen()).isFalse()
        assertThat(machine.onHello(deviceId, code)).isEqualTo(PairHelloOutcome.Reject(PairingMachine.REASON_EXPIRED))
        assertThat(machine.phase).isEqualTo(PairingMachine.Phase.CLOSED)
    }

    @Test
    fun `submit code after expiry reports error and closed window rejects hello`() {
        val clock = FixedClockProvider(2_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        clock.advance(PotsyGatt.PAIRING_WINDOW_SEC * 1000L + 5)
        assertThat(machine.submitCode(code)).isInstanceOf(PairingCodeOutcome.Error::class.java)
        assertThat(machine.onHello(deviceId, code)).isEqualTo(PairHelloOutcome.Reject(PairingMachine.REASON_CLOSED))

        machine.start()
        machine.stop()
        assertThat(machine.onHello(deviceId, code)).isEqualTo(PairHelloOutcome.Reject(PairingMachine.REASON_CLOSED))
    }

    @Test
    fun `invalid hello and non digit codes are rejected`() {
        val clock = FixedClockProvider(1_000_000L)
        val machine = PairingMachine(clock)
        machine.start()
        assertThat(machine.submitCode("12ab56")).isInstanceOf(PairingCodeOutcome.Error::class.java)
        assertThat(machine.onHello(ByteArray(5), code)).isEqualTo(PairHelloOutcome.Reject(PairingMachine.REASON_INVALID_HELLO))
        machine.start()
        assertThat(machine.onHello(deviceId, "12345")).isEqualTo(PairHelloOutcome.Reject(PairingMachine.REASON_INVALID_HELLO))
    }
}

class PotsyLinkSessionTest {
    private val clock = FixedClockProvider(1_700_000_000_000L)
    private val deviceId = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
    private val code = "482913"

    private class Harness(clock: FixedClockProvider) {
        val session = PotsyLinkSession(clock)
        val outgoing = mutableListOf<OutgoingMessage>()
        val events = mutableListOf<BleEvent>()
        val callActions = mutableListOf<CallAction>()
        val audio = mutableListOf<ByteArray>()

        init {
            session.onOutgoing = { outgoing += it }
            session.onEvent = { events += it }
            session.onCallAction = { callActions += it }
            session.onAudioUplink = { audio += it }
        }

        fun ctrlPayloads(): List<CtrlPayload> =
            outgoing.filter { it.characteristic == BleCharacteristic.CTRL_EVENTS }.map {
                CtrlPayload(it.payload[0].toInt() and 0xFF, it.payload.copyOfRange(1, it.payload.size))
            }

        fun jsonOutgoing() = outgoing.filter { it.characteristic != BleCharacteristic.CTRL_EVENTS }
    }

    private data class CtrlPayload(val opcode: Int, val args: ByteArray) {
        override fun equals(other: Any?): Boolean =
            other is CtrlPayload && opcode == other.opcode && args.contentEquals(other.args)

        override fun hashCode(): Int = 31 * opcode + args.contentHashCode()
    }

    private fun harness() = Harness(clock)

    private fun pair(session: PotsyLinkSession) {
        session.startPairingWindow()
        session.submitPairingCode(code)
        session.onWrite(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, code)))
    }

    @Test
    fun `pair hello with matching code sends pair accept and emits paired plus connected`() {
        val h = harness()
        h.session.startPairingWindow()
        assertThat(h.session.submitPairingCode(code)).isEqualTo(PairingCodeOutcome.Armed)
        h.session.onWrite(
            BleCharacteristic.CTRL_EVENTS,
            BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, code)),
        )
        assertThat(h.session.linked).isTrue()
        assertThat(h.session.deviceIdHex).isEqualTo("112233445566")
        val accept = h.outgoing.single()
        assertThat(accept.characteristic).isEqualTo(BleCharacteristic.CTRL_EVENTS)
        val frame = BleFrameCodec.decodeCtrl(BleFrameCodec.encode(accept.payload, PotsyGatt.CTRL_MAX_PAYLOAD))
        assertThat(frame.opcode).isEqualTo(PotsyGatt.Opcodes.PAIR_ACCEPT)
        assertThat(frame.args).isEqualTo(deviceId)
        assertThat(h.events.filterIsInstance<BleEvent.Paired>().single().code).isEqualTo(code)
        assertThat(h.events.filterIsInstance<BleEvent.Connected>()).hasSize(1)
    }

    @Test
    fun `pair hello with wrong code sends pair reject and error event`() {
        val h = harness()
        h.session.startPairingWindow()
        h.session.submitPairingCode(code)
        h.session.onWrite(
            BleCharacteristic.CTRL_EVENTS,
            BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, "000000")),
        )
        assertThat(h.session.linked).isFalse()
        val ctrl = h.ctrlPayloads().single()
        assertThat(ctrl.opcode).isEqualTo(PotsyGatt.Opcodes.PAIR_REJECT)
        assertThat(ctrl.args).isEmpty()
        assertThat(h.events.filterIsInstance<BleEvent.Error>()).hasSize(1)
    }

    @Test
    fun `pair hello before code is held until code submitted`() {
        val h = harness()
        h.session.startPairingWindow()
        h.session.onWrite(
            BleCharacteristic.CTRL_EVENTS,
            BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, code)),
        )
        assertThat(h.outgoing).isEmpty()
        assertThat(h.session.linked).isFalse()
        assertThat(h.session.submitPairingCode(code)).isInstanceOf(PairingCodeOutcome.Accepted::class.java)
        assertThat(h.session.linked).isTrue()
        assertThat(h.ctrlPayloads().single().opcode).isEqualTo(PotsyGatt.Opcodes.PAIR_ACCEPT)
    }

    @Test
    fun `ping gets pong with four byte sequence and bonded reconnect links session`() {
        val h = harness()
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PING))
        val pong = h.ctrlPayloads().single()
        assertThat(pong.opcode).isEqualTo(PotsyGatt.Opcodes.PONG)
        assertThat(pong.args).hasLength(4)
        assertThat(PotsyCtrlCodec.decodePong(pong.args)).isGreaterThan(0L)
        assertThat(h.session.linked).isTrue()
        assertThat(h.events.filterIsInstance<BleEvent.Connected>()).hasSize(1)

        // Повторный PING уже в LINKED — без дубля Connected.
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PING))
        assertThat(h.events.filterIsInstance<BleEvent.Connected>()).hasSize(1)
        assertThat(h.ctrlPayloads()).hasSize(2)

        // PING с аргументами отвергается (docs/08 §4.2).
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PING, byteArrayOf(1, 2, 3, 4)))
        assertThat(h.ctrlPayloads()).hasSize(2)
    }

    @Test
    fun `time sync and pong outbound payloads match spec`() {
        val h = harness()
        assertThat(h.session.sendTimeSync(epochSec = 1_766_314_800L, tzOffsetMin = 180)).isTrue()
        val sync = h.ctrlPayloads().single()
        assertThat(sync.opcode).isEqualTo(PotsyGatt.Opcodes.TIME_SYNC)
        val decoded = PotsyCtrlCodec.decodeTimeSync(sync.args)
        assertThat(decoded.epochSec).isEqualTo(1_766_314_800L)
        assertThat(decoded.tzOffsetMin).isEqualTo(180)

        assertThat(h.session.sendPing()).isTrue()
        val ping = h.ctrlPayloads().last()
        assertThat(ping.opcode).isEqualTo(PotsyGatt.Opcodes.PING)
        assertThat(ping.args).isEmpty()
    }

    @Test
    fun `button ptt and call action writes emit events and are reassembled across chunks`() {
        val h = harness()
        val buttonFrame =
            BleFrameCodec.encodeCtrl(
                PotsyGatt.Opcodes.BUTTON,
                PotsyCtrlCodec.encodeButton(CompanionButton.TALK, CompanionGesture.HOLD_RELEASE, 513),
            )
        // Подаём по одному байту — потоковый сборщик должен собрать кадр.
        buttonFrame.forEach { b -> h.session.onWrite(BleCharacteristic.CTRL_EVENTS, byteArrayOf(b)) }
        val button = h.events.filterIsInstance<BleEvent.Button>().single()
        assertThat(button.button).isEqualTo(CompanionButton.TALK)
        assertThat(button.gesture).isEqualTo(CompanionGesture.HOLD_RELEASE)
        assertThat(button.seq).isEqualTo(513)

        h.session.onWrite(
            BleCharacteristic.CTRL_EVENTS,
            BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PTT_STATE, PotsyCtrlCodec.encodePttState(PttState.CANCEL)),
        )
        assertThat(h.events.filterIsInstance<BleEvent.PttFrame>().single().state).isEqualTo(PttState.CANCEL)

        CallAction.entries.forEach { action ->
            h.session.onWrite(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.CALL_ACTION, PotsyCtrlCodec.encodeCallAction(action)),
            )
        }
        assertThat(h.events.filterIsInstance<BleEvent.CallAction>().map { it.action }).isEqualTo(CallAction.entries)
        assertThat(h.callActions).isEqualTo(CallAction.entries)

        // Некорректные значения игнорируются без падений.
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.CALL_ACTION, byteArrayOf(9)))
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PTT_STATE, byteArrayOf(7)))
        assertThat(h.events.filterIsInstance<BleEvent.CallAction>()).hasSize(6)
        assertThat(h.events.filterIsInstance<BleEvent.PttFrame>()).hasSize(1)
    }

    @Test
    fun `send call state emits ui state json and ctrl call state with handsfree flag`() {
        val h = harness()
        val call =
            CallSession(
                id = "call_1",
                party = CallParty(name = "Мария, «Пряный»", number = "+7 495 120-20-20"),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.ACTIVE_AGENT,
                goal = "Забронировать столик на 20:00",
                handsfree = true,
            )
        val preview =
            CompanionScreenPreview(
                link = CompanionLinkState.LINKED,
                batteryPct = 74,
                clockEpochSec = 1_766_314_800L,
                stickerBadge = 2,
                unreadBadge = 1,
            )
        assertThat(h.session.sendCallState(call, preview)).isTrue()

        val ui = h.outgoing.single { it.characteristic == BleCharacteristic.UI_STATE }
        assertThat(ui.payload.size).isAtMost(PotsyGatt.JSON_MAX_PAYLOAD)
        val frame = BleFrameCodec.json.decodeFromString(UiStateFrame.serializer(), ui.payload.toString(Charsets.UTF_8))
        assertThat(frame.screen).isEqualTo("call")
        assertThat(frame.avatar).isEqualTo("call_active")
        assertThat(frame.title).isEqualTo("Мария, «Пряный»")
        assertThat(frame.subtitle).isEqualTo("Забронировать столик на 20:00")
        assertThat(frame.battery).isEqualTo(74)
        assertThat(frame.badge.stickers).isEqualTo(2)

        val ctrl = h.ctrlPayloads().single()
        assertThat(ctrl.opcode).isEqualTo(PotsyGatt.Opcodes.CALL_STATE)
        val msg = CallStateMsg.decode(ctrl.args)
        assertThat(msg.state).isEqualTo(PotsyGatt.CallStateWire.ACTIVE_AGENT)
        assertThat(msg.direction).isEqualTo(0)
        assertThat(msg.flags and PotsyWire.CALL_FLAG_SPEAKER).isNotEqualTo(0)
        assertThat(msg.caller).isEqualTo("Мария, «Пряный»")
        assertThat(msg.summary).isEqualTo("Забронировать столик на 20:00")
        assertThat(h.session.lastCall).isEqualTo(call)

        // Завершённый звонок: state=ENDED, flags без спикера.
        val ended =
            call.copy(
                state = CallState.ENDED,
                handsfree = false,
                speakerOn = false,
                goal = null,
                summary = "Итог: столик подтверждён",
            )
        h.outgoing.clear()
        assertThat(h.session.sendCallState(ended, preview.copy(link = CompanionLinkState.LINKED))).isTrue()
        val endedMsg = CallStateMsg.decode(h.ctrlPayloads().single().args)
        assertThat(endedMsg.state).isEqualTo(PotsyGatt.CallStateWire.ENDED)
        assertThat(endedMsg.flags).isEqualTo(0)
        assertThat(endedMsg.summary).isEqualTo("Итог: столик подтверждён")
        val endedUi = BleFrameCodec.json.decodeFromString(UiStateFrame.serializer(), h.outgoing.single { it.characteristic == BleCharacteristic.UI_STATE }.payload.toString(Charsets.UTF_8))
        assertThat(endedUi.screen).isEqualTo("call")
        assertThat(endedUi.subtitle).isEqualTo("Итог: столик подтверждён")
    }

    @Test
    fun `ui state over 2048 bytes is rejected with error event`() {
        val h = harness()
        val huge = CompanionScreenPreview(title = "Ж".repeat(1100), subtitle = "x".repeat(500))
        assertThat(h.session.sendUiState(huge)).isFalse()
        assertThat(h.outgoing).isEmpty()
        assertThat(h.events.filterIsInstance<BleEvent.Error>()).hasSize(1)
        // На границе лимита JSON всё ещё проходит.
        val ok = CompanionScreenPreview(title = "A".repeat(1500))
        assertThat(h.session.sendUiState(ok)).isTrue()
        val payload = h.outgoing.single().payload
        assertThat(payload.size).isAtMost(PotsyGatt.JSON_MAX_PAYLOAD)
        val decoded = BleFrameCodec.json.decodeFromString(UiStateFrame.serializer(), payload.toString(Charsets.UTF_8))
        assertThat(decoded.title).hasLength(1500)
    }

    @Test
    fun `chat sticker ota and audio uplink writes are decoded`() {
        val h = harness()
        h.session.onWrite(
            BleCharacteristic.CHAT_STREAM,
            BleFrameCodec.encodeJsonFrame(ChatStreamFrame(type = ChatStreamFrame.TYPE_USER, text = "Закажи столик")),
        )
        assertThat(h.events.filterIsInstance<BleEvent.ChatFromDevice>().single().text).isEqualTo("Закажи столик")

        h.session.onWrite(
            BleCharacteristic.STICKER_ALERT,
            BleFrameCodec.encodeJsonFrame(StickerAlertFrame(id = "stk_1042", action = "accept")),
        )
        val stickerAction = h.events.filterIsInstance<BleEvent.StickerAction>().single()
        assertThat(stickerAction.stickerId).isEqualTo("stk_1042")
        assertThat(stickerAction.action).isEqualTo("accept")

        h.session.onWrite(
            BleCharacteristic.OTA_CTRL,
            BleFrameCodec.encodeJsonFrame(
                OtaCtrlFrame(cmd = OtaCtrlFrame.CMD_INFO_RESULT, fw = "0.1.0", slot = "ota_0", free = 1_340_000)
            ),
        )
        val ota = h.events.filterIsInstance<BleEvent.OtaInfo>().single()
        assertThat(ota.firmwareVersion).isEqualTo("0.1.0")
        assertThat(ota.slot).isEqualTo("ota_0")
        assertThat(ota.freeBytes).isEqualTo(1_340_000)
        assertThat(h.session.firmwareVersion).isEqualTo("0.1.0")

        h.session.onWrite(
            BleCharacteristic.OTA_CTRL,
            BleFrameCodec.encodeJsonFrame(OtaCtrlFrame(cmd = OtaCtrlFrame.CMD_ERROR, reason = "ota_not_supported")),
        )
        assertThat(h.events.filterIsInstance<BleEvent.Error>().single().message).contains("ota_not_supported")

        val packet = byteArrayOf(0xF8.toByte(), 0x01, 0x02)
        h.session.onWrite(BleCharacteristic.AUDIO_UPLINK, packet)
        assertThat(h.audio.single()).isEqualTo(packet)
    }

    @Test
    fun `outbound sticker chat ota frames match json schemas`() {
        val h = harness()
        val sticker =
            Sticker(
                id = "stk_1042",
                type = StickerType.CALL_DRAFT,
                title = "Позвонить в «Пряный»",
                subtitle = "Подтвердить бронь на 20:00",
                confidence = 0.87f,
            )
        assertThat(h.session.sendStickerAlert(sticker)).isTrue()
        val alert = BleFrameCodec.json.decodeFromString(
            StickerAlertFrame.serializer(),
            h.outgoing.single { it.characteristic == BleCharacteristic.STICKER_ALERT }.payload.toString(Charsets.UTF_8),
        )
        assertThat(alert.id).isEqualTo("stk_1042")
        assertThat(alert.type).isEqualTo("CALL_DRAFT")
        assertThat(alert.actions).containsExactly("accept", "decline")

        assertThat(h.session.sendChat("Привет", fromUser = true)).isTrue()
        val chat = BleFrameCodec.json.decodeFromString(
            ChatStreamFrame.serializer(),
            h.outgoing.single { it.characteristic == BleCharacteristic.CHAT_STREAM }.payload.toString(Charsets.UTF_8),
        )
        assertThat(chat.type).isEqualTo("user")
        assertThat(chat.text).isEqualTo("Привет")

        assertThat(h.session.requestOtaInfo()).isTrue()
        assertThat(h.session.rebootDevice()).isTrue()
        val otaFrames =
            h.outgoing.filter { it.characteristic == BleCharacteristic.OTA_CTRL }.map {
                BleFrameCodec.json.decodeFromString(OtaCtrlFrame.serializer(), it.payload.toString(Charsets.UTF_8))
            }
        assertThat(otaFrames.map { it.cmd }).containsExactly("info", "reboot").inOrder()
    }

    @Test
    fun `link down resets stream decoders and linked flag`() {
        val h = harness()
        pair(h.session)
        assertThat(h.session.linked).isTrue()
        val frame = BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.BUTTON, PotsyCtrlCodec.encodeButton(CompanionButton.UP, CompanionGesture.CLICK, 7))
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, frame.copyOfRange(0, 2))
        h.session.onLinkDown()
        assertThat(h.session.linked).isFalse()
        h.session.onWrite(BleCharacteristic.CTRL_EVENTS, frame.copyOfRange(2, frame.size))
        assertThat(h.events.filterIsInstance<BleEvent.Button>()).isEmpty()
    }
}
