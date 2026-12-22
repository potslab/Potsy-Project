package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.ScheduledCall
import java.time.ZoneOffset
import org.junit.Test

class ScheduleCalculatorTest {

    private val zone = ZoneOffset.UTC

    // 2026-12-21 (понедельник) 10:00 UTC
    private val monday10 = 1_797_847_200_000L

    private fun schedule(
        at: Long = monday10,
        rule: String? = null,
    ) = ScheduledCall(
        id = "sch_test",
        contactName = "Мария",
        phoneNumber = "+7 (495) 120-20-20",
        goal = "Подтвердить столик",
        scheduledAt = at,
        repeatRule = rule,
        mode = CallMode.SIP_VOIP,
    )

    @Test
    fun `evaluate returns not yet due and missed by five minute window`() {
        val call = schedule()
        assertThat(ScheduleCalculator.evaluate(call, monday10 - 1)).isEqualTo(ScheduleOutcome.NOT_YET)
        assertThat(ScheduleCalculator.evaluate(call, monday10)).isEqualTo(ScheduleOutcome.DUE)
        assertThat(ScheduleCalculator.evaluate(call, monday10 + ScheduleCalculator.EXECUTION_WINDOW_MS)).isEqualTo(ScheduleOutcome.DUE)
        assertThat(ScheduleCalculator.evaluate(call, monday10 + ScheduleCalculator.EXECUTION_WINDOW_MS + 1)).isEqualTo(ScheduleOutcome.MISSED)
    }

    @Test
    fun `one time call has no next occurrence`() {
        assertThat(ScheduleCalculator.nextOccurrence(schedule(), monday10, zone)).isNull()
        assertThat(RepeatRuleParser.parse("once")).isNull()
        assertThat(RepeatRuleParser.parse(null)).isNull()
    }

    @Test
    fun `daily rule schedules next day`() {
        val next = ScheduleCalculator.nextOccurrence(schedule(rule = "daily"), monday10 + 10_000, zone)
        assertThat(next).isEqualTo(monday10 + 24 * 3_600_000L)
        val rrule = RepeatRuleParser.parse("FREQ=DAILY;INTERVAL=2")
        assertThat(rrule).isEqualTo(RepeatSpec.Daily(2))
    }

    @Test
    fun `weekdays rule skips weekend to monday`() {
        // Пятница 2026-12-25 10:00 UTC
        val friday10 = monday10 + 4 * 24 * 3_600_000L
        val next = ScheduleCalculator.nextOccurrence(schedule(at = friday10, rule = "weekdays"), friday10 + 1_000, zone)
        val monday = friday10 + 3 * 24 * 3_600_000L
        assertThat(next).isEqualTo(monday)
    }

    @Test
    fun `weekly rrule with byday picks matching day`() {
        // Пн 2026-12-21 10:00 UTC; FREQ=WEEKLY;BYDAY=WE → ср 23.12 10:00
        val next = ScheduleCalculator.nextOccurrence(schedule(rule = "FREQ=WEEKLY;BYDAY=WE"), monday10 + 1_000, zone)
        assertThat(next).isEqualTo(monday10 + 2 * 24 * 3_600_000L)
    }

    @Test
    fun `weekly rule without byday repeats same weekday next week`() {
        val next = ScheduleCalculator.nextOccurrence(schedule(rule = "weekly"), monday10 + 1_000, zone)
        assertThat(next).isEqualTo(monday10 + 7 * 24 * 3_600_000L)
    }

    @Test
    fun `next occurrence skips past occurrences when now is much later`() {
        val now = monday10 + 3 * 24 * 3_600_000L + 5_000
        val next = ScheduleCalculator.nextOccurrence(schedule(rule = "daily"), now, zone)
        assertThat(next).isEqualTo(monday10 + 4 * 24 * 3_600_000L)
    }
}
