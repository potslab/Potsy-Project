package com.potslab.potsy.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Фрейминг Potsy Link: `[len:u16le][payload]`.
 * Лимиты сборки: CTRL 512 Б, JSON 2048 Б (docs/08 §4.1). Аудио не фреймируется.
 */
object BleFrameCodec {
    const val CTRL_MAX_PAYLOAD = PotsyGatt.CTRL_MAX_PAYLOAD
    const val JSON_MAX_PAYLOAD = PotsyGatt.JSON_MAX_PAYLOAD
    const val HEADER_BYTES = 2

    val json: Json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

    fun encode(payload: ByteArray, maxPayload: Int = JSON_MAX_PAYLOAD): ByteArray {
        require(payload.isNotEmpty()) { "Пустой payload не фреймируется" }
        require(payload.size <= maxPayload) {
            "Payload ${payload.size} Б превышает лимит $maxPayload Б"
        }
        require(payload.size <= 0xFFFF) { "Длина не помещается в u16" }
        val out = ByteArray(HEADER_BYTES + payload.size)
        out[0] = (payload.size and 0xFF).toByte()
        out[1] = ((payload.size shr 8) and 0xFF).toByte()
        payload.copyInto(out, destinationOffset = HEADER_BYTES)
        return out
    }

    /** Длина payload из заголовка (little-endian u16). */
    fun payloadLength(frame: ByteArray, offset: Int = 0): Int {
        require(frame.size >= offset + HEADER_BYTES) { "Заголовок кадра обрезан" }
        val lo = frame[offset].toInt() and 0xFF
        val hi = frame[offset + 1].toInt() and 0xFF
        return lo or (hi shl 8)
    }

    fun decode(frame: ByteArray, maxPayload: Int = JSON_MAX_PAYLOAD): ByteArray {
        val len = payloadLength(frame)
        require(len in 1..maxPayload) { "Длина payload $len вне лимита 1..$maxPayload" }
        require(frame.size >= HEADER_BYTES + len) {
            "Кадр обрезан: ожидалось ${HEADER_BYTES + len} Б, пришло ${frame.size} Б"
        }
        return frame.copyOfRange(HEADER_BYTES, HEADER_BYTES + len)
    }

    fun encodeCtrl(opcode: Int, args: ByteArray = ByteArray(0)): ByteArray {
        require(opcode in 0..0xFF) { "Опкод вне диапазона u8: $opcode" }
        val payload = ByteArray(1 + args.size)
        payload[0] = opcode.toByte()
        args.copyInto(payload, destinationOffset = 1)
        return encode(payload, CTRL_MAX_PAYLOAD)
    }

    fun decodeCtrl(frame: ByteArray): CtrlFrame {
        val payload = decode(frame, CTRL_MAX_PAYLOAD)
        return CtrlFrame(opcode = payload[0].toInt() and 0xFF, args = payload.copyOfRange(1, payload.size))
    }

    inline fun <reified T> encodeJsonFrame(value: T, maxPayload: Int = JSON_MAX_PAYLOAD): ByteArray =
        encode(json.encodeToString(value).toByteArray(Charsets.UTF_8), maxPayload)

    inline fun <reified T> decodeJsonFrame(frame: ByteArray): T =
        json.decodeFromString(decode(frame, JSON_MAX_PAYLOAD).toString(Charsets.UTF_8))

    /**
     * Потоковый сборщик кадров: принимает произвольные чанки BLE notify/write,
     * отдаёт целые payload'ы. Кадр с длиной больше лимита отбрасывается, сборщик
     * пересинхронизируется на следующем байте (resync, docs/08 §4.1).
     */
    class StreamDecoder(private val maxPayload: Int = JSON_MAX_PAYLOAD) {
        private val buffer = ArrayDeque<Byte>()

        fun feed(chunk: ByteArray): List<ByteArray> {
            chunk.forEach { buffer.addLast(it) }
            val out = mutableListOf<ByteArray>()
            while (true) {
                if (buffer.size < HEADER_BYTES) break
                val lo = buffer[0].toInt() and 0xFF
                val hi = buffer[1].toInt() and 0xFF
                val len = lo or (hi shl 8)
                if (len == 0 || len > maxPayload) {
                    // Некорректная длина — сдвигаемся на байт и ищем следующий заголовок.
                    buffer.removeFirst()
                    continue
                }
                if (buffer.size < HEADER_BYTES + len) break
                repeat(HEADER_BYTES) { buffer.removeFirst() }
                val payload = ByteArray(len) { buffer.removeFirst() }
                out += payload
            }
            return out
        }

        fun reset() = buffer.clear()

        val pendingBytes: Int
            get() = buffer.size
    }
}
