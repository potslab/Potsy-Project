package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import org.junit.Test

class SimCallStateMachineTest {
    private fun ringing(id: String = "sim_1"): CallSession =
        CallSession(
            id = id,
            party = CallParty("Неизвестный", "+79261234567"),
            direction = CallDirection.INCOMING,
            mode = CallMode.SIM_SCREENING,
            state = CallState.RINGING,
            startedAt = 1_000L,
            summary = "Режим «Занят»: звонок приглушён",
        )

    @Test
    fun `ringing incoming finalized on idle without answer`() {
        val call = ringing()
        val result = SimCallStateMachine.onIdle(incoming = call, active = null, now = 5_000L)
        assertThat(result.incoming).isNull()
        assertThat(result.active).isNull()
        assertThat(result.missedIncoming).isTrue()
        val ended = result.ended!!
        assertThat(ended.id).isEqualTo("sim_1")
        assertThat(ended.state).isEqualTo(CallState.ENDED)
        assertThat(ended.endedAt).isEqualTo(5_000L)
        assertThat(ended.durationMs).isEqualTo(0L)
    }

    @Test
    fun `offhook moves ringing incoming to active user`() {
        val call = ringing()
        val result = SimCallStateMachine.onOffhook(incoming = call, active = null, now = 2_500L)
        assertThat(result.incoming).isNull()
        assertThat(result.ended).isNull()
        val active = result.active!!
        assertThat(active.state).isEqualTo(CallState.ACTIVE_USER)
        assertThat(active.startedAt).isEqualTo(2_500L)
        assertThat(active.durationMs).isEqualTo(0L)
    }

    @Test
    fun `active call ended on idle with duration`() {
        val active =
            ringing().copy(state = CallState.ACTIVE_USER, startedAt = 2_000L)
        val result = SimCallStateMachine.onIdle(incoming = null, active = active, now = 9_000L)
        assertThat(result.active).isNull()
        assertThat(result.missedIncoming).isFalse()
        val ended = result.ended!!
        assertThat(ended.state).isEqualTo(CallState.ENDED)
        assertThat(ended.endedAt).isEqualTo(9_000L)
        assertThat(ended.durationMs).isEqualTo(7_000L)
    }

    @Test
    fun `dialing outgoing connects on offhook and ends with zero duration when cancelled`() {
        val dialing =
            CallSession(
                id = "call_out",
                party = CallParty("Мария", "+74951202020"),
                direction = CallDirection.OUTGOING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.DIALING,
                startedAt = 1_000L,
            )
        val connected = SimCallStateMachine.onOffhook(incoming = null, active = dialing, now = 3_000L)
        assertThat(connected.active!!.state).isEqualTo(CallState.ACTIVE_USER)
        assertThat(connected.active!!.startedAt).isEqualTo(3_000L)

        val cancelled = SimCallStateMachine.onIdle(incoming = null, active = dialing, now = 4_000L)
        assertThat(cancelled.ended!!.state).isEqualTo(CallState.ENDED)
        assertThat(cancelled.ended!!.durationMs).isEqualTo(0L)
    }

    @Test
    fun `ring timeout finalizes stuck ringing session`() {
        val call = ringing()
        val result = SimCallStateMachine.onRingTimeout(incoming = call, now = 61_000L)
        assertThat(result.incoming).isNull()
        assertThat(result.missedIncoming).isTrue()
        assertThat(result.ended!!.state).isEqualTo(CallState.ENDED)
        assertThat(result.ended!!.endedAt).isEqualTo(61_000L)
        assertThat(result.ended!!.durationMs).isEqualTo(0L)
    }

    @Test
    fun `idle with no call is a no-op`() {
        val result = SimCallStateMachine.onIdle(incoming = null, active = null, now = 1_000L)
        assertThat(result.incoming).isNull()
        assertThat(result.active).isNull()
        assertThat(result.ended).isNull()
        assertThat(result.missedIncoming).isFalse()
    }
}
