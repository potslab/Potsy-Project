package com.potslab.potsy.prod.audio

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.prod.FakeConfigStore
import com.potslab.potsy.prod.FakeLlmProvider
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SessionSummaryGeneratorTest {

    private val clock = FixedClockProvider(1_700_000_000_000L)

    private fun configStore(): FakeConfigStore =
        FakeConfigStore(
            backgroundConfig = LlmProviderConfig(baseUrl = "https://api.example.com/v1", model = "gpt-4o-mini"),
        )

    private val summaryJson =
        """{"title":"Запуск релиза","summary":"Обсудили запуск в пятницу и подготовку заметок.","bullets":["Релиз в пятницу","Нужно подготовить заметки"],"action_items":["Подготовить релиз"]}"""

    private val stickersJson =
        """{"stickers":[
            {"type":"TASK","title":"Подготовить релиз","subtitle":"до пятницы","confidence":0.82,"source_quote":"надо подготовить релиз","task":{"due_at":null,"priority":"high"}},
            {"type":"QUOTE","title":"Цитата дня","subtitle":"","confidence":0.6,"source_quote":"релиз в пятницу","quote":{"text":"Релиз в пятницу","author":null,"context":null}},
            {"type":"NOTE_IDEA","title":"Слишком неуверенно","subtitle":"","confidence":0.2}
        ]}"""

    @Test
    fun `valid json produces summary and filtered stickers`() = runTest {
        val llm = FakeLlmProvider()
        val clock = clock
        val store = configStore()
        llm.enqueue(LlmStreamEvent.Done(summaryJson))
        llm.enqueue(LlmStreamEvent.Done(stickersJson))
        val generator = SessionSummaryGenerator(llm, store, clock)

        val result = generator.generate("rec_42", "Вы: обсудили релиз в пятницу, надо подготовить релиз.")

        assertThat(result).isInstanceOf(SummaryResult.Success::class.java)
        val success = result as SummaryResult.Success
        assertThat(success.summary.title).isEqualTo("Запуск релиза")
        assertThat(success.summary.bullets).containsExactly("Релиз в пятницу", "Нужно подготовить заметки")
        assertThat(success.summary.actionItems).containsExactly("Подготовить релиз")
        assertThat(success.summary.generatedAt).isEqualTo(clock.nowMillis())

        // confidence < 0.5 отфильтрован.
        assertThat(success.stickers).hasSize(2)
        val task = success.stickers.first { it.type == StickerType.TASK }
        assertThat(task.title).isEqualTo("Подготовить релиз")
        assertThat(task.status).isEqualTo(StickerStatus.PENDING)
        assertThat(task.recordingId).isEqualTo("rec_42")
        assertThat(task.confidence).isWithin(1e-4f).of(0.82f)
        assertThat(task.task?.priority).isEqualTo("high")
        assertThat(task.sourceQuote).isEqualTo("надо подготовить релиз")
        assertThat(task.draft.title).isEqualTo("Подготовить релиз")
        val quote = success.stickers.first { it.type == StickerType.QUOTE }
        assertThat(quote.quote?.text).isEqualTo("Релиз в пятницу")

        // Фоновая модель (docs/04 §2.3–2.6), строгий JSON — 2 запроса.
        assertThat(llm.requests).hasSize(2)
        assertThat(llm.requests[0].config.model).isEqualTo("gpt-4o-mini")
        assertThat(llm.requests[0].tools).isEmpty()
        assertThat(llm.requests[0].messages.first().role.name).isEqualTo("SYSTEM")
        assertThat(llm.requests[0].messages.last().text).contains("Стенограмма")
    }

    @Test
    fun `invalid json is retried once with fix instruction`() = runTest {
        val llm = FakeLlmProvider()
        val store = configStore()
        llm.enqueue(LlmStreamEvent.Done("Не JSON вообще"))
        llm.enqueue(LlmStreamEvent.Done("```json\n$summaryJson\n```"))
        llm.enqueue(LlmStreamEvent.Done(stickersJson))
        val generator = SessionSummaryGenerator(llm, store, clock)

        val result = generator.generate("rec_1", "Вы: привет")

        assertThat(result).isInstanceOf(SummaryResult.Success::class.java)
        assertThat(llm.requests).hasSize(3)
        val retryMessages = llm.requests[1].messages
        assertThat(retryMessages.last().text).contains("JSON")
        assertThat(retryMessages.any { it.text == "Не JSON вообще" }).isTrue()
    }

    @Test
    fun `invalid json twice yields unavailable without garbage stickers`() = runTest {
        val llm = FakeLlmProvider()
        val store = configStore()
        llm.enqueue(LlmStreamEvent.Done("{}"))
        llm.enqueue(LlmStreamEvent.Done("""{"title":"","summary":"","bullets":[],"action_items":[]}"""))
        val generator = SessionSummaryGenerator(llm, store, clock)

        val result = generator.generate("rec_1", "Вы: привет")

        assertThat(result).isInstanceOf(SummaryResult.Unavailable::class.java)
        assertThat((result as SummaryResult.Unavailable).reason).isEqualTo(SessionSummaryGenerator.REASON_MODEL)
        assertThat(llm.requests).hasSize(2)
    }

    @Test
    fun `model error yields unavailable`() = runTest {
        val llm = FakeLlmProvider()
        val store = configStore()
        llm.enqueue(LlmStreamEvent.Error("Air-Gap: локальная модель недоступна"))
        val generator = SessionSummaryGenerator(llm, store, clock)

        val result = generator.generate("rec_1", "Вы: привет")

        assertThat(result).isInstanceOf(SummaryResult.Unavailable::class.java)
    }

    @Test
    fun `model timeout yields unavailable`() = runTest {
        val llm = FakeLlmProvider()
        val store = configStore()
        llm.enqueueFlow { awaitCancellation() }
        val generator = SessionSummaryGenerator(llm, store, clock, timeoutMs = 100)

        val result = generator.generate("rec_1", "Вы: привет")

        assertThat(result).isInstanceOf(SummaryResult.Unavailable::class.java)
        assertThat((result as SummaryResult.Unavailable).reason).isEqualTo(SessionSummaryGenerator.REASON_MODEL)
    }

    @Test
    fun `empty transcript skips model`() = runTest {
        val llm = FakeLlmProvider()
        val generator = SessionSummaryGenerator(llm, configStore(), clock)

        val result = generator.generate("rec_1", "   ")

        assertThat(result).isInstanceOf(SummaryResult.Unavailable::class.java)
        assertThat((result as SummaryResult.Unavailable).reason).isEqualTo(SessionSummaryGenerator.REASON_EMPTY)
        assertThat(llm.requests).isEmpty()
    }

    @Test
    fun `failed stickers request still returns summary`() = runTest {
        val llm = FakeLlmProvider()
        val store = configStore()
        llm.enqueue(LlmStreamEvent.Done(summaryJson))
        llm.enqueue(LlmStreamEvent.Error("ошибка"))
        llm.enqueue(LlmStreamEvent.Error("ошибка"))
        val generator = SessionSummaryGenerator(llm, store, clock)

        val result = generator.generate("rec_1", "Вы: релиз в пятницу")

        assertThat(result).isInstanceOf(SummaryResult.Success::class.java)
        assertThat((result as SummaryResult.Success).stickers).isEmpty()
    }
}
