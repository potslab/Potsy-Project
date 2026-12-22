package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.NetworkCallRecord
import com.potslab.potsy.core.contracts.NetworkLogSink
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.TelephonyRoleState
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TurnStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

class FakeSettingsRepository(
    permissions: Map<ToolCategory, PermissionLevel> = ProdSeed.defaultPermissions,
    privacy: PrivacySettings = PrivacySettings(),
    routing: RoutingPolicy = RoutingPolicy(profile = RoutingProfile.HYBRID, allowCloud = true, fallbackToCloud = true),
    servers: List<McpServerConfig> = emptyList(),
) : SettingsRepository {
    private val _permissions = MutableStateFlow(permissions)
    private val _privacy = MutableStateFlow(privacy)
    private val _routingPolicy = MutableStateFlow(routing)
    private val _mcpServers = MutableStateFlow(servers)
    private val _mcpStatus = MutableStateFlow<Map<String, McpServerStatus>>(emptyMap())
    private val _networkLog = MutableStateFlow<List<NetworkLogEntry>>(emptyList())

    override val permissions: StateFlow<Map<ToolCategory, PermissionLevel>> = _permissions.asStateFlow()
    override val privacy: StateFlow<PrivacySettings> = _privacy.asStateFlow()
    override val mcpServers: StateFlow<List<McpServerConfig>> = _mcpServers.asStateFlow()
    override val mcpStatus: StateFlow<Map<String, McpServerStatus>> = _mcpStatus.asStateFlow()
    override val networkLog: StateFlow<List<NetworkLogEntry>> = _networkLog.asStateFlow()
    override val routingPolicy: StateFlow<RoutingPolicy> = _routingPolicy.asStateFlow()

    override suspend fun setPermission(category: ToolCategory, level: PermissionLevel) {
        val effective = if (category == ToolCategory.TELEPHONY && level != PermissionLevel.OFF) PermissionLevel.ASK else level
        _permissions.update { it + (category to effective) }
    }

    override suspend fun setAirGap(enabled: Boolean) {
        _privacy.update { it.copy(airGap = enabled) }
        _routingPolicy.update {
            it.copy(
                profile = if (enabled) RoutingProfile.AIR_GAP else RoutingProfile.LOCAL_CLOUD,
                allowCloud = !enabled,
                fallbackToCloud = !enabled,
            )
        }
    }

    override suspend fun updatePrivacy(settings: PrivacySettings) {
        _privacy.value = settings
    }

    override suspend fun setMcpEnabled(serverId: String, enabled: Boolean) {
        _mcpServers.update { list -> list.map { if (it.id == serverId) it.copy(enabled = enabled) else it } }
    }

    override suspend fun addMcpServer(server: McpServerConfig): AppResult<McpServerConfig> {
        _mcpServers.update { it + server }
        return AppResult.Success(server)
    }

    override suspend fun removeMcpServer(serverId: String) {
        _mcpServers.update { list -> list.filterNot { it.id == serverId } }
    }

    override suspend fun clearNetworkLog() {
        _networkLog.value = emptyList()
    }

    override suspend fun setRoutingPolicy(policy: RoutingPolicy) {
        _routingPolicy.value = policy
    }

    override suspend fun setBatteryOptimizationExempt(exempt: Boolean) {
        _privacy.update { it.copy(batteryOptimizationExempt = exempt) }
    }
}

class FakeAgentRepository(
    private val clock: ClockProvider,
) : AgentRepository {
    private val counter = java.util.concurrent.atomic.AtomicInteger(0)
    private val _messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    private val _traces = MutableStateFlow<List<ToolTrace>>(emptyList())
    private val _artifacts = MutableStateFlow<List<ArtifactCard>>(emptyList())
    private val _turns = MutableStateFlow<List<AgentTurn>>(emptyList())

    override val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()
    override val traces: StateFlow<List<ToolTrace>> = _traces.asStateFlow()
    override val artifacts: StateFlow<List<ArtifactCard>> = _artifacts.asStateFlow()
    override val turns: StateFlow<List<AgentTurn>> = _turns.asStateFlow()

    override suspend fun appendUserMessage(text: String, turnId: String): ChatMessage {
        val now = clock.nowMillis()
        val message =
            ChatMessage(
                id = "msg_${counter.incrementAndGet()}",
                role = ChatRole.USER,
                text = text,
                timestamp = now,
                turnId = turnId,
            )
        _messages.update { list -> list.filterNot { it.id == message.id } + message }
        _turns.update { turns ->
            turns.filterNot { it.id == turnId } +
                AgentTurn(id = turnId, userText = text, status = TurnStatus.RUNNING, startedAt = now)
        }
        return message
    }

    override suspend fun appendMessage(message: ChatMessage) {
        _messages.update { list -> list.filterNot { it.id == message.id } + message }
    }

    override suspend fun upsertTurn(turn: AgentTurn) {
        _turns.update { list -> list.filterNot { it.id == turn.id } + turn }
    }

    override suspend fun upsertTrace(trace: ToolTrace) {
        _traces.update { list -> list.filterNot { it.id == trace.id } + trace }
    }

    override suspend fun upsertArtifact(card: ArtifactCard) {
        _artifacts.update { list -> list.filterNot { it.id == card.id } + card }
    }

    override suspend fun clearHistory() {
        _messages.value = emptyList()
        _traces.value = emptyList()
        _artifacts.value = emptyList()
        _turns.value = emptyList()
    }
}

class FakeLlmProvider : LlmProvider {
    data class Request(
        val messages: List<ChatMessage>,
        val tools: List<ToolDefinition>,
        val config: LlmProviderConfig,
    )

