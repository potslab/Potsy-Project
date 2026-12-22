package com.potslab.potsy.feature.telephony

import android.Manifest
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
 * Foreground-сервис аудиотракта Режима A (VoIP/SIP full-duplex): тип `microphone`,
 * сервис держит микрофонный канал живым в фоне во время VoIP-звонка.
 *
 * В Режиме B (SIM) не стартует: SIM-аудио стороннему приложению недоступно, а тип
 * `phoneCall` требовал бы `MANAGE_OWN_CALLS`/`ROLE_DIALER` (свой `ConnectionService`) и
 * падал бы `SecurityException` на Android 14+. Активный SIM-звонок показывает обычное
 * ongoing-уведомление через [TelephonyNotificationManager.notifyActive].
 * Движок Режима A в prod — заглушка, поэтому сервис пока не вызывается из UI.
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
                if (!hasMicPrecondition()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                val partyName = intent.getStringExtra(EXTRA_PARTY).orEmpty().ifBlank { "Звонок" }
                val call =
                    CallSession(
                        id = intent.getStringExtra(EXTRA_CALL_ID).orEmpty().ifBlank { "fg_call" },
                        party = CallParty(name = partyName, number = intent.getStringExtra(EXTRA_NUMBER)),
                        direction = CallDirection.OUTGOING,
                        mode = CallMode.SIP_VOIP,
                        state = CallState.ACTIVE_USER,
                        goal = intent.getStringExtra(EXTRA_GOAL),
                        audioRoute = runCatching { AudioRoute.valueOf(intent.getStringExtra(EXTRA_ROUTE) ?: AudioRoute.PHONE_MIC.name) }
                            .getOrDefault(AudioRoute.PHONE_MIC),
                    )
                val notification = ActiveCallNotificationBuilder(applicationContext).buildActiveCall(call)
                val started =
                    runCatching {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                        } else {
                            startForeground(NOTIFICATION_ID, notification)
                        }
                    }.isSuccess
                if (!started) {
                    // Нет прав/разрешён старт из фона: не падаем, оставляем только уведомление.
                    TelephonyNotificationManager(applicationContext).notifyActive(call)
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun hasMicPrecondition(): Boolean =
        TelephonyPermissions.has(applicationContext, Manifest.permission.RECORD_AUDIO)

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    companion object {
        private const val NOTIFICATION_ID = 4000
        private const val ACTION_START = "com.potslab.potsy.telephony.FG_START"
        private const val ACTION_STOP = "com.potslab.potsy.telephony.FG_STOP"
        private const val EXTRA_CALL_ID = "call_id"
        private const val EXTRA_PARTY = "party"
        private const val EXTRA_NUMBER = "number"
        private const val EXTRA_GOAL = "goal"
        private const val EXTRA_ROUTE = "route"

        /** Запуск только из Режима A (микрофонный тракт); без RECORD_AUDIO не стартует. */
        fun start(context: Context, call: CallSession) {
            if (!TelephonyPermissions.has(context, Manifest.permission.RECORD_AUDIO)) return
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
