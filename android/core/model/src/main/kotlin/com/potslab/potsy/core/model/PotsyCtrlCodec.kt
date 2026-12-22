package com.potslab.potsy.core.model

/**
 * CTRL-кодеки Potsy Link v1 (docs/08_ESP32_S3_BLE_SPEC.md §4.2).
 *
 * Payload'ы — args после опкода `CTRL_EVENTS`; полный кадр собирается
 * [BleFrameCodec.encodeCtrl] + [BleFrameCodec.encode]. Все числа little-endian.
 */
object PotsyWire {
    const val MAX_CALLER_BYTES = 120
    const val MAX_SUMMARY_BYTES = 240
    const val CALL_FLAG_SPEAKER = 0x01
    const val PAIR_DEVICE_ID_BYTES = 6
    const val PAIR_CODE_LENGTH = PotsyGatt.PAIRING_CODE_LENGTH
    const val MAX_U32 = 0xFFFF_FFFFL
    const val MAX_U16 = 0xFFFF

    fun stateToWire(state: CallState): Int =
        when (state) {
            CallState.IDLE -> PotsyGatt.CallStateWire.IDLE
            // DIALING (исходящий набор) на проводе — состояние «звонит» с dir=OUT.
            CallState.RINGING, CallState.DIALING -> PotsyGatt.CallStateWire.RINGING
            CallState.ACTIVE_AGENT -> PotsyGatt.CallStateWire.ACTIVE_AGENT
            CallState.ACTIVE_USER -> PotsyGatt.CallStateWire.ACTIVE_USER
            CallState.ENDED -> PotsyGatt.CallStateWire.ENDED
        }

    fun directionToWire(direction: CallDirection): Int =
        when (direction) {
            CallDirection.INCOMING -> 0
            CallDirection.OUTGOING -> 1
        }

    fun callActionToWire(action: CallAction): Int =
        when (action) {
            CallAction.ANSWER -> PotsyGatt.CallActionWire.ANSWER
            CallAction.DECLINE -> PotsyGatt.CallActionWire.DECLINE
            CallAction.END -> PotsyGatt.CallActionWire.END
            CallAction.INTERCEPT -> PotsyGatt.CallActionWire.INTERCEPT
            CallAction.SPEAKER -> PotsyGatt.CallActionWire.SPEAKER
            CallAction.CALLBACK -> PotsyGatt.CallActionWire.CALLBACK
        }

    fun callActionFromWire(value: Int): CallAction =
        when (value) {
            PotsyGatt.CallActionWire.ANSWER -> CallAction.ANSWER
            PotsyGatt.CallActionWire.DECLINE -> CallAction.DECLINE
            PotsyGatt.CallActionWire.END -> CallAction.END
            PotsyGatt.CallActionWire.INTERCEPT -> CallAction.INTERCEPT
            PotsyGatt.CallActionWire.SPEAKER -> CallAction.SPEAKER
            PotsyGatt.CallActionWire.CALLBACK -> CallAction.CALLBACK
            else -> throw IllegalArgumentException("CALL_ACTION.action вне диапазона 0..5: $value")
        }
}

/** Обрезает UTF-8 строку до [maxBytes], не разрывая многобайтовый кодпоинт. */
fun truncateUtf8(value: String, maxBytes: Int): String {
    require(maxBytes >= 0) { "maxBytes < 0" }
    val encoded = value.toByteArray(Charsets.UTF_8)
    if (encoded.size <= maxBytes) return value
    val out = StringBuilder()
    var used = 0
    var index = 0
    while (index < value.length) {
        val cp = value.codePointAt(index)
        val chars = Character.charCount(cp)
        val piece = value.substring(index, index + chars)
        val size = piece.toByteArray(Charsets.UTF_8).size
        if (used + size > maxBytes) break
        out.append(piece)
        used += size
        index += chars
    }
    return out.toString()
}

/**
 * `CALL_STATE (0x20)` args:
 * `[state:u8][dir:u8][flags:u8][callerLen:u16le][callerUtf8][summaryLen:u16le][summaryUtf8]`.
 */