    val requests: MutableList<Request> = mutableListOf()
    private val scripts: ArrayDeque<suspend (Request) -> Flow<LlmStreamEvent>> = ArrayDeque()

    fun enqueue(vararg events: LlmStreamEvent) {
        enqueueFlow { flowOf(*events) }
    }

    fun enqueueFlow(block: suspend (Request) -> Flow<LlmStreamEvent>) {
        synchronized(scripts) { scripts.addLast(block) }
    }

    override fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent> =
        flow {
            val request = Request(messages.toList(), tools.toList(), config)
            requests += request
            val block = synchronized(scripts) { scripts.removeFirstOrNull() } ?: error("Нет запрограммированного ответа LLM")
            emitAll(block(request))
        }

    override suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult =
        ProviderTestResult(true, 1, "ok", 1)

    override suspend fun listModels(config: LlmProviderConfig): List<String> = listOf("test-model")
}

class FakeDeviceTools(
    var definitions: List<ToolDefinition> = ProdToolDefinitions.all,
    var defaultResult: ToolExecutionResult = ToolExecutionResult(true, """{"ok":true}""", "ok"),
) : DeviceTools {
    val executed: MutableList<Pair<String, Map<String, String>>> = mutableListOf()
    var handler: suspend (String, Map<String, String>) -> ToolExecutionResult = { _, _ -> defaultResult }

    override fun definitions(): List<ToolDefinition> = definitions

    override suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult {
        executed += name to args
        return handler(name, args)
    }
}

class FakeConfigStore(
    var mainConfig: LlmProviderConfig = LlmProviderConfig(baseUrl = "http://127.0.0.1:11434/v1", model = "test-model"),
    var backgroundConfig: LlmProviderConfig = LlmProviderConfig(baseUrl = ""),
    var profile: RoutingProfile = RoutingProfile.HYBRID,
    var airGap: Boolean = false,
    val providers: MutableMap<String, OpenAiProvider> = mutableMapOf(),
) : AiProviderConfigStore {
    override suspend fun llmConfig(main: Boolean): LlmProviderConfig = if (main) mainConfig else backgroundConfig

    override suspend fun providerConfig(providerId: String): OpenAiProvider? = providers[providerId]

    override suspend fun routingProfile(): RoutingProfile = profile

    override suspend fun airGapEnabled(): Boolean = airGap
}

class FakeTelephonyGateway : TelephonyGateway {
    var contactsList: List<Contact> = emptyList()
    var prepareError: String? = null
    var confirmError: String? = null
    var confirmThrowable: Throwable? = null
    val preparedDrafts: MutableList<CallDraft> = mutableListOf()
    val confirmedIds: MutableList<String> = mutableListOf()
    private val pending = mutableMapOf<String, CallSession>()
    private val counter = java.util.concurrent.atomic.AtomicInteger(0)

    private val _roleState = MutableStateFlow(TelephonyRoleState())
    private val _incomingCall = MutableStateFlow<CallSession?>(null)
    private val _activeCall = MutableStateFlow<CallSession?>(null)
    private val _callTranscript = MutableStateFlow<List<CallTranscriptEntry>>(emptyList())
    private val _screeningDecision = MutableStateFlow<ScreeningDecision?>(null)
    private val _schedules = MutableStateFlow<List<ScheduledCall>>(emptyList())
    private val _secretarySettings = MutableStateFlow(SecretarySettings())

    override fun roleState(): StateFlow<TelephonyRoleState> = _roleState

    override fun callLog(): Flow<List<CallLogEntry>> = flowOf(emptyList())

    override fun contacts(query: String): Flow<List<Contact>> =
        flowOf(
            contactsList.filter {
                it.name.contains(query, ignoreCase = true) || it.phoneNumber.contains(query)
            }
        )

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> {
        preparedDrafts += draft
        prepareError?.let { return AppResult.Error(it) }
        val id = "call_${counter.incrementAndGet()}"
        val session =
            CallSession(
                id = id,
                party = CallParty(draft.contactName, draft.phoneNumber),
                direction = CallDirection.OUTGOING,
                mode = draft.mode,
                goal = draft.goal,
                draftId = draft.id,
            )
        pending[id] = session
        return AppResult.Success(session)
    }

    override suspend fun confirmCall(id: String): AppResult<CallSession> {
        confirmedIds += id
        confirmThrowable?.let { throw it }
        confirmError?.let { return AppResult.Error(it) }
        val session = pending.remove(id) ?: return AppResult.Error("Нет подготовленного звонка: $id")
        return AppResult.Success(session)
    }

    override suspend fun endCall(): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun intercept(): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun answerCall(id: String): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun declineCall(id: String): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) = Unit

    override suspend fun setSecretarySettings(settings: SecretarySettings) = Unit

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> = AppResult.Success(request)

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> = AppResult.Success(Unit)

    override val incomingCall: StateFlow<CallSession?> = _incomingCall.asStateFlow()
    override val activeCall: StateFlow<CallSession?> = _activeCall.asStateFlow()
    override val callTranscript: StateFlow<List<CallTranscriptEntry>> = _callTranscript.asStateFlow()
    override val screeningDecision: StateFlow<ScreeningDecision?> = _screeningDecision.asStateFlow()
    override val schedules: StateFlow<List<ScheduledCall>> = _schedules.asStateFlow()
    override val secretarySettings: StateFlow<SecretarySettings> = _secretarySettings.asStateFlow()
}

class RecordingNetworkLogSink : NetworkLogSink {
    val records: MutableList<NetworkCallRecord> = mutableListOf()

    override suspend fun record(record: NetworkCallRecord) {
        records += record
    }
}
