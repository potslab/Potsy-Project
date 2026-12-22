package com.potslab.potsy.prod.ble

import com.potslab.potsy.core.model.BleCharacteristic

/**
 * Транспорт BLE для Potsy Link v1: реальный Android `BluetoothGattServer` +
 * `BluetoothLeAdvertiser` ([AndroidPotsyBleTransport]) или фейк в JVM-тестах.
 * Колбэки приходят с binder-потоков; реализация не бросает исключений наружу.
 */
interface PotsyBleTransport {
    var listener: Listener?

    fun isSupported(): Boolean

    fun isEnabled(): Boolean

    /** Поднять GATT server и зарегистрировать сервис `…5e01` с 7 характеристиками. null — успех. */
    fun open(): String?

    /** Запустить рекламу сервиса Potsy. null — успех. */
    fun startAdvertising(): String?

    fun stopAdvertising()

    fun close()

    /** Отправить один notify-чанк характеристики. false — устройство/сервер недоступны. */
    fun notify(characteristic: BleCharacteristic, value: ByteArray): Boolean

    fun disconnect()

    fun addressOrNull(): String?

    interface Listener {
        fun onClientConnected(address: String, rssi: Int? = null)

        fun onClientDisconnected(reason: String? = null)

        fun onWrite(characteristic: BleCharacteristic, value: ByteArray)

        fun onDescriptorWrite(characteristic: BleCharacteristic, enabled: Boolean) {}

        fun onMtuChanged(mtu: Int) {}

        fun onNotificationSent(characteristic: BleCharacteristic, success: Boolean)

        fun onError(message: String) {}
    }
}

/** Транспорт-заглушка для JVM-тестов и окружений без Android BLE: явные ошибки, без крашей. */
class UnavailablePotsyBleTransport(
    private val reason: String = "BLE-транспорт недоступен на этом устройстве",
) : PotsyBleTransport {
    override var listener: PotsyBleTransport.Listener? = null

    override fun isSupported(): Boolean = false

    override fun isEnabled(): Boolean = false

    override fun open(): String = reason

    override fun startAdvertising(): String = reason

    override fun stopAdvertising() = Unit

    override fun close() = Unit

    override fun notify(characteristic: BleCharacteristic, value: ByteArray): Boolean = false

    override fun disconnect() = Unit

    override fun addressOrNull(): String? = null
}
