package com.potslab.potsy.prod.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Foreground-сервис захвата аудио (тип `microphone|connectedDevice`): держит уведомление
 * «Идёт запись» с кнопкой «Стоп» и делегирует остановку [AudioPipelineService] через
 * [PotsyAudioRuntime]. Стартует только по явному действию пользователя (старт захвата).
 */
class PotsyAudioService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                PotsyAudioRuntime.requestStop()
                stopForegroundCompat()
                stopSelf()
            }
            else -> {
                PotsyAudioNotifications.ensureChannel(this)
                startCaptureForeground()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { PotsyAudioRuntime.requestStop() }
        stopForegroundCompat()
        super.onDestroy()
    }

    private fun startCaptureForeground() {
        val notification = PotsyAudioNotifications.build(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                PotsyAudioNotifications.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(PotsyAudioNotifications.NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    companion object {
        const val ACTION_START = "com.potslab.potsy.prod.audio.action.START_CAPTURE"
        const val ACTION_STOP = "com.potslab.potsy.prod.audio.action.STOP_CAPTURE"
    }
}

/** Канал и уведомление foreground-записи (кнопка «Стоп», без dev-жаргона). */
object PotsyAudioNotifications {
    const val CHANNEL_ID = "potsy_audio_capture"
    const val NOTIFICATION_ID = 4102
    private const val CHANNEL_NAME = "Запись и голосовой агент"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel =
            NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_LOW).apply {
                description = "Фоновая запись звука и голосовой ввод"
                setShowBadge(false)
            }
        manager.createNotificationChannel(channel)
    }

    @Suppress("DEPRECATION")
    fun build(context: Context): Notification {
        ensureChannel(context)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        val stopIntent =
            Intent(context, PotsyAudioService::class.java).setAction(PotsyAudioService.ACTION_STOP)
        val stopPending = PendingIntent.getService(context, 1, stopIntent, flags)
        val openPending =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let { launch ->
                PendingIntent.getActivity(context, 0, launch, flags)
            }
        val builder =
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("Potsy")
                .setContentText("Идёт запись")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .addAction(
                    Notification.Action.Builder(
                        android.R.drawable.ic_media_pause,
                        "Стоп",
                        stopPending,
                    ).build()
                )
        if (openPending != null) builder.setContentIntent(openPending)
        return builder.build()
    }
}

/** Запуск/остановка foreground-сервиса без исключений наружу (ошибки старта → `false`). */
interface AudioServiceLauncher {
    fun start(sessionId: String): Boolean

    fun stop()

    companion object {
        val NO_OP: AudioServiceLauncher =
            object : AudioServiceLauncher {
                override fun start(sessionId: String): Boolean = true

                override fun stop() = Unit
            }
    }
}

class AndroidAudioServiceLauncher(
    private val context: Context,
) : AudioServiceLauncher {
    override fun start(sessionId: String): Boolean =
        runCatching {
            val intent =
                Intent(context, PotsyAudioService::class.java)
                    .setAction(PotsyAudioService.ACTION_START)
                    .putExtra(EXTRA_SESSION_ID, sessionId)
            context.startForegroundService(intent)
            true
        }.getOrDefault(false)

    override fun stop() {
        runCatching { context.stopService(Intent(context, PotsyAudioService::class.java)) }
    }

    companion object {
        const val EXTRA_SESSION_ID = "session_id"
    }
}

/** Точка входа для кнопки «Стоп» в уведомлении: указывает на активный пайплайн. */
object PotsyAudioRuntime {
    @Volatile var onStopRequested: (() -> Unit)? = null

    fun requestStop() {
        onStopRequested?.invoke()
    }
}
