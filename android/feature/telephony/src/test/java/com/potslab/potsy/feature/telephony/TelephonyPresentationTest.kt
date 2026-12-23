package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SpeakerRole
import org.junit.Test

class TelephonyPresentationTest {
    private fun session(
        mode: CallMode = CallMode.SIP_VOIP,
        state: CallState = CallState.ACTIVE_AGENT,
        secretary: Boolean = false,
        durationMs: Long = 2_000L,
    ) = CallSession(
        id = "c_1",
        party = CallParty("Курьер Игорь", "+7 926 000-11-22"),
        direction = CallDirection.INCOMING,
        mode = mode,
        state = state,
        durationMs = durationMs,
        isSecretary = secretary,
        goal = "Уточнить время доставки",
    )

    @Test
    fun greeting_containsNameGoalAndAiDisclaimer() {
        val greeting = outgoingGreetingTemplate("Мария", "Забронировать столик.")
        assertThat(greeting).contains("Мария")
        assertThat(greeting).contains("Забронировать столик")
        assertThat(greeting).doesNotContain("..")
        assertThat(greeting).contains("ИИ-ассистент")
    }

    @Test
    fun greeting_fallsBackToDefaultGoal() {
        val greeting = outgoingGreetingTemplate("Мария", "  ")
        assertThat(greeting).contains("уточнить детали")
    }

    @Test
    fun humanLabels_hideSnakeCase() {
        assertThat(ttsHumanLabel("ru_irina_medium")).doesNotContain("_")
        assertThat(sttHumanLabel("gigaam-v4-ctc-int8")).contains("GigaAM")
        assertThat(ttsHumanLabel("ru_irina_medium")).contains("Ирина")
    }

    @Test
    fun previewUnavailableReason_disablesVoipAndPluginWhenEngineMissing() {
        assertThat(previewUnavailableReason(CallMode.SIP_VOIP, voipAvailable = false, pluginAvailable = false, hasPhoneNumber = true))
            .contains("VoIP-звонки в этой сборке недоступны")
        assertThat(previewUnavailableReason(CallMode.PLUGIN, voipAvailable = true, pluginAvailable = false, hasPhoneNumber = true))
            .contains("Плагин-телефония")
        assertThat(previewUnavailableReason(CallMode.SIP_VOIP, voipAvailable = true, pluginAvailable = true, hasPhoneNumber = true))
            .isNull()
        assertThat(previewUnavailableReason(CallMode.SIM_SCREENING, voipAvailable = false, pluginAvailable = false, hasPhoneNumber = false))
            .contains("номер")
        assertThat(previewUnavailableReason(CallMode.SIM_SCREENING, voipAvailable = false, pluginAvailable = false, hasPhoneNumber = true))
            .isNull()
    }

    @Test
    fun callClock_isMaxOfDurationAndLastTranscriptEntry() {
        val transcript =
            listOf(
                CallTranscriptEntry("e1", "c_1", "Секретарь", SpeakerRole.OTHER, "Здравствуйте", 0, 2_500),
                CallTranscriptEntry("e2", "c_1", "Курьер", SpeakerRole.CONTACT, "Добрый день", 3_000, 7_000),
            )
        assertThat(callClockMs(session(durationMs = 2_000L), transcript)).isEqualTo(7_000L)
        assertThat(callClockMs(session(durationMs = 12_000L), transcript)).isEqualTo(12_000L)
        assertThat(transcriptTimecodeMs(7_000L, 2_000L)).isEqualTo(2_000L)
        assertThat(transcriptTimecodeMs(1_500L, 7_000L)).isEqualTo(1_500L)
    }

    @Test
    fun statusChip_isSingleRussianLabel() {
        assertThat(callStatusLabel(session(secretary = true, mode = CallMode.SIM_SCREENING, state = CallState.RINGING)))
            .isEqualTo("Секретарь отвечает")
        assertThat(callStatusLabel(session(mode = CallMode.SIM_SCREENING, state = CallState.ACTIVE_USER)))
            .contains("Суфлёр")
        assertThat(callStatusLabel(session())).isEqualTo("Агент отвечает")
        assertThat(CallState.ENDED.label).isEqualTo("Завершён")
        assertThat(CallAction.ANSWER.label).isEqualTo("Ответить")
    }

    @Test
    fun screeningLabels_areHumanReadable() {
        assertThat(screeningRuleLabel("busy_auto_answer")).isEqualTo("Режим «Занят»")
        assertThat(screeningRuleLabel(null)).isNull()
        val decision = ScreeningDecision("c_1", CallAction.ANSWER, "Агент принял звонок", "busy_auto_answer")
        assertThat(screeningSummary(decision)).contains("Ответить")
        assertThat(screeningSummary(decision)).doesNotContain("ANSWER")
    }

    @Test
    fun lookupWithTimeout_returnsValueWhenFast() {
        assertThat(lookupWithTimeout(1_000L, "fallback") { "fast" }).isEqualTo("fast")
    }

    @Test
    fun lookupWithTimeout_returnsFallbackWhenSlow() {
        val start = System.nanoTime()
        val result = lookupWithTimeout(80L, "fallback") {
            Thread.sleep(600L)
            "slow"
        }
        val elapsedMs = (System.nanoTime() - start) / 1_000_000
        assertThat(result).isEqualTo("fallback")
        assertThat(elapsedMs).isLessThan(500L)
    }
}
