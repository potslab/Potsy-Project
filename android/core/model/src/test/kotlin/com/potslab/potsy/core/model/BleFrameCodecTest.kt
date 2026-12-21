package com.potslab.potsy.core.model

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertThrows
import org.junit.Test

class BleFrameCodecTest {

    private val json = BleFrameCodec.json

    @Test
    fun `gatt uuids and opcodes match docs 08`() {
        assertThat(PotsyGatt.SERVICE_UUID).isEqualTo("7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01")
        assertThat(BleCharacteristic.entries.map { it.uuid })
            .containsExactly(
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e02",
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e03",
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e04",
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e05",
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e06",
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e07",
                "7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e08",
            )
        assertThat(
                listOf(
                    PotsyGatt.Opcodes.PING,
                    PotsyGatt.Opcodes.PONG,
                    PotsyGatt.Opcodes.BUTTON,
                    PotsyGatt.Opcodes.TIME_SYNC,
                    PotsyGatt.Opcodes.CALL_STATE,
                    PotsyGatt.Opcodes.CALL_ACTION,
                    PotsyGatt.Opcodes.PAIR_HELLO,
                    PotsyGatt.Opcodes.PAIR_ACCEPT,
                    PotsyGatt.Opcodes.PAIR_REJECT,
                    PotsyGatt.Opcodes.PTT_STATE,
                    PotsyGatt.Opcodes.ACK,
                )
            )
            .containsExactly(0x01, 0x02, 0x10, 0x11, 0x20, 0x21, 0x30, 0x31, 0x32, 0x40, 0x7F)
            .inOrder()
        assertThat(BleFrameCodec.CTRL_MAX_PAYLOAD).isEqualTo(512)
        assertThat(BleFrameCodec.JSON_MAX_PAYLOAD).isEqualTo(2048)
        assertThat(PotsyGatt.DEVICE_NAME).isEqualTo("Potsy")
        assertThat(PotsyGatt.FIRMWARE_VERSION).isEqualTo("0.1.0")
    }

    @Test
    fun `encode prefixes payload with little endian u16 length`() {
        val frame = BleFrameCodec.encode(byteArrayOf(0x41, 0x42, 0x43))
        assertThat(frame.map { it.toInt() and 0xFF }).containsExactly(0x03, 0x00, 0x41, 0x42, 0x43).inOrder()

        val big = BleFrameCodec.encode(ByteArray(300) { 7 })
        assertThat(BleFrameCodec.payloadLength(big)).isEqualTo(300)
        assertThat(big[0].toInt() and 0xFF).isEqualTo(0x2C)
        assertThat(big[1].toInt() and 0xFF).isEqualTo(0x01)
    }

    @Test
    fun `decode returns payload of framed bytes`() {
        val payload = "привет".toByteArray(Charsets.UTF_8)
        val decoded = BleFrameCodec.decode(BleFrameCodec.encode(payload))
        assertThat(decoded).isEqualTo(payload)
    }

    @Test
    fun `encode rejects payload over limit`() {
        assertThrows(IllegalArgumentException::class.java) {
            BleFrameCodec.encode(ByteArray(513), BleFrameCodec.CTRL_MAX_PAYLOAD)
        }
        assertThrows(IllegalArgumentException::class.java) {
            BleFrameCodec.encode(ByteArray(2049), BleFrameCodec.JSON_MAX_PAYLOAD)
        }
        assertThat(BleFrameCodec.encode(ByteArray(512), BleFrameCodec.CTRL_MAX_PAYLOAD)).hasLength(514)
        assertThat(BleFrameCodec.encode(ByteArray(2048), BleFrameCodec.JSON_MAX_PAYLOAD)).hasLength(2050)
        assertThrows(IllegalArgumentException::class.java) { BleFrameCodec.encode(ByteArray(0)) }
    }

    @Test
    fun `decode rejects truncated frame`() {
        val frame = BleFrameCodec.encode("abcdef".toByteArray())
        assertThrows(IllegalArgumentException::class.java) {
            BleFrameCodec.decode(frame.copyOfRange(0, frame.size - 1))
        }
    }