data class CallStateMsg(
    val state: Int,
    val direction: Int,
    val flags: Int,
    val caller: String = "",
    val summary: String = "",
) {
    init {
        require(state in PotsyGatt.CallStateWire.IDLE..PotsyGatt.CallStateWire.ENDED) {
            "CALL_STATE.state вне диапазона 0..4: $state"
        }
        require(direction in 0..1) { "CALL_STATE.dir вне диапазона 0..1: $direction" }
        require(flags in 0..0xFF) { "CALL_STATE.flags вне u8: $flags" }
        require(caller.toByteArray(Charsets.UTF_8).size <= PotsyWire.MAX_CALLER_BYTES) {
            "CALL_STATE.caller длиннее ${PotsyWire.MAX_CALLER_BYTES} Б"
        }
        require(summary.toByteArray(Charsets.UTF_8).size <= PotsyWire.MAX_SUMMARY_BYTES) {
            "CALL_STATE.summary длиннее ${PotsyWire.MAX_SUMMARY_BYTES} Б"
        }
        val total = 1 + 3 + 2 + callerBytes().size + 2 + summaryBytes().size
        require(total <= PotsyGatt.CTRL_MAX_PAYLOAD) { "CALL_STATE (${total} Б) не помещается в CTRL ${PotsyGatt.CTRL_MAX_PAYLOAD}" }
    }

    val hasSpeakerFlag: Boolean
        get() = (flags and PotsyWire.CALL_FLAG_SPEAKER) != 0

    fun callerBytes(): ByteArray = caller.toByteArray(Charsets.UTF_8)

    fun summaryBytes(): ByteArray = summary.toByteArray(Charsets.UTF_8)

    /** Args без опкода (контракт `CTRL_EVENTS`). */
    fun encode(): ByteArray {
        val callerRaw = callerBytes()
        val summaryRaw = summaryBytes()
        val out = ByteArray(3 + 2 + callerRaw.size + 2 + summaryRaw.size)
        out[0] = state.toByte()
        out[1] = direction.toByte()
        out[2] = flags.toByte()
        writeU16le(out, 3, callerRaw.size)
        callerRaw.copyInto(out, destinationOffset = 5)
        val summaryLengthOffset = 5 + callerRaw.size
        writeU16le(out, summaryLengthOffset, summaryRaw.size)
        summaryRaw.copyInto(out, destinationOffset = summaryLengthOffset + 2)
        return out
    }

    companion object {
        const val MIN_ARGS = 3 + 2 + 2

        fun decode(args: ByteArray): CallStateMsg {
            require(args.size >= MIN_ARGS) { "CALL_STATE: короткий payload (${args.size} Б)" }
            val state = args[0].toInt() and 0xFF
            val direction = args[1].toInt() and 0xFF
            val flags = args[2].toInt() and 0xFF
            require(state <= PotsyGatt.CallStateWire.ENDED) { "CALL_STATE.state вне диапазона 0..4: $state" }
            require(direction <= 1) { "CALL_STATE.dir вне диапазона 0..1: $direction" }
            var offset = 3
            val callerLength = readU16le(args, offset)
            offset += 2
            require(callerLength <= PotsyWire.MAX_CALLER_BYTES) {
                "CALL_STATE.caller длиннее ${PotsyWire.MAX_CALLER_BYTES} Б: $callerLength"
            }
            require(offset + callerLength + 2 <= args.size) { "CALL_STATE: caller выходит за границу payload" }
            val caller = String(args, offset, callerLength, Charsets.UTF_8)
            offset += callerLength
            val summaryLength = readU16le(args, offset)
            offset += 2
            require(summaryLength <= PotsyWire.MAX_SUMMARY_BYTES) {
                "CALL_STATE.summary длиннее ${PotsyWire.MAX_SUMMARY_BYTES} Б: $summaryLength"
            }
            require(offset + summaryLength <= args.size) { "CALL_STATE: summary выходит за границу payload" }
            val summary = String(args, offset, summaryLength, Charsets.UTF_8)
            offset += summaryLength
            require(offset == args.size) { "CALL_STATE: лишние байты (${args.size - offset})" }
            return CallStateMsg(state = state, direction = direction, flags = flags, caller = caller, summary = summary)
        }

        /** Строит сообщение из модели звонка, безопасно обрезая строки до лимитов. */
        fun fromCall(call: CallSession): CallStateMsg {
            val caller = truncateUtf8(call.party.name.ifBlank { call.party.number.orEmpty() }, PotsyWire.MAX_CALLER_BYTES)
            val summarySource = call.goal?.takeIf { it.isNotBlank() } ?: call.summary
            val summary = truncateUtf8(summarySource, PotsyWire.MAX_SUMMARY_BYTES)
            val flags = if (call.handsfree || call.speakerOn) PotsyWire.CALL_FLAG_SPEAKER else 0
            return CallStateMsg(
                state = PotsyWire.stateToWire(call.state),
                direction = PotsyWire.directionToWire(call.direction),
                flags = flags,
                caller = caller,
                summary = summary,
            )
        }
    }
}

