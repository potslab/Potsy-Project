package com.potslab.potsy.prod.ble

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleFrameCodec
import com.potslab.potsy.core.model.PotsyGatt
import java.util.UUID

/** Описание одной характеристики Potsy Link для регистрации в GATT server (docs/08 §4.1). */
data class PotsyGattCharacteristicSpec(
    val characteristic: BleCharacteristic,
    val properties: Int,
    val permissions: Int,
    val hasCccd: Boolean,
    val framed: Boolean,
) {
    val uuid: UUID get() = UUID.fromString(characteristic.uuid)
}

/**
 * Единый источник истины Android-стороны GATT-профиля Potsy Link: UUID сервиса,
 * 7 характеристик `…5e02..5e08`, CCCD и правила чанкования notify по MTU (docs/08 §4.1).
 */
object PotsyGattSpec {
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"
    const val ADVERTISE_NAME = PotsyGatt.DEVICE_NAME
    const val DEFAULT_MTU = 23
    const val MAX_CHUNK_AT_PREFERRED_MTU = 244 // 247 - 3

    val serviceUuid: UUID = UUID.fromString(PotsyGatt.SERVICE_UUID)
    val cccdUuid: UUID = UUID.fromString(CCCD_UUID)

    val characteristics: List<PotsyGattCharacteristicSpec> =
        listOf(
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.AUDIO_UPLINK,
                properties = BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_WRITE,
                permissions = BluetoothGattCharacteristic.PERMISSION_WRITE,
                hasCccd = false,
                framed = false,
            ),
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.AUDIO_DOWNLINK,
                properties = BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                permissions = BluetoothGattCharacteristic.PERMISSION_READ,
                hasCccd = true,
                framed = false,
            ),
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.CTRL_EVENTS,
                properties = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                permissions = BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ,
                hasCccd = true,
                framed = true,
            ),
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.UI_STATE,
                properties = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_WRITE,
                permissions = BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE,
                hasCccd = true,
                framed = true,
            ),
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.CHAT_STREAM,
                properties = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                permissions = BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ,
                hasCccd = true,
                framed = true,
            ),
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.STICKER_ALERT,
                properties = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                permissions = BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ,
                hasCccd = true,
                framed = true,
            ),
            PotsyGattCharacteristicSpec(
                characteristic = BleCharacteristic.OTA_CTRL,
                properties = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                permissions = BluetoothGattCharacteristic.PERMISSION_WRITE or BluetoothGattCharacteristic.PERMISSION_READ,
                hasCccd = true,
                framed = true,
            ),
        )

    /** Характеристики, на которые подписывается устройство (6 CCCD; AUDIO_UPLINK не подписывается). */
    val notifyCharacteristics: List<BleCharacteristic> =
        characteristics.filter { it.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0 }.map { it.characteristic }

    val cccdCharacteristics: Set<BleCharacteristic> =
        characteristics.filter { it.hasCccd }.map { it.characteristic }.toSet()

    fun specOf(characteristic: BleCharacteristic): PotsyGattCharacteristicSpec =
        characteristics.first { it.characteristic == characteristic }

    fun isFramed(characteristic: BleCharacteristic): Boolean = specOf(characteristic).framed

    /** Лимит payload до внешнего фрейма `[len:u16le]`: CTRL 512 (с опкодом), JSON 2048. */
    fun maxPayloadFor(characteristic: BleCharacteristic): Int =
        when (characteristic) {
            BleCharacteristic.CTRL_EVENTS -> BleFrameCodec.CTRL_MAX_PAYLOAD
            BleCharacteristic.AUDIO_UPLINK, BleCharacteristic.AUDIO_DOWNLINK -> Int.MAX_VALUE
            else -> BleFrameCodec.JSON_MAX_PAYLOAD
        }

    /**
     * Максимальный размер notify-чанка: `min(MTU, 247) - 3` (docs/08 §4).
     * При MTU ниже 23 (невозможно по ATT) — безопасный минимум 20 байт.
     */
    fun maxChunk(mtu: Int): Int {
        val effective = if (mtu <= 3) DEFAULT_MTU else minOf(mtu, PotsyGatt.RECOMMENDED_MTU)
        return effective - 3
    }
}
