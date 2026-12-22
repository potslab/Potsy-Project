package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallAction
import org.junit.Test

class ScreeningRuleEngineTest {

    @Test
    fun `whitelist wins over blacklist and busy mode`() {
        val outcome =
            ScreeningRuleEngine.decide(
                number = "+7 (926) 111-22-33",
                knownContact = false,
                policy =
                    ScreeningPolicy(
                        whitelist = setOf("89261112233"),
                        blacklist = setOf("+79261112233"),
                        busyAutoAnswerEnabled = true,
                    ),
            )
        assertThat(outcome.response).isEqualTo(ScreeningResponse.ALLOW)
        assertThat(outcome.action).isEqualTo(CallAction.CALLBACK)
        assertThat(outcome.rule).isEqualTo("whitelist")
    }

    @Test
    fun `blacklist rejects normalized number`() {
        val outcome =
            ScreeningRuleEngine.decide(
                number = "8 (926) 555-00-11",
                knownContact = true,
                policy = ScreeningPolicy(blacklist = setOf("+79265550011")),
            )
        assertThat(outcome.response).isEqualTo(ScreeningResponse.REJECT)
        assertThat(outcome.action).isEqualTo(CallAction.DECLINE)
        assertThat(outcome.rule).isEqualTo("blacklist")
    }

    @Test
    fun `known contact is allowed`() {
        val outcome = ScreeningRuleEngine.decide("+79990001122", knownContact = true, policy = ScreeningPolicy(busyAutoAnswerEnabled = true))
        assertThat(outcome.response).isEqualTo(ScreeningResponse.ALLOW)
        assertThat(outcome.rule).isEqualTo("contact")
    }

    @Test
    fun `busy mode silences unknown incoming in SIM mode`() {
        val outcome = ScreeningRuleEngine.decide("+79995554433", knownContact = false, policy = ScreeningPolicy(busyAutoAnswerEnabled = true))
        assertThat(outcome.response).isEqualTo(ScreeningResponse.SILENCE)
        assertThat(outcome.action).isEqualTo(CallAction.DECLINE)
        assertThat(outcome.rule).isEqualTo("busy_auto_answer")
        assertThat(outcome.reason).contains("Занят")
    }

    @Test
    fun `calendar busy rejects unknown incoming`() {
        val outcome = ScreeningRuleEngine.decide("+79995554433", knownContact = false, policy = ScreeningPolicy(calendarBusy = true))
        assertThat(outcome.response).isEqualTo(ScreeningResponse.REJECT)
        assertThat(outcome.rule).isEqualTo("calendar_busy")
    }

    @Test
    fun `unknown caller policy maps all strategies`() {
        val number = "+79990000000"
        assertThat(ScreeningRuleEngine.decide(number, false, ScreeningPolicy(unknownCallerPolicy = UnknownCallerPolicy.ALLOW)).rule).isEqualTo("default")
        assertThat(ScreeningRuleEngine.decide(number, false, ScreeningPolicy(unknownCallerPolicy = UnknownCallerPolicy.SILENCE)).response)
            .isEqualTo(ScreeningResponse.SILENCE)
        assertThat(ScreeningRuleEngine.decide(number, false, ScreeningPolicy(unknownCallerPolicy = UnknownCallerPolicy.REJECT)).response)
            .isEqualTo(ScreeningResponse.REJECT)
        val skip = ScreeningRuleEngine.decide(number, false, ScreeningPolicy(unknownCallerPolicy = UnknownCallerPolicy.SKIP))
        assertThat(skip.response).isEqualTo(ScreeningResponse.SKIP)
        assertThat(skip.rule).isEqualTo("unknown_skip")
    }

    @Test
    fun `hidden number without contact is default allow`() {
        val outcome = ScreeningRuleEngine.decide(null, knownContact = false, policy = ScreeningPolicy())
        assertThat(outcome.response).isEqualTo(ScreeningResponse.ALLOW)
        assertThat(outcome.rule).isEqualTo("default")
    }

    @Test
    fun `phone number normalizer equates plus seven and eight`() {
        assertThat(PhoneNumberNormalizer.same("+7 926 123-45-67", "89261234567")).isTrue()
        assertThat(PhoneNumberNormalizer.same("+7 926 123-45-67", "+7 926 123-45-68")).isFalse()
        assertThat(PhoneNumberNormalizer.canonical("+7 (495) 120-20-20")).isEqualTo("4951202020")
    }
}