    @Test
    fun `ctrl frame encodes opcode and args`() {
        val args = byteArrayOf(0x00, 0x00, 0x01, 0x00) // BUTTON: btn=TALK, gesture=CLICK, seq=1
        val frame = BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.BUTTON, args)
        assertThat(frame[0].toInt() and 0xFF).isEqualTo(5)
        assertThat(frame[2].toInt() and 0xFF).isEqualTo(0x10)
        val ctrl = BleFrameCodec.decodeCtrl(frame)
        assertThat(ctrl.opcode).isEqualTo(PotsyGatt.Opcodes.BUTTON)
        assertThat(ctrl.args).isEqualTo(args)
    }

    @Test
    fun `stream decoder reassembles frames split across chunks`() {
        val decoder = BleFrameCodec.StreamDecoder()
        val frame1 = BleFrameCodec.encode("первый".toByteArray(Charsets.UTF_8))
        val frame2 = BleFrameCodec.encode("второй".toByteArray(Charsets.UTF_8))
        val both = frame1 + frame2

        val firstChunk = decoder.feed(both.copyOfRange(0, 4))
        assertThat(firstChunk).isEmpty()
        val secondChunk = decoder.feed(both.copyOfRange(4, both.size))
        assertThat(secondChunk.map { it.toString(Charsets.UTF_8) }).containsExactly("первый", "второй").inOrder()
        assertThat(decoder.pendingBytes).isEqualTo(0)
    }

    @Test
    fun `stream decoder resyncs after oversized declared length`() {
        val decoder = BleFrameCodec.StreamDecoder(maxPayload = 8)
        // Заголовок с длиной 0xFF 0x7F (32767 > 8) — мусор, затем корректный кадр.
        val garbage = byteArrayOf(0xFF.toByte(), 0x7F, 0x01, 0x02)
        val good = BleFrameCodec.encode("ok".toByteArray(), maxPayload = 8)
        val payloads = decoder.feed(garbage + good)
        assertThat(payloads.map { it.toString(Charsets.UTF_8) }).containsExactly("ok")
    }

    @Test
    fun `ui state frame matches docs json schema`() {
        val spec =
            """{"screen":"idle","avatar":"idle","link":"linked","battery":74,"fw":"0.1.0",""" +
                """"clock":{"epoch":1766314800,"tzMin":180},"title":"Сегодня","subtitle":null,""" +
                """"badge":{"stickers":2,"unread":1}}"""
        val frame = json.decodeFromString(UiStateFrame.serializer(), spec)
        assertThat(frame.screen).isEqualTo("idle")
        assertThat(frame.battery).isEqualTo(74)
        assertThat(frame.clock.epoch).isEqualTo(1766314800L)
        assertThat(frame.clock.tzMin).isEqualTo(180)
        assertThat(frame.badge.stickers).isEqualTo(2)
        assertThat(frame.subtitle).isNull()

        val preview =
            CompanionScreenPreview(
                screen = "call",
                avatar = AvatarState.CALL_ACTIVE,
                link = CompanionLinkState.LINKED,
                batteryPct = 74,
                clockEpochSec = 1766314800,
                title = "Звонок",
                stickerBadge = 2,
                unreadBadge = 1,
            )
        val converted = UiStateFrame.fromPreview(preview)
        assertThat(converted.avatar).isEqualTo("call_active")
        assertThat(converted.link).isEqualTo("linked")
        val encoded = BleFrameCodec.encodeJsonFrame(frame)
        val decoded = BleFrameCodec.decodeJsonFrame<UiStateFrame>(encoded)
        assertThat(decoded).isEqualTo(frame)
    }

    @Test
    fun `chat stream frames follow t discriminator`() {
        val user = ChatStreamFrame(type = ChatStreamFrame.TYPE_USER, text = "Закажи столик на вечер")
        val encodedUser = json.encodeToString(user)
        assertThat(encodedUser).contains("\"t\":\"user\"")
        assertThat(encodedUser).contains("\"text\":\"Закажи столик на вечер\"")

        val toolSpec = """{"t":"tool","name":"phone_prepare_call","status":"done","ms":420}"""
        val tool = json.decodeFromString(ChatStreamFrame.serializer(), toolSpec)
        assertThat(tool.type).isEqualTo("tool")
        assertThat(tool.name).isEqualTo("phone_prepare_call")
        assertThat(tool.status).isEqualTo("done")
        assertThat(tool.ms).isEqualTo(420L)

        val doneSpec =
            """{"t":"done","text":"Столик на 20:00 в «Пряном» подтверждён.","source":"LOCAL"}"""
        val done = BleFrameCodec.decodeJsonFrame<ChatStreamFrame>(BleFrameCodec.encode(doneSpec.toByteArray()))
        assertThat(done.type).isEqualTo("done")
        assertThat(done.source).isEqualTo("LOCAL")
    }

    @Test
    fun `sticker alert frame round trips both directions`() {
        val alert =
            StickerAlertFrame(
                id = "stk_1042",
                type = "CALL_DRAFT",
                title = "Позвонить в «Пряный»",
                subtitle = "Подтвердить бронь на 20:00",
                confidence = 0.87f,
                actions = listOf("accept", "decline"),
            )
        val decoded = BleFrameCodec.decodeJsonFrame<StickerAlertFrame>(BleFrameCodec.encodeJsonFrame(alert))
        assertThat(decoded).isEqualTo(alert)

        val deviceReply = """{"id":"stk_1042","action":"accept"}"""
        val reply = BleFrameCodec.decodeJsonFrame<StickerAlertFrame>(BleFrameCodec.encode(deviceReply.toByteArray()))
        assertThat(reply.id).isEqualTo("stk_1042")
        assertThat(reply.action).isEqualTo("accept")
    }

    @Test
    fun `ota ctrl frame parses info result`() {
        val spec = """{"cmd":"info_result","fw":"0.1.0","slot":"ota_0","free":1340000}"""
        val frame = BleFrameCodec.decodeJsonFrame<OtaCtrlFrame>(BleFrameCodec.encode(spec.toByteArray()))
        assertThat(frame.cmd).isEqualTo(OtaCtrlFrame.CMD_INFO_RESULT)
        assertThat(frame.fw).isEqualTo("0.1.0")
        assertThat(frame.slot).isEqualTo("ota_0")
        assertThat(frame.free).isEqualTo(1340000)
    }
}
