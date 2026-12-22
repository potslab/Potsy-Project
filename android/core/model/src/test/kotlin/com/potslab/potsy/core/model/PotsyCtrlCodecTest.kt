package com.potslab.potsy.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test

class PotsyCtrlCodecTest {

    private val deviceId = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06)

    @Test
    fun `call state msg encodes exact wire layout`() {
        val msg = CallStateMsg(state = 1, direction = 0, flags = 1, caller = "Анна", summary = "Бронь")
        val callerBytes = "Анна".toByteArray(Charsets.UTF_8)
        val summaryBytes = "Бронь".toByteArray(Charsets.UTF_8)
        val encoded = msg.encode()

        assertThat(encoded).hasLength(3 + 2 + callerBytes.size + 2 + summaryBytes.size)
        assertThat(encoded[0].toInt() and 0xFF).isEqualTo(1)
        assertThat(encoded[1].toInt() and 0xFF).isEqualTo(0)
        assertThat(encoded[2].toInt() and 0xFF).isEqualTo(1)
        assertThat(encoded[3].toInt() and 0xFF).isEqualTo(callerBytes.size and 0xFF)
        assertThat(encoded[4].toInt() and 0xFF).isEqualTo((callerBytes.size shr 8) and 0xFF)
        assertThat(encoded.copyOfRange(5, 5 + callerBytes.size)).isEqualTo(callerBytes)
        val summaryLenOffset = 5 + callerBytes.size
        assertThat(encoded[summaryLenOffset].toInt() and 0xFF).isEqualTo(summaryBytes.size and 0xFF)
        assertThat(encoded[summaryLenOffset + 1].toInt() and 0xFF).isEqualTo((summaryBytes.size shr 8) and 0xFF)
        assertThat(encoded.copyOfRange(summaryLenOffset + 2, encoded.size)).isEqualTo(summaryBytes)
    }

    @Test
    fun `call state round trips through ctrl frame`() {
        val msg = CallStateMsg(state = 3, direction = 1, flags = 1, caller = "Мария, «Пряный»", summary = "Забронировать столик на 20:00")
        val frame = BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.CALL_STATE, msg.encode())
        val ctrl = BleFrameCodec.decodeCtrl(frame)
        assertThat(ctrl.opcode).isEqualTo(PotsyGatt.Opcodes.CALL_STATE)
        assertThat(CallStateMsg.decode(ctrl.args)).isEqualTo(msg)
    }

    @Test
    fun `call state rejects out of range fields and bad lengths`() {
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg(state = 5, direction = 0, flags = 0) }
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg(state = 0, direction = 2, flags = 0) }
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg(state = 0, direction = 0, flags = 256) }
        assertThrows(IllegalArgumentException::class.java) {
            CallStateMsg(state = 0, direction = 0, flags = 0, caller = "x".repeat(PotsyWire.MAX_CALLER_BYTES + 1))
        }
        assertThrows(IllegalArgumentException::class.java) {
            CallStateMsg(state = 0, direction = 0, flags = 0, summary = "x".repeat(PotsyWire.MAX_SUMMARY_BYTES + 1))
        }

        // Слишком короткий payload.
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg.decode(ByteArray(6)) }
        // state/dir вне диапазона на проводе.
        val valid = CallStateMsg(state = 0, direction = 0, flags = 0).encode()
        assertThrows(IllegalArgumentException::class.java) {
            CallStateMsg.decode(valid.copyOf().also { it[0] = 5 })
        }
        assertThrows(IllegalArgumentException::class.java) {
            CallStateMsg.decode(valid.copyOf().also { it[1] = 2 })
        }
        // callerLen выходит за границу.
        val overflowCaller = byteArrayOf(0, 0, 0, 50, 0, 1, 2)
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg.decode(overflowCaller) }
        // summaryLen выходит за границу.
        val overflowSummary = byteArrayOf(0, 0, 0, 1, 0, 65, 50, 0, 1)
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg.decode(overflowSummary) }
        // Лишний хвост.
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg.decode(valid + byteArrayOf(0)) }
        // Превышение лимита длины в заголовке.
        val hugeCaller = byteArrayOf(0, 0, 0, 121, 0) + ByteArray(121) + byteArrayOf(0, 0)
        assertThrows(IllegalArgumentException::class.java) { CallStateMsg.decode(hugeCaller) }
    }

    @Test
    fun `call state maps call session model to wire`() {
        val incoming =
            CallSession(
                id = "c1",
                party = CallParty(name = "Курьер", number = "+7 999 000-11-22"),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.RINGING,
                goal = "Уточнить доставку",
                summary = "summary",
            )
        val ringing = CallStateMsg.fromCall(incoming)
        assertThat(ringing.state).isEqualTo(PotsyGatt.CallStateWire.RINGING)
        assertThat(ringing.direction).isEqualTo(0)
        assertThat(ringing.flags).isEqualTo(0)
        assertThat(ringing.caller).isEqualTo("Курьер")
        assertThat(ringing.summary).isEqualTo("Уточнить доставку")
        assertThat(ringing.hasSpeakerFlag).isFalse()

        val active =
            incoming.copy(
                direction = CallDirection.OUTGOING,
                state = CallState.ACTIVE_AGENT,
                handsfree = true,
                goal = null,
                summary = "Агент ведёт звонок",
            )
        val talking = CallStateMsg.fromCall(active)
        assertThat(talking.state).isEqualTo(PotsyGatt.CallStateWire.ACTIVE_AGENT)
        assertThat(talking.direction).isEqualTo(1)
        assertThat(talking.flags).isEqualTo(PotsyWire.CALL_FLAG_SPEAKER)
        assertThat(talking.hasSpeakerFlag).isTrue()
        assertThat(talking.summary).isEqualTo("Агент ведёт звонок")

        val speaker = CallStateMsg.fromCall(active.copy(handsfree = false, speakerOn = true))
        assertThat(speaker.flags).isEqualTo(PotsyWire.CALL_FLAG_SPEAKER)

        val dialing = CallStateMsg.fromCall(incoming.copy(state = CallState.DIALING, direction = CallDirection.OUTGOING))
        assertThat(dialing.state).isEqualTo(PotsyGatt.CallStateWire.RINGING)
        assertThat(dialing.direction).isEqualTo(1)

        assertThat(CallStateMsg.fromCall(incoming.copy(state = CallState.ENDED)).state)
            .isEqualTo(PotsyGatt.CallStateWire.ENDED)
        assertThat(CallStateMsg.fromCall(incoming.copy(state = CallState.IDLE)).state)
            .isEqualTo(PotsyGatt.CallStateWire.IDLE)
        assertThat(CallStateMsg.fromCall(incoming.copy(state = CallState.ACTIVE_USER)).state)
            .isEqualTo(PotsyGatt.CallStateWire.ACTIVE_USER)
    }

    @Test
    fun `call state truncates long strings on utf8 boundary`() {
        val longCyrillic = "Ж".repeat(200) // 2 байта на символ
        val msg = CallStateMsg.fromCall(
            CallSession(
                id = "c2",
                party = CallParty(name = longCyrillic),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIP_VOIP,
                summary = longCyrillic,
            )
        )
        val callerBytes = msg.caller.toByteArray(Charsets.UTF_8)
        val summaryBytes = msg.summary.toByteArray(Charsets.UTF_8)
        assertThat(callerBytes.size).isAtMost(PotsyWire.MAX_CALLER_BYTES)
        assertThat(summaryBytes.size).isAtMost(PotsyWire.MAX_SUMMARY_BYTES)
        assertThat(callerBytes.size % 2).isEqualTo(0) // «Ж» занимает 2 байта — кодпоинт не разорван
        assertThat(summaryBytes.size % 2).isEqualTo(0)
        val decoded = CallStateMsg.decode(msg.encode())
        assertThat(decoded).isEqualTo(msg)
        assertThat(1 + msg.encode().size).isAtMost(PotsyGatt.CTRL_MAX_PAYLOAD)
    }

    @Test
    fun `call action codec round trips all six actions and rejects bad values`() {
        val actions = CallAction.entries
        assertThat(actions.map { PotsyWire.callActionToWire(it) })
            .containsExactly(0, 1, 2, 3, 4, 5).inOrder()
        actions.forEach { action ->
            val encoded = CallActionCodec.encode(action)
            assertThat(encoded).hasLength(1)
            assertThat(CallActionCodec.decode(encoded)).isEqualTo(action)
        }
        assertThat(CallActionCodec.decode(byteArrayOf(5))).isEqualTo(CallAction.CALLBACK)
        assertThrows(IllegalArgumentException::class.java) { CallActionCodec.decode(byteArrayOf(6)) }
        assertThrows(IllegalArgumentException::class.java) { CallActionCodec.decode(byteArrayOf(0xFF.toByte())) }
        assertThrows(IllegalArgumentException::class.java) { CallActionCodec.decode(ByteArray(0)) }
        assertThrows(IllegalArgumentException::class.java) { CallActionCodec.decode(byteArrayOf(0, 0)) }
        assertThrows(IllegalArgumentException::class.java) { PotsyWire.callActionFromWire(6) }
        assertThrows(IllegalArgumentException::class.java) { PotsyWire.callActionFromWire(-1) }
    }

    @Test
    fun `time sync and ping pong codecs match spec`() {
        val sync = PotsyCtrlCodec.encodeTimeSync(epochSec = 1_766_314_800L, tzOffsetMin = 180)
        assertThat(sync).hasLength(6)
        val decoded = PotsyCtrlCodec.decodeTimeSync(sync)
        assertThat(decoded.epochSec).isEqualTo(1_766_314_800L)
        assertThat(decoded.tzOffsetMin).isEqualTo(180)

        val negativeTz = PotsyCtrlCodec.decodeTimeSync(PotsyCtrlCodec.encodeTimeSync(1000, -300))
        assertThat(negativeTz.tzOffsetMin).isEqualTo(-300)
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodeTimeSync(ByteArray(5)) }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.encodeTimeSync(-1, 0) }

        assertThat(PotsyCtrlCodec.encodePing()).isEmpty()
        val pong = PotsyCtrlCodec.encodePong(0x01020304L)
        assertThat(pong.map { it.toInt() and 0xFF }).containsExactly(0x04, 0x03, 0x02, 0x01).inOrder()
        assertThat(PotsyCtrlCodec.decodePong(pong)).isEqualTo(0x01020304L)
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodePong(ByteArray(3)) }
    }

    @Test
    fun `pair hello accept and button ptt codecs validate ranges`() {
        val hello = PotsyCtrlCodec.encodePairHello(deviceId, "482913")
        assertThat(hello).hasLength(12)
        val decodedHello = PotsyCtrlCodec.decodePairHello(hello)
        assertThat(decodedHello.deviceId).isEqualTo(deviceId)
        assertThat(decodedHello.code).isEqualTo("482913")
        assertThat(PotsyCtrlCodec.encodePairAccept(deviceId)).isEqualTo(deviceId)
        assertThat(PotsyCtrlCodec.decodePairAccept(deviceId)).isEqualTo(deviceId)
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.encodePairHello(ByteArray(5), "123456") }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.encodePairHello(deviceId, "12ab56") }
        assertThrows(IllegalArgumentException::class.java) {
            PotsyCtrlCodec.decodePairHello(hello.copyOf().also { it[11] = 'x'.code.toByte() })
        }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodePairHello(ByteArray(11)) }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodePairAccept(ByteArray(5)) }

        val button = PotsyCtrlCodec.encodeButton(CompanionButton.DOWN, CompanionGesture.HOLD_RELEASE, 0x1234)
        assertThat(button.map { it.toInt() and 0xFF }).containsExactly(2, 4, 0x34, 0x12).inOrder()
        assertThat(PotsyCtrlCodec.decodeButton(button))
            .isEqualTo(ButtonMsg(CompanionButton.DOWN, CompanionGesture.HOLD_RELEASE, 0x1234))
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodeButton(byteArrayOf(3, 0, 0, 0)) }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodeButton(byteArrayOf(0, 5, 0, 0)) }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodeButton(ByteArray(3)) }

        PttState.entries.forEach { state ->
            assertThat(PotsyCtrlCodec.decodePttState(PotsyCtrlCodec.encodePttState(state))).isEqualTo(state)
        }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodePttState(byteArrayOf(3)) }
        assertThrows(IllegalArgumentException::class.java) { PotsyCtrlCodec.decodePttState(ByteArray(0)) }
    }
}