/** `CALL_ACTION (0x21)` args: `[action:u8]` 0..5 (docs/08 §4.2). */
object CallActionCodec {
    fun encode(action: CallAction): ByteArray =
        byteArrayOf(PotsyWire.callActionToWire(action).toByte())

    fun decode(args: ByteArray): CallAction {
        require(args.size == 1) { "CALL_ACTION: ожидается 1 байт, пришло ${args.size}" }
        val wire = args[0].toInt() and 0xFF
        require(wire <= PotsyGatt.CallActionWire.CALLBACK) { "CALL_ACTION.action вне диапазона 0..5: $wire" }
        return PotsyWire.callActionFromWire(wire)
    }
}

data class TimeSyncMsg(
    val epochSec: Long,
    val tzOffsetMin: Int,
)

data class PairHelloMsg(
    val deviceId: ByteArray,
    val code: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PairHelloMsg) return false
        return deviceId.contentEquals(other.deviceId) && code == other.code
    }

    override fun hashCode(): Int = 31 * deviceId.contentHashCode() + code.hashCode()
}

data class ButtonMsg(
    val button: CompanionButton,
    val gesture: CompanionGesture,
    val seq: Int,
)

/** Остальные CTRL-кодеки Potsy Link v1 (PING/PONG, TIME_SYNC, PAIR_*, BUTTON, PTT_STATE). */
object PotsyCtrlCodec {
    fun encodePing(): ByteArray = ByteArray(0)

    fun encodePong(seq: Long): ByteArray {
        require(seq in 0..PotsyWire.MAX_U32) { "PONG seq вне u32: $seq" }
        val out = ByteArray(4)
        writeU32le(out, 0, seq)
        return out
    }

    fun decodePong(args: ByteArray): Long {
        require(args.size == 4) { "PONG: ожидается 4 байта, пришло ${args.size}" }
        return readU32le(args, 0)
    }

    fun encodeTimeSync(epochSec: Long, tzOffsetMin: Int): ByteArray {
        require(epochSec in 0..PotsyWire.MAX_U32) { "TIME_SYNC epoch вне u32: $epochSec" }
        require(tzOffsetMin in Short.MIN_VALUE..Short.MAX_VALUE) { "TIME_SYNC tzOffsetMin вне i16: $tzOffsetMin" }
        val out = ByteArray(6)
        writeU32le(out, 0, epochSec)
        writeU16le(out, 4, tzOffsetMin and 0xFFFF)
        return out
    }

    fun decodeTimeSync(args: ByteArray): TimeSyncMsg {
        require(args.size == 6) { "TIME_SYNC: ожидается 6 байт, пришло ${args.size}" }
        val epoch = readU32le(args, 0)
        val tz = readU16le(args, 4).toShort().toInt()
        return TimeSyncMsg(epochSec = epoch, tzOffsetMin = tz)
    }

    fun encodePairHello(deviceId: ByteArray, code: String): ByteArray {
        require(deviceId.size == PotsyWire.PAIR_DEVICE_ID_BYTES) {
            "PAIR_HELLO deviceId должен быть ${PotsyWire.PAIR_DEVICE_ID_BYTES} Б, пришло ${deviceId.size}"
        }
        require(isSixDigits(code)) { "PAIR_HELLO code должен быть 6 цифр" }
        val out = ByteArray(12)
        deviceId.copyInto(out, 0)
        code.toByteArray(Charsets.US_ASCII).copyInto(out, 6)
        return out
    }

    fun decodePairHello(args: ByteArray): PairHelloMsg {
        require(args.size == 12) { "PAIR_HELLO: ожидается 12 байт, пришло ${args.size}" }
        val codeBytes = args.copyOfRange(6, 12)
        val code = String(codeBytes, Charsets.US_ASCII)
        require(isSixDigits(code)) { "PAIR_HELLO code должен быть 6 ASCII цифр" }
        return PairHelloMsg(deviceId = args.copyOfRange(0, 6), code = code)
    }

