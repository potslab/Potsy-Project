package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TurnStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test

class DefaultAgentOrchestratorTest {

    private val clock = FixedClockProvider(1_000_000L)
    private val dispatchers = UnconfinedDispatchers()

    private lateinit var settings: FakeSettingsRepository
    private lateinit var llm: FakeLlmProvider
    private lateinit var tools: FakeDeviceTools
    private lateinit var telephony: FakeTelephonyGateway
    private lateinit var repo: FakeAgentRepository
    private lateinit var configStore: FakeConfigStore
    private lateinit var pulse: ProdPulseRepository
    private lateinit var orchestrator: DefaultAgentOrchestrator

    @Before
    fun setUp() {
        settings = FakeSettingsRepository(
            permissions = ProdSeed.defaultPermissions + (ToolCategory.VAULT to PermissionLevel.AUTO_READ),
        )
        llm = FakeLlmProvider()
        tools = FakeDeviceTools()
        telephony = FakeTelephonyGateway()
        repo = FakeAgentRepository(clock)
        configStore = FakeConfigStore()
        pulse = ProdPulseRepository(clock, dispatchers)
        orchestrator = newOrchestrator()
    }

    private fun newOrchestrator(
        settingsRepo: FakeSettingsRepository = settings,
        llmProvider: FakeLlmProvider = llm,
        deviceTools: FakeDeviceTools = tools,
        gateway: FakeTelephonyGateway = telephony,
        agentRepo: FakeAgentRepository = repo,
    ): DefaultAgentOrchestrator =
        DefaultAgentOrchestrator(
            llm = llmProvider,
            tools = deviceTools,
            permissions = PermissionResolver(),
            settings = settingsRepo,
            agentRepository = agentRepo,
            telephony = gateway,
            pulseRepository = pulse,
            configStore = configStore,
            clock = clock,
            dispatchers = dispatchers,
        )

    private fun taskToolOutput(): ToolExecutionResult =
        ToolExecutionResult(
            ok = true,
            outputJson =
                """{"created":true,"title":"Проверить почту","subtitle":"приоритет: normal","taskId":"task_1","stickerId":"stk_1","ts":1000000,"priority":"normal","notePath":"Tasks/Проверить почту.md"}""",
            summary = "Создана задача: Проверить почту",
        )

    @Test
    fun `streams tokens and Done with source and persists assistant message and turn`() = runBlocking {
        llm.enqueue(
            LlmStreamEvent.Token("При"),
            LlmStreamEvent.Token("вет"),
            LlmStreamEvent.Done("Привет", AgentSource.CLOUD, 12),
        )

        val events = orchestrator.send("Привет").toList()

        assertThat(events.filterIsInstance<AgentEvent.Delta>().map { it.text }).containsExactly("При", "вет").inOrder()
        val done = events.filterIsInstance<AgentEvent.Done>().single()
        assertThat(done.fullText).isEqualTo("Привет")
        assertThat(done.source).isEqualTo(AgentSource.CLOUD)
        assertThat(llm.requests).hasSize(1)
        val request = llm.requests.single()
        assertThat(request.messages.first().role).isEqualTo(ChatRole.SYSTEM)
        assertThat(request.messages.last().role).isEqualTo(ChatRole.USER)
        assertThat(request.tools.map { it.name }).contains("vault_search")
        assertThat(repo.messages.value.map { it.role }).containsExactly(ChatRole.USER, ChatRole.ASSISTANT)
        val assistant = repo.messages.value.last()
        assertThat(assistant.text).isEqualTo("Привет")
        assertThat(assistant.source).isEqualTo(AgentSource.CLOUD)
        assertThat(repo.turns.value.last().status).isEqualTo(TurnStatus.DONE)
    }

