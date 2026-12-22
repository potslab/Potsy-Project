package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.ArtifactType
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.ChatToolCall
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.PendingConfirmation
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.RecordingDetail
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerDraft
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TaskItem
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TurnStatus
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Prod-оркестратор агента: ReAct-цикл поверх OpenAI-compatible LLM с tool calling,
 * подтверждениями ASK-инструментов, трейсами и сохранением истории в [AgentRepository].
 */
class DefaultAgentOrchestrator(
    private val llm: LlmProvider,
    private val tools: DeviceTools,
    private val permissions: PermissionResolver,
    private val settings: SettingsRepository,
    private val agentRepository: AgentRepository,
    private val telephony: TelephonyGateway,
    private val pulseRepository: PulseRepository,
    private val configStore: AiProviderConfigStore,
    private val clock: ClockProvider,
    dispatchers: DispatcherProvider = AppDispatchers,
) : AgentOrchestrator {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val turnCounter = AtomicInteger(0)
    private val traceCounter = AtomicInteger(0)
    private val sequence = AtomicInteger(0)

    private val pendingConfirmations = ConcurrentHashMap<String, PendingInvocation>()
    private val confirmationAliases = ConcurrentHashMap<String, String>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeSessions = ConcurrentHashMap<String, TurnSession>()
    private val cancelledTurns = ConcurrentHashMap.newKeySet<String>()

    override fun send(text: String, chips: List<ContextChip>): Flow<AgentEvent> =
        flow {
            val clean = text.trim()
            if (clean.isEmpty()) {
                emit(AgentEvent.Error("turn_empty", "Пустое сообщение"))
                return@flow
            }
            val turnId = nextTurnId()
            val job = currentCoroutineContext()[Job]
            val session =
                TurnSession(
                    turnId = turnId,
                    userText = clean,
                    messages = mutableListOf(),
                    startedAt = clock.nowMillis(),
                )
            if (job != null) activeJobs[turnId] = job
            activeSessions[turnId] = session
            try {
                val userMessage = agentRepository.appendUserMessage(clean, turnId)
                val messages = mutableListOf<ChatMessage>()
                messages += systemMessage(turnId, clean, chips)
                messages += historyFor(excludeMessageId = userMessage.id)
                messages +=
                    userMessage.copy(
                        role = ChatRole.USER,
                        text = clean,
                        toolCalls = emptyList(),
                        toolCallId = null,
                        isStreaming = false,
                    )
                session.messages.addAll(messages)
                persistTurn(session, TurnStatus.RUNNING)
                safeRun(session)
            } finally {
                if (job != null && activeJobs[turnId] === job) activeJobs.remove(turnId)
                if (activeSessions[turnId] === session) activeSessions.remove(turnId)
            }
        }

    override fun confirmTool(callId: String): Flow<AgentEvent> =
        flow {
            val key = confirmationAliases.remove(callId) ?: callId
            val pending = pendingConfirmations.remove(key)
            if (pending == null) {
                emit(AgentEvent.Error("turn_confirm_$callId", "Подтверждение не найдено или истекло: $callId"))
                return@flow
            }
            confirmationAliases.entries.removeAll { it.value == key }
            val session = pending.session
            val job = currentCoroutineContext()[Job]
            if (job != null) activeJobs[session.turnId] = job
            activeSessions[session.turnId] = session
            try {
                if (session.turnId in cancelledTurns) {
                    finishToolTrace(
                        session = session,
                        trace = pending.trace(),
                        status = ToolCallStatus.DENIED,
                        durationMs = 0,
                        resultPreview = "Отменено пользователем",
                    )
                    persistTurn(session, TurnStatus.CANCELLED)
                    return@flow
                }
                val permission = permissions.resolve(pending.definition, settings.permissions.value)
                if (permission == PermissionLevel.OFF) {
                    finishToolTrace(
                        session = session,
                        trace = pending.trace(),
                        status = ToolCallStatus.DENIED,
                        durationMs = 0,
                        resultPreview = "Запрещено настройками: ${pending.definition.category.label}",
                    )
                    session.messages +=
                        toolMessage(
                            session,
                            pending.call,
                            buildJsonObject {
                                put("error", "denied")
                                put("message", "Инструмент запрещён настройками")
                            }.toString(),
                        )
                    persistTurn(session, TurnStatus.RUNNING)
                    safeRun(session)
                    return@flow
                }
                if (pending.call.name == "phone_prepare_call") {
                    confirmPhoneCall(session, pending)
                    return@flow
                }
                executeConfirmedTool(session, pending)
                safeRun(session)
            } finally {
                if (job != null && activeJobs[session.turnId] === job) activeJobs.remove(session.turnId)
                if (activeSessions[session.turnId] === session) activeSessions.remove(session.turnId)
            }
        }

    override fun cancelTurn(turnId: String) {
        cancelledTurns.add(turnId)
        activeJobs.remove(turnId)?.cancel()
        val session = activeSessions[turnId]
        val pendingForTurn =
            pendingConfirmations.entries
                .filter { it.value.session.turnId == turnId }
                .map { it.key }
        val removed = pendingForTurn.mapNotNull { key -> pendingConfirmations.remove(key)?.also { confirmationAliases.entries.removeAll { e -> e.value == key } } }
        val affectedSessions = (listOfNotNull(session) + removed.map { it.session }).distinctBy { System.identityHashCode(it) }
        scope.launch {
            removed.forEach { pending ->
                val denied =
                    pending.trace().copy(
                        status = ToolCallStatus.DENIED,
                        summary = "Отменено пользователем",
                        resultPreview = "Отменено пользователем",
                    )
                pending.session.replaceTrace(denied)
                agentRepository.upsertTrace(denied)
            }
            affectedSessions.forEach { s ->
                val sessionWithDenied = s
                sessionWithDenied.traces.replaceAll { trace ->
                    if (trace.status == ToolCallStatus.RUNNING || trace.status == ToolCallStatus.AWAITING_CONFIRMATION) {
                        trace.copy(status = ToolCallStatus.DENIED, resultPreview = "Отменено пользователем")
                    } else {
                        trace
                    }
                }
                persistTurn(sessionWithDenied, TurnStatus.CANCELLED)
            }
        }
    }

    override fun askAbout(recordingId: String): Flow<AgentEvent> =
        flow {
            val detail =
                when (val res = pulseRepository.detail(recordingId)) {
                    is AppResult.Success -> res.value
                    is AppResult.Error -> {
                        emit(AgentEvent.Error("turn_ask_$recordingId", res.message))
                        return@flow
                    }
                }
            val turnId = "turn_ask_${clock.nowMillis()}_${turnCounter.incrementAndGet()}"
            val job = currentCoroutineContext()[Job]
            val artifact =
                ArtifactCard(
                    id = "art_${turnId}_summary",
                    type = ArtifactType.MARKDOWN,
                    title = "Саммари: ${detail.session.title}",
                    subtitle = "Источник • ${detail.session.source.name}",
                    markdown = buildRecordingSummary(detail),
                    createdAt = clock.nowMillis(),
                )
            val contextText =
                buildString {
                    appendLine("Контекст записи «${detail.session.title}» (${detail.session.source.name}):")
                    appendLine(detail.summary.summary)
                    if (detail.summary.bullets.isNotEmpty()) {
                        appendLine("Тезисы:")
                        detail.summary.bullets.forEach { appendLine("- $it") }
                    }
                    if (detail.segments.isNotEmpty()) {
                        appendLine("Фрагменты транскрипта:")
                        detail.segments.take(20).forEach { segment ->
                            appendLine("${segment.speaker.name}: ${segment.text}")
                        }
                    }
                }
            val prompt =
                buildString {
                    append(systemPromptText())
                    appendLine()
                    append(contextText)
                }
            val userText = "Что важного в этой записи и какие действия стоит предпринять?"
            val messages =
                listOf(
                    ChatMessage(
                        id = "sys_$turnId",
                        role = ChatRole.SYSTEM,
                        text = prompt,
                        timestamp = clock.nowMillis(),
                        turnId = turnId,
                    ),
                    ChatMessage(
                        id = "msg_$turnId",
                        role = ChatRole.USER,
                        text = userText,
                        timestamp = clock.nowMillis(),
                        turnId = turnId,
                    ),
                )
            val session =
                TurnSession(
                    turnId = turnId,
                    userText = userText,
                    messages = messages.toMutableList(),
                    startedAt = clock.nowMillis(),
                )
            if (job != null) activeJobs[turnId] = job
            activeSessions[turnId] = session
            try {
                session.artifacts += artifact
                agentRepository.upsertArtifact(artifact)
                emit(AgentEvent.Artifact(turnId, artifact))
                persistTurn(session, TurnStatus.RUNNING)
                safeRun(session)
            } finally {
                if (job != null && activeJobs[turnId] === job) activeJobs.remove(turnId)
                if (activeSessions[turnId] === session) activeSessions.remove(turnId)
            }
        }

    override fun activeProfile(): RoutingProfile {
        if (settings.privacy.value.airGap) return RoutingProfile.AIR_GAP
        val policy = settings.routingPolicy.value
        if (policy.profile == RoutingProfile.AIR_GAP) return RoutingProfile.AIR_GAP
        return policy.profile
    }

    private suspend fun FlowCollector<AgentEvent>.safeRun(session: TurnSession) {
        try {
            runReAct(session)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            persistTurn(session, TurnStatus.ERROR)
            emit(AgentEvent.Error(session.turnId, e.message ?: "Ошибка агента"))
        }
    }

    private suspend fun FlowCollector<AgentEvent>.runReAct(session: TurnSession) {
        val out = this
        while (true) {
            if (session.turnId in cancelledTurns) {
                persistTurn(session, TurnStatus.CANCELLED)
                return
            }
            if (session.pendingToolCalls.isNotEmpty()) {
                val call = session.pendingToolCalls.removeFirst()
                val paused = processToolCall(session, call)
                if (paused) return
                continue
            }
            if (session.steps >= MAX_STEPS) {
                persistTurn(session, TurnStatus.ERROR)
                out.emit(AgentEvent.Error(session.turnId, "Превышен лимит шагов агента ($MAX_STEPS)"))
                return
            }
            session.steps++
            when (val outcome = callLlm(out, session)) {
                is StepOutcome.Error -> {
                    persistTurn(session, TurnStatus.ERROR)
                    out.emit(AgentEvent.Error(session.turnId, outcome.message))
                    return
                }
                is StepOutcome.Final -> {
                    if (outcome.text.isNotBlank()) session.addPart(outcome.text)
                    session.source = outcome.source ?: session.source
                    val fullText = session.assistantText()
                    val source = session.source ?: AgentSource.LOCAL
                    persistAssistant(session, fullText, source)
                    persistTurn(session, TurnStatus.DONE)
                    out.emit(AgentEvent.Done(session.turnId, fullText, source))
                    return
                }
                is StepOutcome.ToolCalls -> {
                    if (outcome.text.isNotBlank()) session.addPart(outcome.text)
                    session.source = outcome.source ?: session.source
                    session.messages +=
                        ChatMessage(
                            id = nextId("asst"),
                            role = ChatRole.ASSISTANT,
                            text = outcome.text,
                            timestamp = clock.nowMillis(),
                            turnId = session.turnId,
                            toolCalls = outcome.calls.map { ChatToolCall(it.id, it.name, it.argumentsJson) },
                        )
                    session.toolCallsThisStep = 0
                    session.pendingToolCalls.addAll(outcome.calls)
                }
            }
        }
    }

    private suspend fun callLlm(out: FlowCollector<AgentEvent>, session: TurnSession): StepOutcome {
        val config = configStore.llmConfig(main = true)
        val permissionsMap = settings.permissions.value
        val definitions =
            tools
                .definitions()
                .filter { permissions.resolve(it, permissionsMap) != PermissionLevel.OFF }
        val timeoutMs = (config.timeoutSec.coerceAtLeast(5)) * 1000L
        val tokens = StringBuilder()
        val calls = mutableListOf<LlmStreamEvent.ToolCallRequest>()
        var done: LlmStreamEvent.Done? = null
        var errorMessage: String? = null
        var timedOut = false
        withTimeoutOrNull(timeoutMs) {
            llm.streamChat(session.messages.toList(), definitions, config).collect { event ->
                when (event) {
                    is LlmStreamEvent.Token -> {
                        if (tokens.isEmpty() && session.hasPreviousText()) {
                            tokens.append("\n\n")
                            out.emit(AgentEvent.Delta(session.turnId, "\n\n"))
                        }
                        if (event.text.isNotEmpty()) {
                            tokens.append(event.text)
                            out.emit(AgentEvent.Delta(session.turnId, event.text))
                        }
                    }
                    is LlmStreamEvent.ToolCallRequest -> calls += event
                    is LlmStreamEvent.Done -> done = event
                    is LlmStreamEvent.Error -> errorMessage = event.message
                }
            }
        } ?: run { timedOut = true }
        if (timedOut) return StepOutcome.Error("Таймаут ответа модели (${timeoutMs / 1000} с)")
        val failure = errorMessage
        if (failure != null) return StepOutcome.Error(failure)
        val doneEvent = done
        if (tokens.isEmpty() && doneEvent != null && doneEvent.fullText.isNotBlank()) {
            if (session.hasPreviousText()) {
                tokens.append("\n\n")
                out.emit(AgentEvent.Delta(session.turnId, "\n\n"))
            }
            tokens.append(doneEvent.fullText)
            out.emit(AgentEvent.Delta(session.turnId, doneEvent.fullText))
        }
        val text = tokens.toString()
        val source = doneEvent?.source ?: session.source
        val normalizedCalls =
            calls.mapIndexed { index, request ->
                val id = request.id.ifBlank { "call_${sequence.incrementAndGet()}_$index" }
                ChatToolCall(id = id, name = request.name, argumentsJson = request.argumentsJson.ifBlank { "{}" })
            }
        return when {
            normalizedCalls.isNotEmpty() -> StepOutcome.ToolCalls(normalizedCalls, text, source)
            text.isNotBlank() || doneEvent != null -> StepOutcome.Final(text, source)
            else -> StepOutcome.Error("Пустой ответ модели")
        }
    }

    private suspend fun FlowCollector<AgentEvent>.processToolCall(
        session: TurnSession,
        call: ChatToolCall,
    ): Boolean {
        if (session.toolCallsThisStep >= MAX_TOOL_CALLS_PER_STEP || session.totalToolCalls >= MAX_TOOL_CALLS_PER_TURN) {
            val traceId = nextTraceId(session.turnId)
            val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
            val preview = "Превышен лимит вызовов инструментов (limit)"
            finishToolTrace(session, trace, ToolCallStatus.FAILED, 0, preview)
            session.messages +=
                toolMessage(
                    session,
                    call,
                    buildJsonObject {
                        put("error", "limit")
                        put("message", preview)
                    }.toString(),
                )
            persistTurn(session, TurnStatus.RUNNING)
            return false
        }
        session.toolCallsThisStep++
        session.totalToolCalls++
        val args = parseArguments(call.argumentsJson)
        if (args == null) {
            val traceId = nextTraceId(session.turnId)
            val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
            val result =
                ToolExecutionResult(
                    ok = false,
                    outputJson = buildJsonObject {
                        put("error", "invalid_arguments")
                        put("message", "Аргументы инструмента должны быть JSON-объектом")
                    }.toString(),
                    summary = "Некорректные аргументы: ожидается JSON-объект",
                )
            finishToolTrace(session, trace, ToolCallStatus.FAILED, 0, result.summary)
            session.messages += toolMessage(session, call, result.outputJson)
            persistTurn(session, TurnStatus.RUNNING)
            return false
        }
        if (call.name == "web_search" && isAirGapActive()) {
            val traceId = nextTraceId(session.turnId)
            val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
            val preview = "Веб-поиск запрещён в Air-Gap"
            finishToolTrace(session, trace, ToolCallStatus.DENIED, 0, preview)
            session.messages +=
                toolMessage(
                    session,
                    call,
                    buildJsonObject {
                        put("error", "blocked_by_air_gap")
                        put("message", preview)
                    }.toString(),
                )
            persistTurn(session, TurnStatus.RUNNING)
            return false
        }
        val definition = findDefinition(call.name)
        if (definition == null) {
            val traceId = nextTraceId(session.turnId)
            val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
            val result =
                ToolExecutionResult(
                    ok = false,
                    outputJson = buildJsonObject {
                        put("error", "unknown_tool")
                        put("name", call.name)
                    }.toString(),
                    summary = "Инструмент «${call.name}» не найден",
                )
            finishToolTrace(session, trace, ToolCallStatus.FAILED, 0, result.summary)
            session.messages += toolMessage(session, call, result.outputJson)
            persistTurn(session, TurnStatus.RUNNING)
            return false
        }
        val permission = permissions.resolve(definition, settings.permissions.value)
        return when (permission) {
            PermissionLevel.OFF -> {
                val traceId = nextTraceId(session.turnId)
                val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
                val preview = "Запрещено настройками: ${definition.category.label}"
                finishToolTrace(session, trace, ToolCallStatus.DENIED, 0, preview)
                session.messages +=
                    toolMessage(
                        session,
                        call,
                        buildJsonObject {
                            put("error", "denied")
                            put("message", preview)
                        }.toString(),
                    )
                persistTurn(session, TurnStatus.RUNNING)
                false
            }
            PermissionLevel.ASK -> pauseForConfirmation(session, call, definition, args)
            PermissionLevel.AUTO, PermissionLevel.AUTO_READ -> {
                val traceId = nextTraceId(session.turnId)
                val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
                val started = clock.nowMillis()
                val result = executeToolSafely(call.name, args)
                val duration = (clock.nowMillis() - started).coerceAtLeast(0)
                val status = if (result.ok) ToolCallStatus.SUCCEEDED else ToolCallStatus.FAILED
                finishToolTrace(
                    session,
                    trace,
                    status,
                    duration,
                    result.summary.ifBlank { result.outputJson.take(160) },
                )
                handleToolEffects(session, call, result)
                session.messages += toolMessage(session, call, result.outputJson)
                persistTurn(session, TurnStatus.RUNNING)
                false
            }
        }
    }

    private suspend fun FlowCollector<AgentEvent>.pauseForConfirmation(
        session: TurnSession,
        call: ChatToolCall,
        definition: ToolDefinition,
        args: Map<String, String>,
    ): Boolean {
        val traceId = nextTraceId(session.turnId)
        val confirmationId = "conf_${session.turnId}_${sequence.incrementAndGet()}"
        if (call.name == "phone_prepare_call") {
            val draft = buildCallDraft(args)
            if (draft == null) {
                val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
                val result = executeToolSafely(call.name, args)
                finishToolTrace(
                    session,
                    trace,
                    ToolCallStatus.FAILED,
                    0,
                    result.summary.ifBlank { "Некорректные аргументы звонка" },
                )
                session.messages += toolMessage(session, call, result.outputJson)
                persistTurn(session, TurnStatus.RUNNING)
                return false
            }
            val pendingConfirmation =
                PendingConfirmation(
                    toolCallId = confirmationId,
                    toolName = call.name,
                    description = "Позвонить: ${draft.contactName} — ${draft.goal.take(160)}",
                    argumentsJson = call.argumentsJson,
                    dangerLevel = PermissionLevel.ASK,
                )
            val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
            finishToolTrace(
                session = session,
                trace = trace,
                status = ToolCallStatus.AWAITING_CONFIRMATION,
                durationMs = (clock.nowMillis() - trace.startedAt).coerceAtLeast(0),
                resultPreview = "ждёт подтверждения",
                pending = pendingConfirmation,
            )
            registerPending(
                PendingInvocation(
                    session = session,
                    call = call,
                    traceId = traceId,
                    confirmationId = confirmationId,
                    definition = definition,
                    args = args,
                    draft = draft,
                )
            )
            emit(AgentEvent.CallPreview(session.turnId, draft, confirmationId))
            val now = clock.nowMillis()
            val title = "Подтвердить звонок: ${draft.contactName}"
            val subtitle = draft.goal.take(120)
            emit(
                AgentEvent.StickerProposal(
                    session.turnId,
                    Sticker(
                        id = "stk_${session.turnId}_call_${sequence.incrementAndGet()}",
                        type = StickerType.CALL_DRAFT,
                        status = StickerStatus.PENDING,
                        title = title,
                        subtitle = subtitle,
                        confidence = 0.87f,
                        createdAt = now,
                        updatedAt = now,
                        callDraft = draft,
                        contactName = draft.contactName,
                        contactPhone = draft.phoneNumber,
                        draft = StickerDraft(title, subtitle),
                    ),
                )
            )
            persistTurn(session, TurnStatus.AWAITING_CONFIRMATION)
            return true
        }
        val pendingConfirmation =
            PendingConfirmation(
                toolCallId = confirmationId,
                toolName = call.name,
                description = "${definition.description}: ${summarizeArgs(args)}",
                argumentsJson = call.argumentsJson,
                dangerLevel = PermissionLevel.ASK,
            )
        val trace = startToolTrace(session, traceId, call.name, call.argumentsJson)
        finishToolTrace(
            session = session,
            trace = trace,
            status = ToolCallStatus.AWAITING_CONFIRMATION,
            durationMs = (clock.nowMillis() - trace.startedAt).coerceAtLeast(0),
            resultPreview = "ждёт подтверждения",
            pending = pendingConfirmation,
        )
        registerPending(
            PendingInvocation(
                session = session,
                call = call,
                traceId = traceId,
                confirmationId = confirmationId,
                definition = definition,
                args = args,
                draft = null,
            )
        )
        persistTurn(session, TurnStatus.AWAITING_CONFIRMATION)
        return true
    }

    private suspend fun FlowCollector<AgentEvent>.confirmPhoneCall(
        session: TurnSession,
        pending: PendingInvocation,
    ) {
        val draft = pending.draft ?: return
        val started = clock.nowMillis()
        val trace =
            ToolTrace(
                id = pending.traceId,
                turnId = session.turnId,
                name = "phone_confirm_call",
                summary = "Подтверждение звонка…",
                status = ToolCallStatus.RUNNING,
                startedAt = started,
                durationMs = 0,
                argumentsJson = pending.call.argumentsJson,
            )
        session.replaceTrace(trace)
        agentRepository.upsertTrace(trace)
        emit(AgentEvent.ToolStarted(session.turnId, pending.traceId, "phone_confirm_call", pending.call.argumentsJson))
        val result = executePhoneConfirm(draft)
        val duration = (clock.nowMillis() - started).coerceAtLeast(0)
        if (!result.ok) {
            val failed = trace.copy(status = ToolCallStatus.FAILED, durationMs = duration, summary = result.message, resultPreview = result.message)
            session.replaceTrace(failed)
            agentRepository.upsertTrace(failed)
            emit(
                AgentEvent.ToolFinished(
                    turnId = session.turnId,
                    traceId = pending.traceId,
                    name = "phone_confirm_call",
                    status = ToolCallStatus.FAILED,
                    durationMs = duration,
                    resultPreview = result.message,
                )
            )
            persistTurn(session, TurnStatus.ERROR)
            emit(AgentEvent.Error(session.turnId, result.message))
            return
        }
        val succeeded =
            trace.copy(
                status = ToolCallStatus.SUCCEEDED,
                durationMs = duration,
                summary = result.summary,
                resultPreview = result.summary,
            )
        session.replaceTrace(succeeded)
        agentRepository.upsertTrace(succeeded)
        emit(
            AgentEvent.ToolFinished(
                turnId = session.turnId,
                traceId = pending.traceId,
                name = "phone_confirm_call",
                status = ToolCallStatus.SUCCEEDED,
                durationMs = duration,
                resultPreview = result.summary,
            )
        )
        session.messages += toolMessage(session, pending.call, result.outputJson)
        persistTurn(session, TurnStatus.RUNNING)
        safeRun(session)
    }

    private suspend fun FlowCollector<AgentEvent>.executeConfirmedTool(
        session: TurnSession,
        pending: PendingInvocation,
    ) {
        val started = clock.nowMillis()
        val trace =
            ToolTrace(
                id = pending.traceId,
                turnId = session.turnId,
                name = pending.call.name,
                summary = "выполняется…",
                status = ToolCallStatus.RUNNING,
                startedAt = started,
                durationMs = 0,
                argumentsJson = pending.call.argumentsJson,
            )
        session.replaceTrace(trace)
        agentRepository.upsertTrace(trace)
        emit(AgentEvent.ToolStarted(session.turnId, pending.traceId, pending.call.name, pending.call.argumentsJson))
        val result = executeToolSafely(pending.call.name, pending.args)
        val duration = (clock.nowMillis() - started).coerceAtLeast(0)
        val status = if (result.ok) ToolCallStatus.SUCCEEDED else ToolCallStatus.FAILED
        finishToolTrace(
            session,
            trace,
            status,
            duration,
            result.summary.ifBlank { result.outputJson.take(160) },
        )
        handleToolEffects(session, pending.call, result)
        session.messages += toolMessage(session, pending.call, result.outputJson)
        persistTurn(session, TurnStatus.RUNNING)
    }

    private suspend fun executePhoneConfirm(draft: CallDraft): PhoneConfirmResult {
        return try {
            withTimeout(TELEPHONY_TIMEOUT_MS) {
                when (val prepared = telephony.prepareCall(draft)) {
                    is AppResult.Error -> PhoneConfirmResult(false, "Звонок не подтверждён: ${prepared.message}", "", "")
                    is AppResult.Success ->
                        when (val confirmed = telephony.confirmCall(prepared.value.id)) {
                            is AppResult.Error ->
                                PhoneConfirmResult(false, "Звонок не подтверждён: ${confirmed.message}", "", "")
                            is AppResult.Success -> {
                                val summary = "Звонок подтверждён: ${draft.contactName} — ${draft.goal}"
                                val output =
                                    buildJsonObject {
                                        put("confirmed", true)
                                        put("callId", confirmed.value.id)
                                        put("contact", draft.contactName)
                                        put("goal", draft.goal)
                                        put("state", confirmed.value.state.name)
                                    }.toString()
                                PhoneConfirmResult(true, summary, output, summary)
                            }
                        }
                }
            }
        } catch (e: TimeoutCancellationException) {
            PhoneConfirmResult(
                false,
                "Звонок не подтверждён: таймаут (${TELEPHONY_TIMEOUT_MS / 1000} с)",
                "",
                "",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotImplementedError) {
            PhoneConfirmResult(
                false,
                "Звонок не подтверждён: ${e.message ?: "движок звонков не подключён"}",
                "",
                "",
            )
        } catch (e: Throwable) {
            PhoneConfirmResult(
                false,
                "Звонок не подтверждён: ${e.message ?: e.javaClass.simpleName}",
                "",
                "",
            )
        }
    }

    private suspend fun executeToolSafely(name: String, args: Map<String, String>): ToolExecutionResult =
        try {
            withTimeout(toolTimeoutMs(name)) { tools.execute(name, args) }
        } catch (e: TimeoutCancellationException) {
            ToolExecutionResult(
                ok = false,
                outputJson = buildJsonObject {
                    put("error", "timeout")
                    put("message", "Таймаут выполнения инструмента")
                }.toString(),
                summary = "Таймаут выполнения инструмента",
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            ToolExecutionResult(
                ok = false,
                outputJson = buildJsonObject {
                    put("error", "tool_error")
                    put("message", e.message ?: e.javaClass.simpleName)
                }.toString(),
                summary = "Ошибка инструмента: ${e.message ?: e.javaClass.simpleName}",
            )
        }

    private suspend fun FlowCollector<AgentEvent>.handleToolEffects(
        session: TurnSession,
        call: ChatToolCall,
        result: ToolExecutionResult,
    ) {
        if (!result.ok) return
        val output = runCatching { Json.parseToJsonElement(result.outputJson) as? JsonObject }.getOrNull() ?: return
        when (call.name) {
            "tasks_create" -> {
                val sticker = stickerFromTaskOutput(output, session.turnId) ?: return
                // Стикер уже сохранён инструментом через StickerRepository; UI показывает предложение.
                emit(AgentEvent.StickerProposal(session.turnId, sticker))
            }
            "artifact_create" -> {
                val card = artifactFromOutput(output) ?: return
                session.artifacts.removeAll { it.id == card.id }
                session.artifacts += card
                agentRepository.upsertArtifact(card)
                emit(AgentEvent.Artifact(session.turnId, card))
            }
        }
    }

    private suspend fun FlowCollector<AgentEvent>.startToolTrace(
        session: TurnSession,
        traceId: String,
        name: String,
        argumentsJson: String,
    ): ToolTrace {
        val trace =
            ToolTrace(
                id = traceId,
                turnId = session.turnId,
                name = name,
                summary = "выполняется…",
                status = ToolCallStatus.RUNNING,
                startedAt = clock.nowMillis(),
                durationMs = 0,
                argumentsJson = argumentsJson,
            )
        session.replaceTrace(trace)
        agentRepository.upsertTrace(trace)
        emit(AgentEvent.ToolStarted(session.turnId, traceId, name, argumentsJson))
        return trace
    }

    private suspend fun FlowCollector<AgentEvent>.finishToolTrace(
        session: TurnSession,
        trace: ToolTrace,
        status: ToolCallStatus,
        durationMs: Long,
        resultPreview: String,
        pending: PendingConfirmation? = null,
    ): ToolTrace {
        val updated =
            trace.copy(
                status = status,
                durationMs = durationMs,
                summary = pending?.description ?: resultPreview.ifBlank { trace.name },
                resultPreview = resultPreview,
            )
        session.replaceTrace(updated)
        agentRepository.upsertTrace(updated)
        emit(
            AgentEvent.ToolFinished(
                turnId = session.turnId,
                traceId = trace.id,
                name = trace.name,
                status = status,
                durationMs = durationMs,
                resultPreview = resultPreview,
                pendingConfirmation = pending,
            )
        )
        return updated
    }

    private fun toolMessage(session: TurnSession, call: ChatToolCall, outputJson: String): ChatMessage =
        ChatMessage(
            id = "tool_${session.turnId}_${call.id}",
            role = ChatRole.TOOL,
            text = outputJson.take(MAX_TOOL_OUTPUT_CHARS),
            timestamp = clock.nowMillis(),
            turnId = session.turnId,
            toolCallId = call.id,
        )

    private suspend fun persistAssistant(session: TurnSession, text: String, source: AgentSource) {
        if (text.isBlank()) return
        agentRepository.appendMessage(
            ChatMessage(
                id = "local_${session.turnId}",
                role = ChatRole.ASSISTANT,
                text = text,
                timestamp = maxOf(clock.nowMillis(), session.startedAt + 1),
                source = source,
                turnId = session.turnId,
                isStreaming = false,
            )
        )
    }

    private suspend fun persistTurn(session: TurnSession, status: TurnStatus) {
        agentRepository.upsertTurn(
            AgentTurn(
                id = session.turnId,
                userText = session.userText,
                assistantText = session.assistantText(),
                source = session.source,
                traces = session.traces.toList(),
                artifacts = session.artifacts.toList(),
                status = status,
                startedAt = session.startedAt,
            )
        )
    }

    /** Уникальный durable-id хода: не зависит от сбрасываемого при перезапуске счётчика UI. */
    private fun nextTurnId(): String = "turn_${clock.nowMillis()}_${turnCounter.incrementAndGet()}"

    private fun historyFor(excludeMessageId: String): List<ChatMessage> =
        agentRepository.messages.value
            .filter { it.role == ChatRole.USER || it.role == ChatRole.ASSISTANT }
            .filter { it.text.isNotBlank() && it.id != excludeMessageId }
            .takeLast(MAX_HISTORY_MESSAGES)
            .map { it.copy(isStreaming = false, toolCalls = emptyList(), toolCallId = null) }

    private fun systemMessage(turnId: String, userText: String, chips: List<ContextChip>): ChatMessage {
        val text =
            buildString {
                append(systemPromptText())
                if (chips.isNotEmpty()) {
                    appendLine()
                    append("Контекст пользователя (чипы): ")
                    append(chips.joinToString("; ") { "${it.label}: ${it.value}" })
                }
            }
        return ChatMessage(
            id = "sys_$turnId",
            role = ChatRole.SYSTEM,
            text = text,
            timestamp = clock.nowMillis(),
            turnId = turnId,
        )
    }

    private fun systemPromptText(): String =
        buildString {
            append(
                "Ты — Potsy, персональный ассистент пользователя на Android. " +
                    "Отвечай на языке пользователя, кратко и по делу. "
            )
            append(
                "Когда для ответа нужны данные или действия, вызывай доступные инструменты " +
                    "(поиск по заметкам и записям, задачи, контакты, календарь, звонки, компаньон, артефакты). "
            )
            append("Никогда не выдумывай результаты инструментов; ссылайся только на их вывод. ")
            append(
                "Звонки (phone_prepare_call) и изменяющие действия требуют подтверждения пользователя: " +
                    "подготовь вызов и дождись подтверждения, не утверждай, что действие выполнено, пока нет результата. "
            )
            append("Артефакты создавай через artifact_create, задачи — через tasks_create. ")
            val now =
                Instant.ofEpochMilli(clock.nowMillis())
                    .atZone(ZoneId.systemDefault())
                    .format(java.time.format.DateTimeFormatter.ISO_OFFSET_DATE_TIME)
            append("Текущее время: $now.")
        }

    private fun findDefinition(name: String): ToolDefinition? =
        tools.definitions().firstOrNull { it.name == name }
            ?: ProdToolDefinitions.byName[name]?.copy(permission = PermissionLevel.ASK)

    private suspend fun isAirGapActive(): Boolean =
        settings.privacy.value.airGap ||
            settings.routingPolicy.value.profile == RoutingProfile.AIR_GAP ||
            configStore.airGapEnabled() ||
            configStore.routingProfile() == RoutingProfile.AIR_GAP

    /** Таймаут инструмента: 30 с по умолчанию, 60 с для телефонии и сети (docs/06 §2.4). */
    private fun toolTimeoutMs(name: String): Long {
        val category =
            tools.definitions().firstOrNull { it.name == name }?.category
                ?: ProdToolDefinitions.byName[name]?.category
        val network = category == ToolCategory.TELEPHONY || category == ToolCategory.WEB || name.startsWith("phone_")
        return if (network) TELEPHONY_TIMEOUT_MS else TOOL_TIMEOUT_MS
    }

    private fun registerPending(invocation: PendingInvocation) {
        pendingConfirmations[invocation.confirmationId] = invocation
        confirmationAliases[invocation.call.id] = invocation.confirmationId
    }

    private fun parseArguments(raw: String): Map<String, String>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyMap()
        val element = runCatching { Json.parseToJsonElement(trimmed) }.getOrNull() ?: return null
        if (element !is JsonObject) return null
        return element.mapValues { (_, value) ->
            when (value) {
                is JsonPrimitive -> value.contentOrNull ?: value.content
                else -> value.toString()
            }
        }
    }

    private fun buildCallDraft(args: Map<String, String>): CallDraft? {
        val contact = args["contact"]?.trim().orEmpty()
        val phone = (args["phone"] ?: args["number"])?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", true) }
        val goal = args["goal"]?.trim().orEmpty()
        if (goal.isEmpty() || goal.length > 300) return null
        if (contact.isEmpty() && phone == null) return null
        if (contact.length > 120) return null
        if (phone != null && !PHONE_REGEX.matches(phone)) return null
        val maxRaw = args["maxDurationSec"]?.trim()
        if (!maxRaw.isNullOrEmpty()) {
            val max = maxRaw.toIntOrNull() ?: return null
            if (max !in 15..3600) return null
        }
        val atRaw = args["at"]?.trim()
        val scheduledAt =
            if (atRaw.isNullOrEmpty() || atRaw.equals("null", true)) {
                null
            } else {
                parseIsoMillis(atRaw) ?: return null
            }
        return CallDraft(
            id = "call_draft_${clock.nowMillis()}_${sequence.incrementAndGet()}",
            contactName = contact.ifEmpty { phone ?: "" },
            phoneNumber = phone,
            goal = goal,
            scheduledAt = scheduledAt,
        )
    }

    private fun parseIsoMillis(raw: String): Long? {
        val trimmed = raw.trim()
        runCatching { return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(trimmed).toEpochMilli() }
        runCatching {
            return LocalDate.parse(trimmed).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        return null
    }

    private fun summarizeArgs(args: Map<String, String>): String =
        if (args.isEmpty()) "без аргументов"
        else args.entries.take(4).joinToString(", ") { (k, v) -> "$k=${v.take(60)}" }

    private fun stickerFromTaskOutput(output: JsonObject, turnId: String): Sticker? {
        val stickerId = output.str("stickerId") ?: return null
        val title = output.str("title") ?: return null
        val subtitle = output.str("subtitle").orEmpty()
        val ts = output.long("ts") ?: clock.nowMillis()
        val taskId = output.str("taskId") ?: "task_$stickerId"
        val priority = output.str("priority") ?: "normal"
        val dueAt = output.long("dueAt")
        val notePath = output.str("notePath")
        return Sticker(
            id = stickerId,
            type = StickerType.TASK,
            status = StickerStatus.PENDING,
            title = title,
            subtitle = subtitle,
            confidence = 0.9f,
            createdAt = ts,
            updatedAt = ts,
            task = TaskItem(id = taskId, title = title, dueAt = dueAt, priority = priority, done = false),
            notePath = notePath,
            draft = StickerDraft(title, subtitle),
        )
    }

    private fun artifactFromOutput(output: JsonObject): ArtifactCard? {
        val artifactId = output.str("artifactId") ?: return null
        val type = runCatching { ArtifactType.valueOf(output.str("type").orEmpty()) }.getOrNull() ?: return null
        val title = output.str("title") ?: return null
        val markdown = output.str("markdown") ?: return null
        return ArtifactCard(
            id = artifactId,
            type = type,
            title = title,
            subtitle = output.str("subtitle").orEmpty(),
            markdown = markdown,
            createdAt = clock.nowMillis(),
        )
    }

    private fun buildRecordingSummary(detail: RecordingDetail): String =
        buildString {
            appendLine("## ${detail.session.title}")
            appendLine(detail.summary.summary)
            appendLine()
            if (detail.summary.bullets.isNotEmpty()) {
                appendLine("### Тезисы")
                detail.summary.bullets.forEach { appendLine("- $it") }
                appendLine()
            }
            if (detail.segments.isNotEmpty()) {
                appendLine("### Ключевые реплики")
                detail.segments.take(6).forEach { appendLine("- **${it.speaker.name}**: ${it.text}") }
            }
        }.trim()

    private fun nextTraceId(turnId: String): String = "tr_${turnId}_${traceCounter.incrementAndGet()}"

    private fun nextId(prefix: String): String = "${prefix}_${clock.nowMillis()}_${sequence.incrementAndGet()}"

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull ?: (this[key] as? JsonPrimitive)?.content

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

    private class TurnSession(
        val turnId: String,
        val userText: String,
        val messages: MutableList<ChatMessage>,
        val startedAt: Long,
    ) {
        val traces: MutableList<ToolTrace> = mutableListOf()
        val artifacts: MutableList<ArtifactCard> = mutableListOf()
        val pendingToolCalls: ArrayDeque<ChatToolCall> = ArrayDeque()
        private val textParts: MutableList<String> = mutableListOf()
        var source: AgentSource? = null
        var steps: Int = 0
        var toolCallsThisStep: Int = 0
        var totalToolCalls: Int = 0

        fun addPart(text: String) {
            if (text.isNotEmpty()) textParts += text
        }

        fun hasPreviousText(): Boolean = textParts.any { it.isNotBlank() }

        fun assistantText(): String = textParts.joinToString("")

        fun replaceTrace(trace: ToolTrace) {
            traces.removeAll { it.id == trace.id }
            traces += trace
        }
    }

    private data class PendingInvocation(
        val session: TurnSession,
        val call: ChatToolCall,
        val traceId: String,
        val confirmationId: String,
        val definition: ToolDefinition,
        val args: Map<String, String>,
        val draft: CallDraft?,
    ) {
        fun trace(): ToolTrace =
            session.traces.firstOrNull { it.id == traceId }
                ?: ToolTrace(
                    id = traceId,
                    turnId = session.turnId,
                    name = call.name,
                    summary = definition.description,
                    status = ToolCallStatus.AWAITING_CONFIRMATION,
                    startedAt = session.startedAt,
                    durationMs = 0,
                    argumentsJson = call.argumentsJson,
                    resultPreview = "ждёт подтверждения",
                )
    }

    private data class PhoneConfirmResult(
        val ok: Boolean,
        val message: String,
        val outputJson: String,
        val summary: String,
    )

    private sealed class StepOutcome {
        data class Final(val text: String, val source: AgentSource?) : StepOutcome()

        data class ToolCalls(
            val calls: List<ChatToolCall>,
            val text: String,
            val source: AgentSource?,
        ) : StepOutcome()

        data class Error(val message: String) : StepOutcome()
    }

    private companion object {
        const val MAX_STEPS = 6
        const val MAX_HISTORY_MESSAGES = 12
        const val MAX_TOOL_OUTPUT_CHARS = 8_000
        const val MAX_TOOL_CALLS_PER_STEP = 5
        const val MAX_TOOL_CALLS_PER_TURN = 20
        const val TOOL_TIMEOUT_MS = 30_000L
        const val TELEPHONY_TIMEOUT_MS = 60_000L
        val PHONE_REGEX = Regex("^[+0-9()\\-\\s]{5,20}$")
    }
}
