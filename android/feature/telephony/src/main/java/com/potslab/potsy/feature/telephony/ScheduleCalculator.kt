package com.potslab.potsy.feature.telephony

import com.potslab.potsy.core.model.ScheduledCall
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

enum class ScheduleOutcome { NOT_YET, DUE, MISSED }

/** Разобранное правило повтора (подмножество RRULE, docs/07 §7). */
sealed interface RepeatSpec {
    data class Daily(val interval: Int) : RepeatSpec

    /** `days` пуст → повтор в тот же день недели, что и исходный `scheduledAt`. */
    data class Weekly(val days: Set<DayOfWeek>, val interval: Int) : RepeatSpec
}

object RepeatRuleParser {
    fun parse(rule: String?): RepeatSpec? {
        val r = rule?.trim()?.lowercase().orEmpty()
        if (r.isEmpty() || r == "none" || r == "once") return null
        return when (r) {
            "daily" -> RepeatSpec.Daily(1)
            "weekdays" -> RepeatSpec.Weekly(WEEKDAYS, 1)
            "weekly" -> RepeatSpec.Weekly(emptySet(), 1)
            else -> parseRrule(r)
        }
    }

    private fun parseRrule(r: String): RepeatSpec? {
        if (!r.startsWith("freq=")) return null
        val parts =
            r.split(";")
                .mapNotNull { part ->
                    val eq = part.split("=", limit = 2)
                    if (eq.size == 2) eq[0].trim() to eq[1].trim() else null
                }
                .toMap()
        val interval = parts["interval"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        return when (parts["freq"]) {
            "daily" -> RepeatSpec.Daily(interval)
            "weekly" -> {
                val days =
                    parts["byday"].orEmpty()
                        .split(",")
                        .mapNotNull { token ->
                            when (token.trim().uppercase()) {
                                "MO" -> DayOfWeek.MONDAY
                                "TU" -> DayOfWeek.TUESDAY
                                "WE" -> DayOfWeek.WEDNESDAY
                                "TH" -> DayOfWeek.THURSDAY
                                "FR" -> DayOfWeek.FRIDAY
                                "SA" -> DayOfWeek.SATURDAY
                                "SU" -> DayOfWeek.SUNDAY
                                else -> null
                            }
                        }
                        .toSet()
                RepeatSpec.Weekly(days, interval)
            }
            else -> null
        }
    }

    private val WEEKDAYS = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
}

/**
 * Расчёт срабатывания отложенных/повторяющихся звонков (docs/07 §7):
 * окно +5 минут, затем `missed`; повтор — следующая дата по `repeatRule`.
 */
object ScheduleCalculator {
    const val EXECUTION_WINDOW_MS = 5 * 60_000L

    fun evaluate(schedule: ScheduledCall, nowMs: Long): ScheduleOutcome {
        if (nowMs < schedule.scheduledAt) return ScheduleOutcome.NOT_YET
        return if (nowMs - schedule.scheduledAt > EXECUTION_WINDOW_MS) ScheduleOutcome.MISSED else ScheduleOutcome.DUE
    }

    /** Следующее срабатывание строго после `nowMs`; `null` для разового звонка. */
    fun nextOccurrence(
        schedule: ScheduledCall,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Long? {
        val spec = RepeatRuleParser.parse(schedule.repeatRule) ?: return null
        val start = Instant.ofEpochMilli(schedule.scheduledAt).atZone(zone)
        return when (spec) {
            is RepeatSpec.Daily -> {
                var candidate = start.plusDays(spec.interval.toLong())
                var guard = 0
                while (candidate.toInstant().toEpochMilli() <= nowMs && guard++ < MAX_STEPS) {
                    candidate = candidate.plusDays(spec.interval.toLong())
                }
                candidate.toInstant().toEpochMilli()
            }
            is RepeatSpec.Weekly -> {
                val days = spec.days.ifEmpty { setOf(start.dayOfWeek) }
                val startDate = start.toLocalDate()
                for (offset in 1..MAX_STEPS) {
                    val date = startDate.plusDays(offset.toLong())
                    if (date.dayOfWeek !in days) continue
                    val weeksBetween = ChronoUnit.DAYS.between(startDate, date) / 7
                    if (weeksBetween % spec.interval.toLong() != 0L) continue
                    val candidate = date.atTime(start.toLocalTime()).atZone(zone).toInstant().toEpochMilli()
                    if (candidate > nowMs) return candidate
                }
                null
            }
        }
    }

    private const val MAX_STEPS = 3_700
}