    fun encodePairAccept(deviceId: ByteArray): ByteArray {
        require(deviceId.size == PotsyWire.PAIR_DEVICE_ID_BYTES) {
            "PAIR_ACCEPT deviceId должен быть ${PotsyWire.PAIR_DEVICE_ID_BYTES} Б, пришло ${deviceId.size}"
        }
        return deviceId.copyOf()
    }

    fun decodePairAccept(args: ByteArray): ByteArray {
        require(args.size == PotsyWire.PAIR_DEVICE_ID_BYTES) {
            "PAIR_ACCEPT: ожидается ${PotsyWire.PAIR_DEVICE_ID_BYTES} Б, пришло ${args.size}"
        }
        return args.copyOf()
    }

    fun encodePairReject(): ByteArray = ByteArray(0)

    fun encodeButton(button: CompanionButton, gesture: CompanionGesture, seq: Int): ByteArray {
        require(seq in 0..PotsyWire.MAX_U16) { "BUTTON seq вне u16: $seq" }
        val out = ByteArray(4)
        out[0] = button.id.toByte()
        out[1] = gesture.id.toByte()
        writeU16le(out, 2, seq)
        return out
    }

    fun decodeButton(args: ByteArray): ButtonMsg {
        require(args.size == 4) { "BUTTON: ожидается 4 байта, пришло ${args.size}" }
        val buttonId = args[0].toInt() and 0xFF
        val gestureId = args[1].toInt() and 0xFF
        val seq = readU16le(args, 2)
        val button =
            CompanionButton.entries.firstOrNull { it.id == buttonId }
                ?: throw IllegalArgumentException("BUTTON.btn вне диапазона 0..2: $buttonId")
        val gesture =
            CompanionGesture.entries.firstOrNull { it.id == gestureId }
                ?: throw IllegalArgumentException("BUTTON.gesture вне диапазона 0..4: $gestureId")
        return ButtonMsg(button = button, gesture = gesture, seq = seq)
    }

    fun encodePttState(state: PttState): ByteArray = byteArrayOf(state.id.toByte())

    fun decodePttState(args: ByteArray): PttState {
        require(args.size == 1) { "PTT_STATE: ожидается 1 байт, пришло ${args.size}" }
        val id = args[0].toInt() and 0xFF
        return PttState.entries.firstOrNull { it.id == id }
            ?: throw IllegalArgumentException("PTT_STATE.state вне диапазона 0..2: $id")
    }

    fun encodeCallState(call: CallSession): ByteArray = CallStateMsg.fromCall(call).encode()

    fun decodeCallState(args: ByteArray): CallStateMsg = CallStateMsg.decode(args)

    fun encodeCallAction(action: CallAction): ByteArray = CallActionCodec.encode(action)

    fun decodeCallAction(args: ByteArray): CallAction = CallActionCodec.decode(args)

    /** Опкод для [BleFrameCodec.encodeCtrl]/[BleFrameCodec.decodeCtrl]. */
    fun opcodeOf(op: Int): Int = op

    fun isSixDigits(code: String): Boolean =
        code.length == PotsyWire.PAIR_CODE_LENGTH && code.all { it in '0'..'9' }
}

internal fun writeU16le(out: ByteArray, offset: Int, value: Int) {
    out[offset] = (value and 0xFF).toByte()
    out[offset + 1] = ((value shr 8) and 0xFF).toByte()
}

internal fun writeU32le(out: ByteArray, offset: Int, value: Long) {
    out[offset] = (value and 0xFF).toByte()
    out[offset + 1] = ((value shr 8) and 0xFF).toByte()
    out[offset + 2] = ((value shr 16) and 0xFF).toByte()
    out[offset + 3] = ((value shr 24) and 0xFF).toByte()
}

internal fun readU16le(input: ByteArray, offset: Int): Int {
    require(offset >= 0 && offset + 2 <= input.size) { "u16le за границей буфера (offset=$offset, size=${input.size})" }
    return (input[offset].toInt() and 0xFF) or ((input[offset + 1].toInt() and 0xFF) shl 8)
}

internal fun readU32le(input: ByteArray, offset: Int): Long {
    require(offset >= 0 && offset + 4 <= input.size) { "u32le за границей буфера (offset=$offset, size=${input.size})" }
    return (input[offset].toLong() and 0xFF) or
        ((input[offset + 1].toLong() and 0xFF) shl 8) or
        ((input[offset + 2].toLong() and 0xFF) shl 16) or
        ((input[offset + 3].toLong() and 0xFF) shl 24)
}
