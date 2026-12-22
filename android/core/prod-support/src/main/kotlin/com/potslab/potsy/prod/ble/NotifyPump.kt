package com.potslab.potsy.prod.ble

import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleFrameCodec

/** Сообщение к отправке через notify (payload прикладного уровня, ещё без внешнего фрейма). */
data class OutgoingMessage(
    val characteristic: BleCharacteristic,
    val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OutgoingMessage) return false
        return characteristic == other.characteristic && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int = 31 * characteristic.hashCode() + payload.contentHashCode()
}

/** Один notify-чанк, готовый к отправке в GATT (≤ `min(MTU, 247) - 3`). */
data class OutgoingChunk(
    val characteristic: BleCharacteristic,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is OutgoingChunk) return false
        return characteristic == other.characteristic && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int = 31 * characteristic.hashCode() + bytes.contentHashCode()
}

/**
 * Очередь исходящих notify Potsy Link: фрейминг `[len:u16le][payload]` для CTRL/JSON,
 * сырые Opus-пакеты для AUDIO_DOWNLINK, нарезка по MTU-3 и лимит очереди 32 сообщения
 * (docs/08 §4.1). Потокобезопасен: метод вызывается из binder- и app-потоков.
 */
class NotifyPump(
    private val maxQueuedMessages: Int = MAX_QUEUED_MESSAGES,
) {
    private class Entry(
        val characteristic: BleCharacteristic,
        val bytes: ByteArray,
    ) {
        var offset: Int = 0
    }

    private val lock = Any()
    private val queue = ArrayDeque<Entry>()
    private var mtu: Int = PotsyGattSpec.DEFAULT_MTU

    var droppedMessages: Int = 0
        private set

    val queuedMessages: Int
        get() = synchronized(lock) { queue.size }

    val hasPending: Boolean
        get() = synchronized(lock) { queue.isNotEmpty() }

    val currentMtu: Int
        get() = synchronized(lock) { mtu }

    fun setMtu(newMtu: Int) {
        synchronized(lock) { mtu = newMtu.coerceAtLeast(PotsyGattSpec.DEFAULT_MTU) }
    }

    /**
     * Кладёт сообщение в очередь. Возвращает false, если payload не проходит лимит
     * framing'а (CTRL 512 / JSON 2048) — без исключения наружу.
     */
    fun enqueue(characteristic: BleCharacteristic, payload: ByteArray): Boolean {
        val framedBytes =
            try {
                if (PotsyGattSpec.isFramed(characteristic)) {
                    BleFrameCodec.encode(payload, PotsyGattSpec.maxPayloadFor(characteristic))
                } else {
                    require(payload.isNotEmpty()) { "Пустой аудио-пакет не отправляется" }
                    payload.copyOf()
                }
            } catch (_: IllegalArgumentException) {
                return false
            }
        synchronized(lock) {
            if (queue.size >= maxQueuedMessages) {
                queue.removeFirst()
                droppedMessages += 1
            }
            queue.addLast(Entry(characteristic, framedBytes))
        }
        return true
    }

    /** Текущий чанк головного сообщения; null — очередь пуста. */
    fun poll(): OutgoingChunk? {
        synchronized(lock) {
            val head = queue.firstOrNull() ?: return null
            if (head.offset >= head.bytes.size) {
                queue.removeFirst()
                return poll()
            }
            val chunkSize = PotsyGattSpec.maxChunk(mtu)
            val end = minOf(head.offset + chunkSize, head.bytes.size)
            val chunk = head.bytes.copyOfRange(head.offset, end)
            return OutgoingChunk(head.characteristic, chunk)
        }
    }

    /** Подтверждение отправки текущего чанка: true — двигаемся дальше, false — сообщение теряется. */
    fun onChunkSent(success: Boolean) {
        synchronized(lock) {
            val head = queue.firstOrNull() ?: return
            if (!success) {
                queue.removeFirst()
                return
            }
            val chunkSize = PotsyGattSpec.maxChunk(mtu)
            head.offset += chunkSize
            if (head.offset >= head.bytes.size) queue.removeFirst()
        }
    }

    fun clear() {
        synchronized(lock) { queue.clear() }
    }

    companion object {
        const val MAX_QUEUED_MESSAGES = 32
    }
}
