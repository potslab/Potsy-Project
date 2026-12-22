package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallState
import org.junit.Test

class CallLogMapperTest {

    @Test
    fun `outgoing call maps direction name and duration`() {
        val entry =
            CallLogMapper.map(
                CallLogRow(
                    id = 7L,
                    number = "+7 (495) 120-20-20",
                    cachedName = "Ресторан «Пряный»",
                    type = CallLogMapper.TYPE_OUTGOING,
                    date = 1_700_000_000_000,
                    durationSec = 42,
                )
            )
        assertThat(entry.id).isEqualTo("sys_7")
        assertThat(entry.direction).isEqualTo(CallDirection.OUTGOING)
        assertThat(entry.party.name).isEqualTo("Ресторан «Пряный»")
        assertThat(entry.party.number).isEqualTo("+7 (495) 120-20-20")
        assertThat(entry.durationMs).isEqualTo(42_000)
        assertThat(entry.mode).isEqualTo(CallMode.SIM_SCREENING)
        assertThat(entry.state).isEqualTo(CallState.ENDED)
        assertThat(entry.recorded).isFalse()
    }

    @Test
    fun `missed call has summary and falls back to number as name`() {
        val entry =
            CallLogMapper.map(
                CallLogRow(
                    id = 8L,
                    number = "+79990001122",
                    cachedName = null,
                    type = CallLogMapper.TYPE_MISSED,
                    date = 1_700_000_100_000,
                    durationSec = -5,
                )
            )
        assertThat(entry.direction).isEqualTo(CallDirection.INCOMING)
        assertThat(entry.party.name).isEqualTo("+79990001122")
        assertThat(entry.summary).contains("Пропущенный")
        assertThat(entry.durationMs).isEqualTo(0)
    }

    @Test
    fun `hidden number becomes unknown party`() {
        val entry =
            CallLogMapper.map(
                CallLogRow(id = 9L, number = "Private", cachedName = null, type = CallLogMapper.TYPE_REJECTED, date = 1L, durationSec = 0)
            )
        assertThat(entry.party.name).isEqualTo("Неизвестный номер")
        assertThat(entry.party.number).isNull()
        assertThat(entry.summary).contains("отклонён")
    }

    @Test
    fun `mapAll keeps order and maps blocked type`() {
        val result =
            CallLogMapper.mapAll(
                listOf(
                    CallLogRow(1, "+70000000001", "A", CallLogMapper.TYPE_INCOMING, 10, 1),
                    CallLogRow(2, "+70000000002", "B", CallLogMapper.TYPE_BLOCKED, 20, 0),
                )
            )
        assertThat(result).hasSize(2)
        assertThat(result[0].id).isEqualTo("sys_1")
        assertThat(result[1].summary).contains("заблокирован")
    }
}
