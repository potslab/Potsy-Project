package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.StickerType
import org.junit.Test

class SecretaryControllerTest {

    private val settings =
        SecretarySettings(
            busyAutoAnswerEnabled = true,
            greetingTemplate = "Здравствуйте! Я ассистент Алексея. Чем могу помочь?",
            maxDurationSec = 120,
        )
    private val controller = SecretaryController(settings)

    @Test
    fun `greeting is the first line of scenario`() {
        val first = controller.start("call_in_1")
        assertThat(first.text).contains("Я ассистент Алексея")
        assertThat(first.text).contains("как к вам обращаться")
        assertThat(first.state.step).isEqualTo(SecretaryStep.ASK_NAME)
    }

    @Test
    fun `scenario collects caller name and purpose then finishes`() {
        val started = controller.start("call_in_1")
        val name = controller.onCallerSpeech(started.state, "Игорь")
        assertThat(name.state.callerName).isEqualTo("Игорь")
        assertThat(name.state.step).isEqualTo(SecretaryStep.ASK_PURPOSE)

        val purpose = controller.onCallerSpeech(name.state, "Доставка из ресторана, уточняю время")
        assertThat(purpose.state.purpose).contains("Доставка")
        assertThat(purpose.state.step).isEqualTo(SecretaryStep.CONFIRM)

        val done = controller.onCallerSpeech(purpose.state, "Да, верно")
        assertThat(done.done).isTrue()
        assertThat(done.state.step).isEqualTo(SecretaryStep.DONE)
        assertThat(done.text).contains("Игорь")

        val summary = controller.buildSummary(done.state, "+7 (926) 000-11-22")
        assertThat(summary).contains("Игорь")
        assertThat(summary).contains("Доставка")
        assertThat(summary).contains("+7 (926) 000-11-22")
    }

    @Test
    fun `negative confirmation returns to purpose question`() {
        val started = controller.start("call_in_2")
        val name = controller.onCallerSpeech(started.state, "Курьер")
        val purpose = controller.onCallerSpeech(name.state, "Доставка")
        val retry = controller.onCallerSpeech(purpose.state, "Нет, уточню время")
        assertThat(retry.state.step).isEqualTo(SecretaryStep.ASK_PURPOSE)
        assertThat(retry.done).isFalse()
    }

    @Test
    fun `duration limit is derived from maxDurationSec`() {
        assertThat(controller.isOverLimit(119_999)).isFalse()
        assertThat(controller.isOverLimit(120_000)).isTrue()
    }

    @Test
    fun `stickers include callback task contact and promise`() {
        val call =
            CallSession(
                id = "call_in_courier",
                party = CallParty("Курьер Игорь", "+7 (926) 000-11-22"),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.ENDED,
            )
        val stickers = controller.buildStickers(call, "Курьер Игорь", "Доставка 18:00–20:00", nowMs = 1_000L)
        assertThat(stickers.map { it.type })
            .containsExactly(StickerType.CALL_DRAFT, StickerType.TASK, StickerType.CONTACT, StickerType.PROMISE)
        val callback = stickers.first { it.type == StickerType.CALL_DRAFT }
        assertThat(callback.title).isEqualTo("Перезвонить: Курьер Игорь")
        assertThat(callback.callDraft?.phoneNumber).isEqualTo("+7 (926) 000-11-22")
        assertThat(callback.callDraft?.goal).contains("Доставка")
        assertThat(callback.contactPhone).isEqualTo("+7 (926) 000-11-22")
        assertThat(stickers.all { it.createdAt == 1_000L }).isTrue()
    }

    @Test
    fun `callback sticker without phone omits contact sticker`() {
        val call =
            CallSession(
                id = "call_in_hidden",
                party = CallParty("Неизвестный номер", null),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.ENDED,
            )
        val stickers = controller.buildStickers(call, "Неизвестный", "Уточнить цену", nowMs = 5L)
        assertThat(stickers.map { it.type }).containsExactly(StickerType.CALL_DRAFT, StickerType.TASK, StickerType.PROMISE)
        val callback = controller.buildCallbackSticker(call, nowMs = 5L)
        assertThat(callback.callDraft?.goal).contains("Перезвонить")
        assertThat(callback.subtitle).contains("SIM")
    }
}
