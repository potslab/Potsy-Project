package com.potslab.potsy.feature.telephony

import android.Manifest
import android.content.Context
import android.provider.CalendarContract

/** Проверка «занят по календарю» для правил скрининга (локально, при READ_CALENDAR). */
object CalendarBusyChecker {
    fun isBusy(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (!TelephonyPermissions.has(context, Manifest.permission.READ_CALENDAR)) return false
        return runCatching {
            val selection = "${CalendarContract.Events.DTSTART} <= ? AND ${CalendarContract.Events.DTEND} > ? AND ${CalendarContract.Events.DELETED} = 0"
            context.contentResolver
                .query(
                    CalendarContract.Events.CONTENT_URI,
                    arrayOf(CalendarContract.Events._ID),
                    selection,
                    arrayOf(nowMs.toString(), nowMs.toString()),
                    null,
                )?.use { cursor -> cursor.moveToFirst() }
                ?: false
        }.getOrDefault(false)
    }
}
