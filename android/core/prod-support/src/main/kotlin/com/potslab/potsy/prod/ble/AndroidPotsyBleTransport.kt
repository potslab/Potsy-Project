package com.potslab.potsy.prod.ble

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import com.potslab.potsy.core.model.BleCharacteristic
import java.util.UUID

/**
 * Реальный BLE-транспорт Potsy Link v1: телефон — GATT server (peripheral) с сервисом
 * `7f3a1c20-…-5e01`, 7 характеристиками и CCCD, плюс `BluetoothLeAdvertiser` с именем
 * сервиса в рекламе (docs/08 §4.1, §4.4).
 *
 * Все системные вызовы обёрнуты в `runCatching`: без runtime-разрешений и при выключенном
 * Bluetooth транспорт возвращает понятную ошибку, а не падает.
 */
class AndroidPotsyBleTransport(
    context: Context,
) : PotsyBleTransport {
    private val appContext = context.applicationContext
    private val manager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
    private val adapter get() = manager?.adapter

    private var gattServer: android.bluetooth.BluetoothGattServer? = null
    private var device: android.bluetooth.BluetoothDevice? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var pendingNotifyCharacteristic: BleCharacteristic? = null
    private var pendingError: String? = null
    private val characteristicByUuid = mutableMapOf<UUID, BleCharacteristic>()
    private val characteristicByObject = mutableMapOf<android.bluetooth.BluetoothGattCharacteristic, BleCharacteristic>()
    private val descriptorsByCharacteristic = mutableMapOf<android.bluetooth.BluetoothGattDescriptor, BleCharacteristic>()

    override var listener: PotsyBleTransport.Listener? = null

    override fun isSupported(): Boolean = runCatching { adapter != null }.getOrDefault(false)

    override fun isEnabled(): Boolean =
        runCatching {
            val a = adapter ?: return false
            a.isEnabled
        }.getOrDefault(false)

    override fun open(): String? {
        if (!isSupported()) return "Устройство не поддерживает Bluetooth LE"
        if (gattServer != null) return null
        val a = adapter ?: return "Bluetooth недоступен на устройстве"
        if (runCatching { !a.isEnabled }.getOrDefault(true)) return "Bluetooth выключен — включите его и повторите"
        val m = manager ?: return "Bluetooth-менеджер недоступен"

        val server =
            runCatching { m.openGattServer(appContext, gattCallback) }
                .getOrElse { throwable -> return permissionMessage(throwable) ?: "Не удалось открыть GATT server: ${throwable.message}" }
                ?: return "Не удалось открыть GATT server"

        val service =
            android.bluetooth.BluetoothGattService(
                PotsyGattSpec.serviceUuid,
                android.bluetooth.BluetoothGattService.SERVICE_TYPE_PRIMARY,
            )
        characteristicByUuid.clear()
        characteristicByObject.clear()
        descriptorsByCharacteristic.clear()
        PotsyGattSpec.characteristics.forEach { spec ->
            val characteristic =
                BluetoothGattCharacteristic(
                    spec.uuid,
                    spec.properties,
                    spec.permissions,
                )
            if (spec.hasCccd) {
                val descriptor =
                    BluetoothGattDescriptor(
                        PotsyGattSpec.cccdUuid,
                        BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE,
                    )
                characteristic.addDescriptor(descriptor)
                descriptorsByCharacteristic[descriptor] = spec.characteristic
            }
            service.addCharacteristic(characteristic)
            characteristicByUuid[spec.uuid] = spec.characteristic
            characteristicByObject[characteristic] = spec.characteristic
        }
        val added =
            runCatching { server.addService(service) }
                .getOrElse { throwable ->
                    runCatching { server.close() }
                    return permissionMessage(throwable) ?: "Ошибка регистрации GATT-сервиса: ${throwable.message}"
                }
        if (!added) {
            runCatching { server.close() }
            return "Не удалось зарегистрировать GATT-сервис Potsy Link"
        }
        gattServer = server
        return null
    }

    override fun startAdvertising(): String? {
        if (advertiseCallback != null) return null
        val a = adapter ?: return "Bluetooth недоступен на устройстве"
        val advertiser = runCatching { a.bluetoothLeAdvertiser }.getOrNull() ?: return "Устройство не поддерживает BLE-рекламу"
        val settings =
            AdvertiseSettings.Builder()
                .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                .setConnectable(true)
                .setTimeout(0)
                .build()
        // ADV_IND: флаги + 128-битный UUID сервиса; Android не даёт задать произвольное
        // local name, поэтому «Potsy» идёт как service data в scan response (см. docs/08 §4.1).
        val serviceParcel = ParcelUuid(PotsyGattSpec.serviceUuid)
        val advertiseData =
            AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceUuid(serviceParcel)
                .build()
        val scanResponse =
            AdvertiseData.Builder()
                .setIncludeDeviceName(false)
                .addServiceData(serviceParcel, PotsyGattSpec.ADVERTISE_NAME.toByteArray(Charsets.UTF_8))
                .build()
        val callback =
            object : AdvertiseCallback() {
                override fun onStartFailure(errorCode: Int) {
                    advertiseCallback = null
                    listener?.onError("Не удалось запустить BLE-рекламу (код $errorCode)")
                }

                override fun onStartSuccess(settingsInEffect: AdvertiseSettings) = Unit
            }
        val started =
            try {
                advertiser.startAdvertising(settings, advertiseData, scanResponse, callback)
                true
            } catch (throwable: Throwable) {
                false.also { pendingError = permissionMessage(throwable) ?: "Ошибка BLE-рекламы: ${throwable.message}" }
            }
        pendingError?.let {
            pendingError = null
            return it
        }
        if (started) advertiseCallback = callback
        return null
    }

    override fun stopAdvertising() {
        val callback = advertiseCallback ?: return
        advertiseCallback = null
        runCatching { adapter?.bluetoothLeAdvertiser?.stopAdvertising(callback) }
    }

    override fun close() {
        stopAdvertising()
        val server = gattServer
        gattServer = null
        device = null
        pendingNotifyCharacteristic = null
        if (server != null) {
            runCatching { server.clearServices() }
            runCatching { server.close() }
        }
        characteristicByUuid.clear()
        characteristicByObject.clear()
        descriptorsByCharacteristic.clear()
    }

    override fun notify(characteristic: BleCharacteristic, value: ByteArray): Boolean {
        val server = gattServer ?: return false
        val target = device ?: return false
        val ch = characteristicByObject.entries.firstOrNull { it.value == characteristic }?.key ?: return false
        return try {
            pendingNotifyCharacteristic = characteristic
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                server.notifyCharacteristicChanged(target, ch, false, value)
                true
            } else {
                @Suppress("DEPRECATION")
                ch.value = value
                @Suppress("DEPRECATION")
                server.notifyCharacteristicChanged(target, ch, false)
            }
        } catch (_: SecurityException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    override fun disconnect() {
        val server = gattServer ?: return
        val target = device ?: return
        runCatching { server.cancelConnection(target) }
        device = null
    }

    override fun addressOrNull(): String? = device?.address

    private val gattCallback =
        object : android.bluetooth.BluetoothGattServerCallback() {
            override fun onConnectionStateChange(
                device: android.bluetooth.BluetoothDevice,
                status: Int,
                newState: Int,
            ) {
                when (newState) {
                    android.bluetooth.BluetoothProfile.STATE_CONNECTED -> {
                        this@AndroidPotsyBleTransport.device = device
                        // BluetoothGattServerCallback не отдаёт RSSI; значение появится из скана/кэша.
                        listener?.onClientConnected(device.address, null)
                    }
                    android.bluetooth.BluetoothProfile.STATE_DISCONNECTED -> {
                        if (this@AndroidPotsyBleTransport.device?.address == device.address) {
                            this@AndroidPotsyBleTransport.device = null
                        }
                        val reason = if (status == android.bluetooth.BluetoothGatt.GATT_SUCCESS) null else "status=$status"
                        listener?.onClientDisconnected(reason)
                    }
                }
            }

            override fun onCharacteristicWriteRequest(
                device: android.bluetooth.BluetoothDevice,
                requestId: Int,
                characteristic: BluetoothGattCharacteristic,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                val mapped = characteristicByUuid[characteristic.uuid]
                val payload = value ?: ByteArray(0)
                if (mapped != null && payload.isNotEmpty()) {
                    val safePayload = if (offset <= 0) payload else payload.copyOfRange(offset.coerceAtMost(payload.size), payload.size)
                    listener?.onWrite(mapped, safePayload)
                }
                if (responseNeeded) {
                    runCatching {
                        gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, offset, value)
                    }
                }
            }

            override fun onDescriptorWriteRequest(
                device: android.bluetooth.BluetoothDevice,
                requestId: Int,
                descriptor: BluetoothGattDescriptor,
                preparedWrite: Boolean,
                responseNeeded: Boolean,
                offset: Int,
                value: ByteArray?,
            ) {
                if (responseNeeded) {
                    runCatching {
                        gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, offset, value)
                    }
                }
                val owner = descriptorsByCharacteristic[descriptor] ?: return
                if (descriptor.uuid != PotsyGattSpec.cccdUuid) return
                val bytes = value ?: return
                // Сохраняем CCCD, иначе фреймворк может не отправить notify этому клиенту.
                runCatching {
                    @Suppress("DEPRECATION")
                    descriptor.value = bytes
                }
                val enabled = bytes.isNotEmpty() && (bytes[0].toInt() and 0x01) == 0x01
                listener?.onDescriptorWrite(owner, enabled)
            }

            override fun onExecuteWrite(
                device: android.bluetooth.BluetoothDevice,
                requestId: Int,
                execute: Boolean,
            ) {
                runCatching {
                    gattServer?.sendResponse(device, requestId, android.bluetooth.BluetoothGatt.GATT_SUCCESS, 0, null)
                }
            }

            override fun onMtuChanged(
                device: android.bluetooth.BluetoothDevice,
                mtu: Int,
            ) {
                listener?.onMtuChanged(mtu)
            }

            override fun onNotificationSent(
                device: android.bluetooth.BluetoothDevice,
                status: Int,
            ) {
                val characteristic = pendingNotifyCharacteristic ?: BleCharacteristic.AUDIO_DOWNLINK
                listener?.onNotificationSent(characteristic, status == android.bluetooth.BluetoothGatt.GATT_SUCCESS)
            }

            override fun onServiceAdded(
                status: Int,
                service: android.bluetooth.BluetoothGattService,
            ) = Unit

            override fun onCharacteristicReadRequest(
                device: android.bluetooth.BluetoothDevice,
                requestId: Int,
                offset: Int,
                characteristic: BluetoothGattCharacteristic,
            ) {
                runCatching {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        android.bluetooth.BluetoothGatt.GATT_READ_NOT_PERMITTED,
                        offset,
                        null,
                    )
                }
            }

            override fun onDescriptorReadRequest(
                device: android.bluetooth.BluetoothDevice,
                requestId: Int,
                offset: Int,
                descriptor: BluetoothGattDescriptor,
            ) {
                runCatching {
                    gattServer?.sendResponse(
                        device,
                        requestId,
                        android.bluetooth.BluetoothGatt.GATT_READ_NOT_PERMITTED,
                        offset,
                        null,
                    )
                }
            }
        }

    private fun permissionMessage(throwable: Throwable): String? =
        if (throwable is SecurityException) {
            "Нет разрешения Bluetooth — разрешите BLUETOOTH_SCAN/CONNECT/ADVERTISE в настройках"
        } else {
            null
        }
}
