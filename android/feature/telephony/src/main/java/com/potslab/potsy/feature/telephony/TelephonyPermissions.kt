package com.potslab.potsy.feature.telephony

import android.Manifest
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.potslab.potsy.core.model.TelephonyRoleState

/**
 * Runtime-разрешения и системные роли телефонии (docs/07 §2, §4).
 * Запрашиваются только по явному действию пользователя из UI.
 */
object TelephonyPermissions {
    fun runtimePermissions(): List<String> {
        val list =
            mutableListOf(
                Manifest.permission.READ_CALL_LOG,
                Manifest.permission.READ_CONTACTS,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.ANSWER_PHONE_CALLS,
                Manifest.permission.CALL_PHONE,
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.READ_CALENDAR,
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list += Manifest.permission.POST_NOTIFICATIONS
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list += Manifest.permission.BLUETOOTH_CONNECT
            list += Manifest.permission.BLUETOOTH_SCAN
        }
        return list
    }

    fun has(context: Context, permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    fun read(context: Context): TelephonyRoleState {
        val roleManager =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.getSystemService(RoleManager::class.java)
            } else {
                null
            }
        val screeningRole = roleManager?.isRoleHeld(RoleManager.ROLE_CALL_SCREENING) ?: false
        val dialerRole = roleManager?.isRoleHeld(RoleManager.ROLE_DIALER) ?: false
        return TelephonyRoleState(
            hasCallScreeningRole = screeningRole,
            hasDialerRole = dialerRole,
            hasContactsPermission = has(context, Manifest.permission.READ_CONTACTS),
            hasCallLogPermission = has(context, Manifest.permission.READ_CALL_LOG),
            hasRecordAudioPermission = has(context, Manifest.permission.RECORD_AUDIO),
        )
    }

    /** Intent системного диалога выдачи роли; `null` если роль недоступна/уже выдана. */
    fun roleRequestIntent(context: Context, role: String): Intent? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val roleManager = context.getSystemService(RoleManager::class.java) ?: return null
            if (!roleManager.isRoleAvailable(role) || roleManager.isRoleHeld(role)) return null
            return roleManager.createRequestRoleIntent(role)
        }
        return Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** Строки статусов runtime-разрешений для экрана разрешений/ролей. */
    fun statusRows(context: Context): List<Pair<String, Boolean>> =
        runtimePermissions().map { permission -> permissionLabel(permission) to has(context, permission) }

    private fun permissionLabel(permission: String): String =
        when (permission) {
            Manifest.permission.READ_CALL_LOG -> "Журнал вызовов (READ_CALL_LOG)"
            Manifest.permission.READ_CONTACTS -> "Контакты (READ_CONTACTS)"
            Manifest.permission.READ_PHONE_STATE -> "Состояние телефона (READ_PHONE_STATE)"
            Manifest.permission.ANSWER_PHONE_CALLS -> "Ответ на звонки (ANSWER_PHONE_CALLS)"
            Manifest.permission.CALL_PHONE -> "Исходящие звонки (CALL_PHONE)"
            Manifest.permission.RECORD_AUDIO -> "Микрофон (RECORD_AUDIO)"
            Manifest.permission.READ_CALENDAR -> "Календарь (READ_CALENDAR)"
            Manifest.permission.POST_NOTIFICATIONS -> "Уведомления (POST_NOTIFICATIONS)"
            Manifest.permission.BLUETOOTH_CONNECT -> "Bluetooth (BLUETOOTH_CONNECT)"
            Manifest.permission.BLUETOOTH_SCAN -> "Bluetooth-скан (BLUETOOTH_SCAN)"
            else -> permission.substringAfterLast('.')
        }
}

/** Интенты набора номера для Режима B: ACTION_CALL с разрешением / ACTION_DIAL без него. */
object SimDialIntents {
    fun callIntent(phoneNumber: String): Intent =
        Intent(Intent.ACTION_CALL, Uri.fromParts("tel", phoneNumber.trim(), null))

    fun dialIntent(phoneNumber: String): Intent =
        Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phoneNumber.trim(), null))
}
