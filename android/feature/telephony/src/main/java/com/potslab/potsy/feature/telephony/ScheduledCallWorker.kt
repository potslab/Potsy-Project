package com.potslab.potsy.feature.telephony

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.model.ScheduledCall
import java.util.concurrent.TimeUnit

/**
 * Исполнитель отложенных/повторяющихся звонков (docs/07 §7): срабатывает в окне +5 минут,
 * помечает missed/due, показывает уведомление с «Позвонить агентом»/«Отменить» и
 * перепланирует следующий повтор по `repeatRule`. Сам звонок инициируется только по
 * действию пользователя (никаких фоновых исходящих вызовов без подтверждения).
 */
class ScheduledCallWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val id = inputData.getString(KEY_SCHEDULE_ID) ?: return Result.failure()
        val gateway = TelephonyRuntime.gatewayOrNull() ?: return Result.retry()
        val schedule = gateway.scheduledCall(id) ?: return Result.success()
        if (!schedule.enabled) return Result.success()
        val now = TelephonyRuntime.clock().nowMillis()
        val notifications = TelephonyNotificationManager(applicationContext)
        notifications.ensureChannels()
        when (ScheduleCalculator.evaluate(schedule, now)) {
            ScheduleOutcome.NOT_YET -> enqueue(applicationContext, schedule)
            ScheduleOutcome.DUE -> {
                gateway.updateScheduledCall(schedule.copy(status = STATUS_NOTIFIED))
                notifications.notifySchedule(schedule, missed = false)
                scheduleNext(gateway, schedule, now)
            }
            ScheduleOutcome.MISSED -> {
                gateway.updateScheduledCall(schedule.copy(status = STATUS_MISSED))
                notifications.notifySchedule(schedule, missed = true)
                scheduleNext(gateway, schedule, now)
            }
        }
        return Result.success()
    }

    private suspend fun scheduleNext(gateway: TelephonyGateway, schedule: ScheduledCall, now: Long) {
        val next = ScheduleCalculator.nextOccurrence(schedule, now) ?: return
        val updated = schedule.copy(scheduledAt = next, status = STATUS_SCHEDULED, enabled = true)
        gateway.updateScheduledCall(updated)
        enqueue(applicationContext, updated)
    }

    companion object {
        const val KEY_SCHEDULE_ID = "schedule_id"
        const val STATUS_SCHEDULED = "scheduled"
        const val STATUS_NOTIFIED = "notified"
        const val STATUS_MISSED = "missed"

        fun uniqueName(id: String): String = "scheduled_call_$id"

        /** Ставит OneTimeWorkRequest на ближайшее время срабатывания (замена прежнего). */
        fun enqueue(context: Context, schedule: ScheduledCall) {
            if (schedule.id.isBlank() || !schedule.enabled) return
            val delayMs = (schedule.scheduledAt - System.currentTimeMillis()).coerceAtLeast(0)
            val request =
                OneTimeWorkRequestBuilder<ScheduledCallWorker>()
                    .setInputData(workDataOf(KEY_SCHEDULE_ID to schedule.id))
                    .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                    .build()
            WorkManager.getInstance(context.applicationContext)
                .enqueueUniqueWork(uniqueName(schedule.id), ExistingWorkPolicy.REPLACE, request)
        }

        fun cancel(context: Context, id: String) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(uniqueName(id))
        }
    }
}
