package com.potslab.potsy.prod.ble

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Проверка runtime-разрешений BLE (API 31+: BLUETOOTH_SCAN/CONNECT/ADVERTISE). */
interface BlePermissionChecker {
    /** Имена недостающих разрешений; пусто — можно работать с BLE. */
    fun missingPermissions(): List<String>

    fun canUseBle(): Boolean = missingPermissions().isEmpty()

    companion object {
        val ALLOWED: BlePermissionChecker =
            object : BlePermissionChecker {
                override fun missingPermissions(): List<String> = emptyList()
            }

        val REQUIRED_PERMISSIONS: List<String> =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                )
            } else {
                emptyList()
            }
    }
}

class AndroidBlePermissionChecker(
    context: Context,
) : BlePermissionChecker {
    private val appContext = context.applicationContext

    override fun missingPermissions(): List<String> =
        BlePermissionChecker.REQUIRED_PERMISSIONS.filter { permission ->
            appContext.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        }
}
