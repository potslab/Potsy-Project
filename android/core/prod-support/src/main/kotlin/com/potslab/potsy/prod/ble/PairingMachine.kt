package com.potslab.potsy.prod.ble

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.PotsyWire
import com.potslab.potsy.core.model.PotsyCtrlCodec

sealed class PairHelloOutcome {
    data class Accept(val deviceId: ByteArray) : PairHelloOutcome()

    data class Reject(val reason: String) : PairHelloOutcome()

    /** Код с экрана ещё не введён на телефоне: HELLO ждёт вместе с окном привязки. */
    data object WaitForCode : PairHelloOutcome()
}

sealed class PairingCodeOutcome {
    /** Код принят локально, HELLO ещё не пришёл — ожидаем подключение устройства. */
    data object Armed : PairingCodeOutcome()

    data class Accepted(val deviceId: ByteArray) : PairingCodeOutcome()

    data class Rejected(val reason: String) : PairingCodeOutcome()

    data class Error(val message: String) : PairingCodeOutcome()
}

/**
 * Прикладная привязка Potsy Link v1 (docs/08 §4.4): окно 120 с, 6-значный код с экрана
 * устройства сверяется с `PAIR_HELLO [deviceId:6B][code:6 ASCII]`. Системный LE SC passkey
 * диалог Android идёт отдельно; здесь — прикладное подтверждение после шифрования.
 */
class PairingMachine(
    private val clock: ClockProvider,
    private val windowMs: Long = PotsyGatt.PAIRING_WINDOW_SEC * 1000L,
) {
    enum class Phase { CLOSED, OPEN, WAITING_CODE, ACCEPTED, REJECTED }

    var phase: Phase = Phase.CLOSED
        private set

    var windowOpenedAtMs: Long = 0
        private set

    var expectedCode: String? = null
        private set

    var pendingDeviceId: ByteArray? = null
        private set

    var pendingCode: String? = null
        private set

    var pairedDeviceId: ByteArray? = null
        private set

    var lastRejectReason: String? = null
        private set

    val isAccepted: Boolean
        get() = phase == Phase.ACCEPTED

    fun isWindowOpen(nowMs: Long = clock.nowMillis()): Boolean {
        if (phase != Phase.OPEN && phase != Phase.WAITING_CODE) return false
        val elapsed = nowMs - windowOpenedAtMs
        return elapsed in 0 until windowMs
    }

    /** Открыть окно привязки на 120 с (новый код/device id сбрасываются). */
    fun start(nowMs: Long = clock.nowMillis()) {
        phase = Phase.OPEN
        windowOpenedAtMs = nowMs
        expectedCode = null
        pendingDeviceId = null
        pendingCode = null
        pairedDeviceId = null
        lastRejectReason = null
    }

    fun stop() {
        if (phase == Phase.OPEN || phase == Phase.WAITING_CODE) phase = Phase.CLOSED
    }

    /** Закрывает окно по истечении срока; true — окно действительно истекло. */
    fun expireIfNeeded(nowMs: Long = clock.nowMillis()): Boolean {
        if (phase != Phase.OPEN && phase != Phase.WAITING_CODE) return false
        if (nowMs - windowOpenedAtMs < windowMs) return false
        phase = Phase.CLOSED
        lastRejectReason = REASON_EXPIRED
        return true
    }

    /** Пользователь ввёл 6 цифр с экрана устройства. */
    fun submitCode(code: String, nowMs: Long = clock.nowMillis()): PairingCodeOutcome {
        if (phase == Phase.ACCEPTED) return PairingCodeOutcome.Error("Привязка уже выполнена")
        if (phase != Phase.OPEN && phase != Phase.WAITING_CODE) {
            return PairingCodeOutcome.Error("Режим привязки не активен")
        }
        if (expireIfNeeded(nowMs)) return PairingCodeOutcome.Error("Окно привязки истекло")
        if (!PotsyCtrlCodec.isSixDigits(code)) {
            return PairingCodeOutcome.Error("Неверный код привязки: нужны 6 цифр")
        }
        expectedCode = code
        val pendingId = pendingDeviceId
        val pending = pendingCode
        if (pendingId != null && pending != null) {
            return evaluate(pendingId, pending, code)
        }
        phase = Phase.WAITING_CODE
        return PairingCodeOutcome.Armed
    }

    /** `PAIR_HELLO` от устройства после LE SC шифрования. */
    fun onHello(deviceId: ByteArray, code: String, nowMs: Long = clock.nowMillis()): PairHelloOutcome {
        if (phase == Phase.ACCEPTED && pairedDeviceId?.contentEquals(deviceId) == true) {
            return PairHelloOutcome.Accept(deviceId)
        }
        if (phase != Phase.OPEN && phase != Phase.WAITING_CODE) {
            return PairHelloOutcome.Reject(REASON_CLOSED)
        }
        if (expireIfNeeded(nowMs)) return PairHelloOutcome.Reject(REASON_EXPIRED)
        if (deviceId.size != PotsyWire.PAIR_DEVICE_ID_BYTES || !PotsyCtrlCodec.isSixDigits(code)) {
            phase = Phase.REJECTED
            lastRejectReason = REASON_INVALID_HELLO
            return PairHelloOutcome.Reject(REASON_INVALID_HELLO)
        }
        pendingDeviceId = deviceId.copyOf()
        pendingCode = code
        val expected = expectedCode ?: return PairHelloOutcome.WaitForCode
        return when (val outcome = evaluate(deviceId, code, expected)) {
            is PairingCodeOutcome.Accepted -> PairHelloOutcome.Accept(outcome.deviceId)
            is PairingCodeOutcome.Rejected -> PairHelloOutcome.Reject(outcome.reason)
            else -> PairHelloOutcome.WaitForCode
        }
    }

    fun reset() {
        phase = Phase.CLOSED
        expectedCode = null
        pendingDeviceId = null
        pendingCode = null
        pairedDeviceId = null
    }

    private fun evaluate(deviceId: ByteArray, helloCode: String, expected: String): PairingCodeOutcome =
        if (helloCode == expected) {
            phase = Phase.ACCEPTED
            pairedDeviceId = deviceId.copyOf()
            PairingCodeOutcome.Accepted(deviceId.copyOf())
        } else {
            phase = Phase.REJECTED
            lastRejectReason = REASON_CODE_MISMATCH
            PairingCodeOutcome.Rejected(REASON_CODE_MISMATCH)
        }

    companion object {
        const val REASON_CLOSED = "pairing_window_closed"
        const val REASON_EXPIRED = "pairing_window_expired"
        const val REASON_INVALID_HELLO = "invalid_pair_hello"
        const val REASON_CODE_MISMATCH = "pairing_code_mismatch"
    }
}
