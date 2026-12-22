package com.potslab.potsy.feature.telephony

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationManagerCompat
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision

/** Каналы и публикация уведомлений телефонии (docs/07 §11). */
class TelephonyNotificationManager(private val context: Context) {
    private val builder = ActiveCallNotificationBuilder(context)
    private val manager = NotificationManagerCompat.from(context)

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val systemManager = context.getSystemService(NotificationManager::class.java) ?: return
        val channels =
            listOf(
                NotificationChannel(CHANNEL_CALLS, "Звонки", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Входящие и активные звонки Potsy"
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                },
                NotificationChannel(CHANNEL_CALL_SUMMARY, "Итоги звонков", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Пропущенные звонки и саммари"
                },
                NotificationChannel(CHANNEL_SCHEDULED, "Расписание звонков", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Напоминания о запланированных звонках"
                },
                NotificationChannel(CHANNEL_STICKERS, "Стикеры", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Карточки-предложения действий"
                },
            )
        systemManager.createNotificationChannels(channels)
    }

    fun notifyIncoming(call: CallSession, decision: ScreeningDecision) {
        if (!canNotify()) return
        ensureChannels()
        manager.notify(idIncoming(call.id), builder.buildIncomingScreened(call, decision))
    }

    fun notifyMissed(call: CallSession, decision: ScreeningDecision) {
        if (!canNotify()) return
        ensureChannels()
        manager.notify(idMissed(call.id), builder.buildMissed(call, decision))
    }

    fun notifyActive(call: CallSession) {
        if (!canNotify()) return
        ensureChannels()
        manager.notify(idActive(call.id), builder.buildActiveCall(call))
    }

    fun notifySchedule(schedule: ScheduledCall, missed: Boolean) {
        if (!canNotify()) return
        ensureChannels()
        manager.notify(idSchedule(schedule.id), builder.buildScheduled(schedule, missed))
    }

    fun notifySimple(title: String, text: String) {
        if (!canNotify()) return
        ensureChannels()
        manager.notify(idSimple(text), builder.buildSimple(title, text))
    }

    fun cancelIncoming(callId: String) {
        manager.cancel(idIncoming(callId))
    }

    fun cancelActive(callId: String) {
        manager.cancel(idActive(callId))
    }

    fun cancelSchedule(id: String) {
        manager.cancel(idSchedule(id))
    }

    private fun canNotify(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!TelephonyPermissions.has(context, Manifest.permission.POST_NOTIFICATIONS)) return false
        }
        return manager.areNotificationsEnabled()
    }

    companion object {
        const val CHANNEL_CALLS = "calls"
        const val CHANNEL_CALL_SUMMARY = "call_summary"
        const val CHANNEL_SCHEDULED = "scheduled_calls"
        const val CHANNEL_STICKERS = "stickers"

        fun idIncoming(callId: String): Int = 4100 + (callId.hashCode() and 0x3FF)

        fun idMissed(callId: String): Int = 4600 + (callId.hashCode() and 0x3FF)

        fun idActive(callId: String): Int = 4300 + (callId.hashCode() and 0x3FF)

        fun idSchedule(scheduleId: String): Int = 5100 + (scheduleId.hashCode() and 0x3FF)

        fun idSimple(key: String): Int = 5900 + (key.hashCode() and 0x3FF)
    }
}