    @Test
    fun `tool call executes auto read tool and continues to final answer`() = runBlocking {
        tools.handler = { name, _ ->
            if (name == "vault_search") {
                ToolExecutionResult(
                    true,
                    """{"hits":[{"path":"Meetings/2026-12-21-restaurant.md","title":"Пряный","score":0.9,"snippet":"столик","source":"vault"}]}""",
                    "Найдено заметок: 1",
                )
            } else {
                tools.defaultResult
            }
        }
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_1", "vault_search", """{"query":"столик"}"""),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(
            LlmStreamEvent.Token("Нашёл заметку"),
            LlmStreamEvent.Done("Нашёл заметку", AgentSource.LOCAL),
        )

        val events = orchestrator.send("Что по столику?").toList()

        val started = events.filterIsInstance<AgentEvent.ToolStarted>().single()
        assertThat(started.name).isEqualTo("vault_search")
        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(finished.status).isEqualTo(ToolCallStatus.SUCCEEDED)
        assertThat(finished.resultPreview).contains("Найдено заметок")
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
        assertThat(tools.executed).hasSize(1)
        assertThat(tools.executed.single().first).isEqualTo("vault_search")
        assertThat(tools.executed.single().second["query"]).isEqualTo("столик")
        // Второй запрос к LLM содержит assistant с tool_calls и TOOL-результат с тем же id.
        assertThat(llm.requests).hasSize(2)
        val second = llm.requests[1].messages
        val assistant = second.last { it.role == ChatRole.ASSISTANT }
        assertThat(assistant.toolCalls.single().id).isEqualTo("call_1")
        val toolMessage = second.last { it.role == ChatRole.TOOL }
        assertThat(toolMessage.toolCallId).isEqualTo("call_1")
        assertThat(toolMessage.text).contains("Meetings/2026-12-21-restaurant.md")
        assertThat(repo.traces.value.single().status).isEqualTo(ToolCallStatus.SUCCEEDED)
    }

    @Test
    fun `ask tool pauses awaiting confirmation and confirmTool executes it`() = runBlocking {
        tools.handler = { name, _ ->
            if (name == "tasks_create") taskToolOutput() else tools.defaultResult
        }
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_task", "tasks_create", """{"title":"Проверить почту","due":"2026-12-23T10:00:00+03:00"}"""),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(
            LlmStreamEvent.Token("Задача создана"),
            LlmStreamEvent.Done("Задача создана", AgentSource.LOCAL),
        )

        val first = orchestrator.send("Создай задачу: проверить почту завтра").toList()

        val pendingFinished = first.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(pendingFinished.status).isEqualTo(ToolCallStatus.AWAITING_CONFIRMATION)
        val pending = pendingFinished.pendingConfirmation!!
        assertThat(pending.toolName).isEqualTo("tasks_create")
        assertThat(first.filterIsInstance<AgentEvent.Done>()).isEmpty()
        assertThat(tools.executed).isEmpty()
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.AWAITING_CONFIRMATION)

        val second = orchestrator.confirmTool(pending.toolCallId).toList()

        assertThat(tools.executed).hasSize(1)
        assertThat(tools.executed.single().first).isEqualTo("tasks_create")
        assertThat(second.filterIsInstance<AgentEvent.ToolFinished>().single().status)
            .isEqualTo(ToolCallStatus.SUCCEEDED)
        assertThat(second.filterIsInstance<AgentEvent.StickerProposal>().single().sticker.type)
            .isEqualTo(StickerType.TASK)
        assertThat(second.last()).isInstanceOf(AgentEvent.Done::class.java)
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.DONE)
    }

    @Test
    fun `denied by OFF permission tool is not executed`() = runBlocking {
        settings.setPermission(ToolCategory.TASKS, PermissionLevel.OFF)
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_task", "tasks_create", """{"title":"Задача"}"""),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(
            LlmStreamEvent.Token("Не могу"),
            LlmStreamEvent.Done("Не могу", AgentSource.LOCAL),
        )

        val events = orchestrator.send("Создай задачу").toList()

        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(finished.status).isEqualTo(ToolCallStatus.DENIED)
        assertThat(tools.executed).isEmpty()
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
        // Модель получила TOOL-сообщение об отказе и продолжила.
        val toolMessage = llm.requests[1].messages.last { it.role == ChatRole.TOOL }
        assertThat(toolMessage.text).contains("denied")
    }

    @Test
    fun `phone prepare call always asks even when category set to auto and emits preview`() = runBlocking {
        settings = FakeSettingsRepository(
            permissions = ProdSeed.defaultPermissions + (ToolCategory.TELEPHONY to PermissionLevel.AUTO),
        )
        orchestrator = newOrchestrator(settingsRepo = settings)
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest(
                "call_phone",
                "phone_prepare_call",
                """{"contact":"Ресторан «Пряный»","phone":"+7 (495) 120-20-20","goal":"Забронировать столик на двоих на 20:00","at":"2026-12-23T20:00:00+03:00","maxDurationSec":180}""",
            ),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )

        val events = orchestrator.send("Закажи столик в Пряном на 20:00").toList()

        assertThat(tools.executed).isEmpty()
        val pending = events.filterIsInstance<AgentEvent.ToolFinished>().single().pendingConfirmation!!
        assertThat(pending.toolName).isEqualTo("phone_prepare_call")
        val preview = events.filterIsInstance<AgentEvent.CallPreview>().single()
        assertThat(preview.confirmationId).isEqualTo(pending.toolCallId)
        assertThat(preview.draft.contactName).contains("Пряный")
        assertThat(preview.draft.phoneNumber).isEqualTo("+7 (495) 120-20-20")
        assertThat(preview.draft.goal).contains("Забронировать")
        assertThat(events.filterIsInstance<AgentEvent.StickerProposal>().single().sticker.type)
            .isEqualTo(StickerType.CALL_DRAFT)
    }

    @Test
    fun `confirmTool for phone calls telephony prepare and confirm then continues`() = runBlocking {
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest(
                "call_phone",
                "phone_prepare_call",
                """{"contact":"Пряный","phone":"+7 495 120-20-20","goal":"Бронь на 20:00"}""",
            ),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(
            LlmStreamEvent.Token("Звонок подтверждён"),
            LlmStreamEvent.Done("Звонок подтверждён", AgentSource.LOCAL),
        )
        val first = orchestrator.send("Закажи столик").toList()
        val confirmationId = first.filterIsInstance<AgentEvent.CallPreview>().single().confirmationId

        val second = orchestrator.confirmTool(confirmationId).toList()

        assertThat(telephony.preparedDrafts).hasSize(1)
        assertThat(telephony.preparedDrafts.single().contactName).isEqualTo("Пряный")
        assertThat(telephony.confirmedIds).hasSize(1)
        val phoneFinished = second.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(phoneFinished.name).isEqualTo("phone_confirm_call")
        assertThat(phoneFinished.status).isEqualTo(ToolCallStatus.SUCCEEDED)
        assertThat(second.last()).isInstanceOf(AgentEvent.Done::class.java)
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.DONE)
    }

    @Test
    fun `confirmTool phone error emits AgentEvent Error and marks trace failed`() = runBlocking {
        telephony.prepareError = "нет разрешения"
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest(
                "call_phone",
                "phone_prepare_call",
                """{"contact":"Пряный","phone":"+7 495 120-20-20","goal":"Бронь"}""",
            ),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        val first = orchestrator.send("Позвони").toList()
        val confirmationId = first.filterIsInstance<AgentEvent.CallPreview>().single().confirmationId

        val second = orchestrator.confirmTool(confirmationId).toList()

        val failed = second.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(failed.status).isEqualTo(ToolCallStatus.FAILED)
        val error = second.filterIsInstance<AgentEvent.Error>().single()
        assertThat(error.message).contains("нет разрешения")
        assertThat(telephony.confirmedIds).isEmpty()
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.ERROR)
    }

    @Test
    fun `confirmTool rechecks permission and denies when turned OFF`() = runBlocking {
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_task", "tasks_create", """{"title":"Задача"}"""),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(
            LlmStreamEvent.Token("Отменено"),
            LlmStreamEvent.Done("Отменено", AgentSource.LOCAL),
        )
        val first = orchestrator.send("Создай задачу").toList()
        val confirmationId = first.filterIsInstance<AgentEvent.ToolFinished>().single().pendingConfirmation!!.toolCallId
        settings.setPermission(ToolCategory.TASKS, PermissionLevel.OFF)

        val second = orchestrator.confirmTool(confirmationId).toList()

        val denied = second.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(denied.status).isEqualTo(ToolCallStatus.DENIED)
        assertThat(tools.executed).isEmpty()
        assertThat(repo.traces.value.single().status).isEqualTo(ToolCallStatus.DENIED)
    }

    @Test
    fun `MAX_STEPS stops the loop with explicit error`() = runBlocking {
        tools.handler = { name, _ ->
            if (name == "now") ToolExecutionResult(true, """{"date":"2026-12-22"}""", "ok") else tools.defaultResult
        }
        repeat(6) {
            llm.enqueue(
                LlmStreamEvent.ToolCallRequest("call_$it", "now", "{}"),
                LlmStreamEvent.Done("", AgentSource.LOCAL),
            )
        }

        val events = orchestrator.send("Бесконечный цикл").toList()

        val error = events.filterIsInstance<AgentEvent.Error>().single()
        assertThat(error.message).contains("лимит шагов")
        assertThat(llm.requests).hasSize(6)
        assertThat(tools.executed).hasSize(6)
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.ERROR)
    }

    @Test
    fun `cancelTurn denies pending confirmation and cancels turn`() = runBlocking {
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_task", "tasks_create", """{"title":"Задача"}"""),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        val first = orchestrator.send("Создай задачу").toList()
        val started = first.filterIsInstance<AgentEvent.ToolStarted>().single()
        val confirmationId = first.filterIsInstance<AgentEvent.ToolFinished>().single().pendingConfirmation!!.toolCallId

        orchestrator.cancelTurn(started.turnId)

        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.CANCELLED)
        assertThat(repo.traces.value.single().status).isEqualTo(ToolCallStatus.DENIED)
        val after = orchestrator.confirmTool(confirmationId).toList()
        assertThat(after.single()).isInstanceOf(AgentEvent.Error::class.java)
        assertThat(tools.executed).isEmpty()
    }

    @Test
    fun `llm error emits AgentEvent Error and persists turn error`() = runBlocking {
        llm.enqueue(LlmStreamEvent.Error("Провайдер не настроен"))

        val events = orchestrator.send("Привет").toList()

        val error = events.filterIsInstance<AgentEvent.Error>().single()
        assertThat(error.message).isEqualTo("Провайдер не настроен")
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.ERROR)
        assertThat(repo.messages.value.none { it.role == ChatRole.ASSISTANT }).isTrue()
    }

    @Test
    fun `llm timeout emits explicit error`() = runTest {
        configStore.mainConfig = configStore.mainConfig.copy(timeoutSec = 5)
        val orchestrator = newOrchestrator()
        llm.enqueueFlow {
            flow {
                emit(LlmStreamEvent.Token("част"))
                delay(60_000)
            }
        }

        val events = orchestrator.send("Медленный ответ").toList()

        assertThat(events.filterIsInstance<AgentEvent.Delta>().map { it.text }).containsExactly("част")
        val error = events.filterIsInstance<AgentEvent.Error>().single()
        assertThat(error.message).contains("Таймаут")
    }

    @Test
    fun `cancelTurn cancels an active llm stream`() = runBlocking {
        val started = CompletableDeferred<String>()
        llm.enqueueFlow {
            flow {
                emit(LlmStreamEvent.Token("думаю"))
                started.complete("ok")
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val events = mutableListOf<AgentEvent>()
        val job =
            launch {
                orchestrator.send("Долгий запрос").collect { event ->
                    events += event
                }
            }
        started.await()
        val turnId = events.filterIsInstance<AgentEvent.Delta>().first().turnId
        orchestrator.cancelTurn(turnId)
        job.join()
        assertThat(repo.turns.value.single().status).isEqualTo(TurnStatus.CANCELLED)
    }

    @Test
    fun `askAbout injects recording context and emits artifact`() = runBlocking {
        llm.enqueue(
            LlmStreamEvent.Token("Итог записи"),
            LlmStreamEvent.Done("Итог записи", AgentSource.LOCAL),
        )

        val events = orchestrator.askAbout("rec_1").toList()

        val artifact = events.filterIsInstance<AgentEvent.Artifact>().single()
        assertThat(artifact.card.title).contains("Саммари")
        assertThat(llm.requests.single().messages.first().text).contains("Контекст записи")
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
        assertThat(repo.artifacts.value).hasSize(1)
    }

    @Test
    fun `activeProfile reflects air gap from privacy and policy`() = runBlocking {
        assertThat(orchestrator.activeProfile()).isEqualTo(RoutingProfile.HYBRID)
        settings.setRoutingPolicy(settings.routingPolicy.value.copy(profile = RoutingProfile.CLOUD_LOCAL))
        assertThat(orchestrator.activeProfile()).isEqualTo(RoutingProfile.CLOUD_LOCAL)
        settings.updatePrivacy(settings.privacy.value.copy(airGap = true))
        assertThat(orchestrator.activeProfile()).isEqualTo(RoutingProfile.AIR_GAP)
    }

    @Test
    fun `previous session records are not overwritten and current message excluded from history by id`() =
        runBlocking {
            // Прошлая сессия: turn_1/turn_2 с сообщениями, ответом и трейсом.
            repo.appendUserMessage("Старое сообщение", "turn_1")
            repo.appendMessage(
                ChatMessage(
                    id = "local_turn_1",
                    role = ChatRole.ASSISTANT,
                    text = "Старый ответ",
                    timestamp = 1_000L,
                    source = AgentSource.LOCAL,
                    turnId = "turn_1",
                )
            )
            repo.upsertTrace(
                ToolTrace(
                    id = "tr_turn_1_1",
                    turnId = "turn_1",
                    name = "vault_search",
                    summary = "Найдено заметок: 1",
                    status = ToolCallStatus.SUCCEEDED,
                    startedAt = 1_000L,
                    durationMs = 10,
                    resultPreview = "Найдено заметок: 1",
                )
            )
            repo.appendUserMessage("Второе старое", "turn_2")

            llm.enqueue(
                LlmStreamEvent.Token("Новый ответ"),
                LlmStreamEvent.Done("Новый ответ", AgentSource.LOCAL),
            )
            val first = orchestrator.send("Новое сообщение").toList()
            val newTurnId = first.filterIsInstance<AgentEvent.Done>().single().turnId
            assertThat(newTurnId).startsWith("turn_")
            assertThat(newTurnId).isNotEqualTo("turn_1")
            assertThat(newTurnId).isNotEqualTo("turn_2")

            // Старые durable-записи целы: turn meta, assistant и трейс не перезаписаны.
            val oldTurn = repo.turns.value.first { it.id == "turn_1" }
            assertThat(oldTurn.userText).isEqualTo("Старое сообщение")
            assertThat(repo.turns.value.map { it.id }).containsAtLeast("turn_1", "turn_2", newTurnId)
            assertThat(repo.messages.value.first { it.id == "local_turn_1" }.text).isEqualTo("Старый ответ")
            assertThat(repo.traces.value.first { it.id == "tr_turn_1_1" }.turnId).isEqualTo("turn_1")
            assertThat(repo.messages.value.first { it.text == "Новое сообщение" }.turnId).isEqualTo(newTurnId)

            // Второй send: история содержит прошлые сообщения и первый ход ровно по одному разу,
            // текущее сообщение не дублируется.
            llm.enqueue(
                LlmStreamEvent.Token("Ответ два"),
                LlmStreamEvent.Done("Ответ два", AgentSource.LOCAL),
            )
            orchestrator.send("Второе новое").toList()
            assertThat(llm.requests).hasSize(2)
            val history = llm.requests[1].messages.filter { it.role != ChatRole.SYSTEM }
            val texts = history.map { it.text }
            assertThat(texts.count { it == "Старое сообщение" }).isEqualTo(1)
            assertThat(texts.count { it == "Старый ответ" }).isEqualTo(1)
            assertThat(texts.count { it == "Новое сообщение" }).isEqualTo(1)
            assertThat(texts.count { it == "Новый ответ" }).isEqualTo(1)
            assertThat(texts.count { it == "Второе новое" }).isEqualTo(1)
            assertThat(history.last().text).isEqualTo("Второе новое")
            assertThat(repo.messages.value.count { it.text == "Второе новое" }).isEqualTo(1)
            assertThat(repo.turns.value).hasSize(4)
        }

    @Test
    fun `tool call limits are enforced per step and per turn`() = runBlocking {
        tools.handler = { name, _ ->
            if (name == "now") ToolExecutionResult(true, """{"date":"2026-12-22"}""", "ok") else tools.defaultResult
        }
        val calls =
            (0 until 7).map { index -> LlmStreamEvent.ToolCallRequest("call_$index", "now", "{}") } +
                LlmStreamEvent.Done("", AgentSource.LOCAL)
        llm.enqueue(*calls.toTypedArray())
        llm.enqueue(LlmStreamEvent.Token("Готово"), LlmStreamEvent.Done("Готово", AgentSource.LOCAL))

        val events = orchestrator.send("Много вызовов").toList()

        assertThat(tools.executed).hasSize(5)
        val finished = events.filterIsInstance<AgentEvent.ToolFinished>()
        assertThat(finished.filter { it.status == ToolCallStatus.FAILED }.map { it.resultPreview })
            .containsExactly(
                "Превышен лимит вызовов инструментов (limit)",
                "Превышен лимит вызовов инструментов (limit)",
            )
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
    }

    @Test
    fun `per turn tool call limit caps execution at twenty`() = runBlocking {
        tools.handler = { name, _ ->
            if (name == "now") ToolExecutionResult(true, """{"date":"2026-12-22"}""", "ok") else tools.defaultResult
        }
        // 4 шага по 5 вызовов = 20, затем 3 лишних на 5-м шаге, затем финальный ответ.
        repeat(4) { step ->
            val events =
                (0 until 5).map { index -> LlmStreamEvent.ToolCallRequest("c_${step}_$index", "now", "{}") } +
                    LlmStreamEvent.Done("", AgentSource.LOCAL)
            llm.enqueue(*events.toTypedArray())
        }
        val extra =
            (0 until 3).map { index -> LlmStreamEvent.ToolCallRequest("c_extra_$index", "now", "{}") } +
                LlmStreamEvent.Done("", AgentSource.LOCAL)
        llm.enqueue(*extra.toTypedArray())
        llm.enqueue(LlmStreamEvent.Token("Конец"), LlmStreamEvent.Done("Конец", AgentSource.LOCAL))

        val events = orchestrator.send("Лимит на ход").toList()

        assertThat(tools.executed).hasSize(20)
        val limited =
            events
                .filterIsInstance<AgentEvent.ToolFinished>()
                .filter { it.status == ToolCallStatus.FAILED && it.resultPreview.contains("limit") }
        assertThat(limited).hasSize(3)
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
    }

    @Test
    fun `web search in air gap is denied without confirmation`() = runBlocking {
        settings.setPermission(ToolCategory.WEB, PermissionLevel.ASK)
        settings.updatePrivacy(settings.privacy.value.copy(airGap = true))
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_web", "web_search", """{"query":"новости"}"""),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(LlmStreamEvent.Token("Запрещено"), LlmStreamEvent.Done("Запрещено", AgentSource.LOCAL))

        val events = orchestrator.send("Поищи в интернете").toList()

        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(finished.status).isEqualTo(ToolCallStatus.DENIED)
        assertThat(finished.resultPreview).contains("Air-Gap")
        assertThat(finished.pendingConfirmation).isNull()
        assertThat(tools.executed).isEmpty()
        val toolMessage = llm.requests[1].messages.last { it.role == ChatRole.TOOL }
        assertThat(toolMessage.text).contains("blocked_by_air_gap")
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
    }

    @Test
    fun `tool timeout marks trace failed and loop continues`() = runTest {
        tools.handler = { _, _ ->
            delay(31_000)
            tools.defaultResult
        }
        llm.enqueue(
            LlmStreamEvent.ToolCallRequest("call_now", "now", "{}"),
            LlmStreamEvent.Done("", AgentSource.LOCAL),
        )
        llm.enqueue(LlmStreamEvent.Token("Не успел"), LlmStreamEvent.Done("Не успел", AgentSource.LOCAL))

        val events = orchestrator.send("Который час?").toList()

        val finished = events.filterIsInstance<AgentEvent.ToolFinished>().single()
        assertThat(finished.status).isEqualTo(ToolCallStatus.FAILED)
        assertThat(finished.resultPreview).contains("Таймаут")
        assertThat(events.last()).isInstanceOf(AgentEvent.Done::class.java)
    }
}
