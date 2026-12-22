package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallState
import org.junit.Test

class CallLogDeduperTest {
    private fun entry(
        id: String,
        number: String?,
        startedAt: Long,
        durationMs: Long = 0L,
        mode: CallMode = CallMode.SIM_SCREENING,
        summary: String = "",
    ): CallLogEntry =
        CallLogEntry(
            id = id,
            party = CallParty(name = "Абонент", number = number),
            direction = CallDirection.INCOMING,
            mode = mode,
            state = CallState.ENDED,
            startedAt = startedAt,
            durationMs = durationMs,
            summary = summary,
        )

    @Test
    fun `same sim call from room and call log is deduplicated once`() {
        val appEntry = entry("log_sim_1", "+7 (926) 123-45-67", startedAt = 1_000_000L, summary = "Режим «Занят»")
        val sysEntry = entry("sys_42", "89261234567", startedAt = 1_005_000L, durationMs = 42_000L)
        val merged = CallLogDeduper.merge(listOf(appEntry), listOf(sysEntry))
        assertThat(merged).hasSize(1)
        assertThat(merged.single().id).isEqualTo("log_sim_1")
        assertThat(merged.single().summary).contains("Занят")
        // Длительность берётся из системного журнала, если в сессии приложения 0.
        assertThat(merged.single().durationMs).isEqualTo(42_000L)
    }

    @Test
    fun `different number or distant time is kept as separate record`() {
        val appEntry = entry("log_sim_1", "+79261234567", startedAt = 1_000_000L)
        val otherNumber = entry("sys_1", "+79260000000", startedAt = 1_000_000L)
        val farInTime = entry("sys_2", "+79261234567", startedAt = 1_000_000L + CallLogDeduper.DEDUPE_WINDOW_MS + 1)
        val merged = CallLogDeduper.merge(listOf(appEntry), listOf(otherNumber, farInTime))
        assertThat(merged.map { it.id }).containsExactly("log_sim_1", "sys_1", "sys_2")
    }

    @Test
    fun `hidden numbers and non-sim entries are never deduplicated`() {
        val appEntry = entry("log_call", null, startedAt = 1_000_000L, mode = CallMode.SIP_VOIP)
        val sysEntry = entry("sys_9", null, startedAt = 1_000_000L)
        val merged = CallLogDeduper.merge(listOf(appEntry), listOf(sysEntry))
        assertThat(merged).hasSize(2)
    }

    @Test
    fun `result is sorted newest first`() {
        val older = entry("sys_1", "+74950000001", startedAt = 500_000L)
        val newer = entry("sys_2", "+74950000002", startedAt = 900_000L)
        val merged = CallLogDeduper.merge(emptyList(), listOf(older, newer))
        assertThat(merged.map { it.id }).containsExactly("sys_2", "sys_1").inOrder()
    }
}
