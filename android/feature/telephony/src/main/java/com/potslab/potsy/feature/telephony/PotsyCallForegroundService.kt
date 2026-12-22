package com.potslab.potsy.feature.telephony

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.content.ContextCompat
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState

/**
 * Foreground-сервис активного звонка (типы microphone|phoneCall|connectedDevice):
 * держит процесс живым во время звонка и показывает ongoing-уведомление с действиями.
 * В Режиме B (SIM) аудио звонка принадлежит системе — сервис не захватывает его.
 */
class PotsyCallForegroundService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopForegroundCompat()
                stopSelf()
            }
            ACTION_START -> {
                val partyName = intent.getStringExtra(EXTRA_PARTY).orEmpty().ifBlank { "Звонок" }
                val call =
                    CallSession(
                        id = intent.getStringExtra(EXTRA_CALL_ID).orEmpty().ifBlank { "fg_call" },
                        party = CallParty(name = partyName, number = intent.getStringExtra(EXTRA_NUMBER)),
                        direction = CallDirection.OUTGOING,
                        mode = CallMode.SIM_SCREENING,
                        state = CallState.ACTIVE_USER,
                        goal = intent.getStringExtra(EXTRA_GOAL),
                        audioRoute = runCatching { AudioRoute.valueOf(intent.getStringExtra(EXTRA_ROUTE) ?: AudioRoute.PHONE_MIC.name) }
                            .getOrDefault(AudioRoute.PHONE_MIC),
                    )
                val notification = ActiveCallNotificationBuilder(applicationContext).buildActiveCall(call)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(NOTIFICATION_ID, notification, FOREGROUND_TYPES)
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4300
        private const val ACTION_START = "com.potslab.potsy.telephony.FG_START"
        private const val ACTION_STOP = "com.potslab.potsy.telephony.FG_STOP"
        private const val EXTRA_CALL_ID = "call_id"
        private const val EXTRA_PARTY = "party"
        private const val EXTRA_NUMBER = "number"
        private const val EXTRA_GOAL = "goal"
        private const val EXTRA_ROUTE = "route"

        private const val FOREGROUND_TYPES =
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_PHONE_CALL or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE

        fun start(context: Context, call: CallSession) {
            val intent =
                Intent(context, PotsyCallForegroundService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_CALL_ID, call.id)
                    .putExtra(EXTRA_PARTY, call.party.name)
                    .putExtra(EXTRA_NUMBER, call.party.number)
                    .putExtra(EXTRA_GOAL, call.goal)
                    .putExtra(EXTRA_ROUTE, call.audioRoute.name)
            runCatching { ContextCompat.startForegroundService(context.applicationContext, intent) }
        }

        fun stop(context: Context) {
            runCatching { context.applicationContext.stopService(Intent(context.applicationContext, PotsyCallForegroundService::class.java)) }
        }
    }
}
