package com.potslab.potsy.feature.telephony

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.model.CallMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Обработчик действий уведомлений (ответ/отклонить/перехват/стоп/перезвонить,
 * «Позвонить агентом»/«Отменить» для расписания). exported=false — вызывается только
 * через `PendingIntent` приложения.
 */
class TelephonyActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appContext = context.applicationContext
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                handle(appContext, action, intent)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun handle(context: Context, action: String, intent: Intent) {
        val gateway = TelephonyRuntime.gatewayOrNull()
        val callId = intent.getStringExtra(EXTRA_CALL_ID).orEmpty()
        val scheduleId = intent.getStringExtra(EXTRA_SCHEDULE_ID).orEmpty()
        val number = intent.getStringExtra(EXTRA_NUMBER).orEmpty()
        val notifications = TelephonyNotificationManager(context)
        when (action) {
            ACTION_ANSWER -> gateway?.answerCall(callId)
            ACTION_DECLINE -> gateway?.declineCall(callId)
            ACTION_STOP -> gateway?.endCall()
            ACTION_INTERCEPT -> gateway?.intercept()
            ACTION_HANDSFREE -> gateway?.setHandsfree(true)
            ACTION_CALLBACK -> startDial(context, number)
            ACTION_SCHEDULE_CALL -> handleScheduledCall(context, gateway, scheduleId, notifications)
            ACTION_SCHEDULE_CANCEL -> {
                gateway?.cancelScheduledCall(scheduleId)
                notifications.cancelSchedule(scheduleId)
            }
        }
    }

    private suspend fun handleScheduledCall(
        context: Context,
        gateway: TelephonyGateway?,
        scheduleId: String,
        notifications: TelephonyNotificationManager,
    ) {
        val schedule = gateway?.scheduledCall(scheduleId) ?: return
        if (schedule.mode == CallMode.SIM_SCREENING) {
            startDial(context, schedule.phoneNumber.orEmpty())
            return
        }
        // Режим A (VoIP/SIP) требует SIP-движка: в prod это заглушка NotImplementedError.
        val failure =
            runCatching {
                val prepared =
                    gateway.prepareCall(
                        com.potslab.potsy.core.model.CallDraft(
                            id = "draft_${schedule.id}",
                            contactName = schedule.contactName,
                            phoneNumber = schedule.phoneNumber,
                            goal = schedule.goal,
                            scheduledAt = schedule.scheduledAt,
                        ),
                    )
                if (prepared is com.potslab.potsy.core.common.AppResult.Success) {
                    gateway.confirmCall(prepared.value.id)
                }
            }.exceptionOrNull()
        if (failure != null) {
            notifications.notifySimple(
                "Агент не может позвонить",
                "Режим A (SIP/VoIP) не подключён: ${schedule.contactName}. ${failure.message.orEmpty()}",
            )
        }
    }

    private fun startDial(context: Context, phoneNumber: String) {
        val trimmed = phoneNumber.trim()
        if (trimmed.isEmpty()) return
        val intent = SimDialIntents.dialIntent(trimmed).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(intent) }
    }

    companion object {
        const val ACTION_ANSWER = "com.potslab.potsy.telephony.ANSWER"
        const val ACTION_DECLINE = "com.potslab.potsy.telephony.DECLINE"
        const val ACTION_STOP = "com.potslab.potsy.telephony.STOP"
        const val ACTION_INTERCEPT = "com.potslab.potsy.telephony.INTERCEPT"
        const val ACTION_HANDSFREE = "com.potslab.potsy.telephony.HANDSFREE"
        const val ACTION_CALLBACK = "com.potslab.potsy.telephony.CALLBACK"
        const val ACTION_SCHEDULE_CALL = "com.potslab.potsy.telephony.SCHEDULE_CALL"
        const val ACTION_SCHEDULE_CANCEL = "com.potslab.potsy.telephony.SCHEDULE_CANCEL"

        const val EXTRA_CALL_ID = "call_id"
        const val EXTRA_SCHEDULE_ID = "schedule_id"
        const val EXTRA_NUMBER = "number"

        fun pendingIntent(context: Context, action: String, callId: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, TelephonyActionReceiver::class.java).setAction(action).putExtra(EXTRA_CALL_ID, callId)
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun schedulePendingIntent(context: Context, action: String, scheduleId: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, TelephonyActionReceiver::class.java).setAction(action).putExtra(EXTRA_SCHEDULE_ID, scheduleId)
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        fun dialPendingIntent(context: Context, number: String, requestCode: Int): PendingIntent {
            val intent = Intent(context, TelephonyActionReceiver::class.java).setAction(ACTION_CALLBACK).putExtra(EXTRA_NUMBER, number)
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }
}
