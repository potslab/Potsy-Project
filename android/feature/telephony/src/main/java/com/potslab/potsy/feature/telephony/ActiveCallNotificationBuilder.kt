package com.potslab.potsy.feature.telephony

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision

/**
 * Билдеры уведомлений телефонии (docs/07 §11): входящий/пропущенный SIM-звонок,
 * активный звонок, напоминание о запланированном звонке.
 * Действия управления звонком ведут в [TelephonyActionReceiver] через `PendingIntent.getBroadcast`,
 * а «Перезвонить»/«Позвонить» для SIM — сразу `PendingIntent.getActivity` с ACTION_DIAL/ACTION_CALL
 * (надёжнее и не зависит от BAL-гранта фоновому `startActivity` из receiver).
 */
class ActiveCallNotificationBuilder(private val context: Context) {

    fun buildIncomingScreened(call: CallSession, decision: ScreeningDecision): Notification {
        val builder =
            NotificationCompat.Builder(context, TelephonyNotificationManager.CHANNEL_CALLS)
                .setSmallIcon(android.R.drawable.ic_menu_call)
                .setContentTitle("Входящий звонок: ${call.party.name}")
                .setContentText("${call.party.number ?: "номер скрыт"} · ${decision.reason}")
                .setStyle(NotificationCompat.BigTextStyle().bigText("${call.party.name}\n${call.party.number ?: "номер скрыт"}\n${decision.reason}"))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setCategory(NotificationCompat.CATEGORY_CALL)
                .setAutoCancel(true)
                .addAction(
                    0,
                    "Ответить",
                    TelephonyActionReceiver.pendingIntent(context, TelephonyActionReceiver.ACTION_ANSWER, call.id, requestCode(call.id, 2)),
                )
                .addAction(
                    0,
                    "Отклонить",
                    TelephonyActionReceiver.pendingIntent(context, TelephonyActionReceiver.ACTION_DECLINE, call.id, requestCode(call.id, 3)),
                )
                .addAction(
                    0,
                    "Перезвонить",
                    dialActivityPendingIntent(call.party.number.orEmpty(), requestCode(call.id, 4)),
                )
        val launchIntent = launchIntent()
        if (launchIntent != null) {
            val content = PendingIntent.getActivity(context, requestCode(call.id, 1), launchIntent, PENDING_FLAGS)
            builder.setContentIntent(content)
            if (canUseFullScreenIntent()) builder.setFullScreenIntent(content, true)
        }
        return builder.build()
    }

    fun buildMissed(call: CallSession, decision: ScreeningDecision): Notification {
        val text = "${call.party.number ?: "номер скрыт"} · ${decision.reason}"
        return NotificationCompat.Builder(context, TelephonyNotificationManager.CHANNEL_CALL_SUMMARY)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle("Пропущенный звонок: ${call.party.name}")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${call.party.name}\n$text\nРазговор не записан (SIM-аудио недоступно)"))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingLaunch(call.id, 5))
            .addAction(
                0,
                "Перезвонить",
                dialActivityPendingIntent(call.party.number.orEmpty(), requestCode(call.id, 6)),
            )
            .build()
    }

    fun buildActiveCall(call: CallSession): Notification =
        NotificationCompat.Builder(context, TelephonyNotificationManager.CHANNEL_CALLS)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(call.party.name)
            .setContentText("цель: ${call.goal ?: "—"} · маршрут: ${call.audioRoute.name}")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setOngoing(true)
            .setContentIntent(pendingLaunch(call.id, 7))
            .addAction(
                0,
                "Перехватить",
                TelephonyActionReceiver.pendingIntent(context, TelephonyActionReceiver.ACTION_INTERCEPT, call.id, requestCode(call.id, 8)),
            )
            .addAction(
                0,
                "Handsfree",
                TelephonyActionReceiver.pendingIntent(context, TelephonyActionReceiver.ACTION_HANDSFREE, call.id, requestCode(call.id, 9)),
            )
            .addAction(
                0,
                "Завершить",
                TelephonyActionReceiver.pendingIntent(context, TelephonyActionReceiver.ACTION_STOP, call.id, requestCode(call.id, 10)),
            )
            .build()

    fun buildScheduled(schedule: ScheduledCall, missed: Boolean): Notification {
        val title =
            if (missed) "Пропущен запланированный звонок: ${schedule.contactName}"
            else "Пора звонить: ${schedule.contactName}"
        val text = "Цель: ${schedule.goal} · лимит ${schedule.maxDurationSec} с"
        val sim = schedule.mode == CallMode.SIM_SCREENING
        val callAction =
            if (sim) {
                dialActivityPendingIntent(schedule.phoneNumber.orEmpty(), requestCode(schedule.id, 14))
            } else {
                TelephonyActionReceiver.schedulePendingIntent(
                    context,
                    TelephonyActionReceiver.ACTION_SCHEDULE_CALL,
                    schedule.id,
                    requestCode(schedule.id, 11) + 1,
                )
            }
        return NotificationCompat.Builder(context, TelephonyNotificationManager.CHANNEL_SCHEDULED)
            .setSmallIcon(android.R.drawable.ic_menu_call)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("${schedule.contactName}\n$text"))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingLaunch(schedule.id, 12))
            .addAction(
                0,
                if (sim) "Позвонить по SIM" else "Позвонить агентом",
                callAction,
            )
            .addAction(
                0,
                "Отменить",
                TelephonyActionReceiver.schedulePendingIntent(
                    context,
                    TelephonyActionReceiver.ACTION_SCHEDULE_CANCEL,
                    schedule.id,
                    requestCode(schedule.id, 11) + 2,
                ),
            )
            .build()
    }

    fun buildSimple(title: String, text: String): Notification =
        NotificationCompat.Builder(context, TelephonyNotificationManager.CHANNEL_CALL_SUMMARY)
            .setSmallIcon(android.R.drawable.ic_menu_info_details)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(pendingLaunch("simple", 13))
            .build()

    /** Готовый системный набор/звонок: ACTION_CALL при CALL_PHONE, иначе ACTION_DIAL. */
    private fun dialActivityPendingIntent(phoneNumber: String, requestCode: Int): PendingIntent {
        val trimmed = phoneNumber.trim()
        val canCall = TelephonyPermissions.has(context, Manifest.permission.CALL_PHONE)
        val intent =
            (if (canCall) SimDialIntents.callIntent(trimmed) else SimDialIntents.dialIntent(trimmed))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return PendingIntent.getActivity(context, requestCode, intent, PENDING_FLAGS)
    }

    /** На Android 14+ full-screen intent только при выданном системном разрешении, иначе heads-up. */
    private fun canUseFullScreenIntent(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true
        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        return manager.canUseFullScreenIntent()
    }

    private fun launchIntent(): Intent? = context.packageManager.getLaunchIntentForPackage(context.packageName)

    private fun pendingLaunch(key: String, salt: Int): PendingIntent? {
        val intent = launchIntent() ?: return null
        return PendingIntent.getActivity(context, requestCode(key, salt), intent, PENDING_FLAGS)
    }

    private fun requestCode(key: String, salt: Int): Int = (key.hashCode() * 31 + salt) and 0x7FFF_FFFF

    private companion object {
        const val PENDING_FLAGS = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    }
}
