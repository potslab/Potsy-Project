package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.BenchmarkResult
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.InstalledModel
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.PulseFeed
import com.potslab.potsy.core.model.RecordingDetail
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TelephonyRoleState
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

// Узкие UI-контракты: feature/*-модули видят только их (docs/01 §3.3).

interface PulseRepository {
    val feed: StateFlow<PulseFeed>

    fun recordings(): Flow<List<RecordingSession>>

    suspend fun detail(recordingId: String): AppResult<RecordingDetail>

    suspend fun renameSpeaker(recordingId: String, from: String, to: String): AppResult<Unit>

    suspend fun rateDigestPoint(pointId: String, rating: Int)

    suspend fun togglePromise(promiseId: String)
}

interface StickerRepository {
    val stickers: StateFlow<List<Sticker>>

    val pendingCount: StateFlow<Int>

    fun byRecording(recordingId: String): Flow<List<Sticker>>

    suspend fun accept(id: String): AppResult<Sticker>

    suspend fun decline(id: String): AppResult<Sticker>

    suspend fun archive(id: String): AppResult<Sticker>

    suspend fun update(sticker: Sticker): AppResult<Sticker>

    suspend fun create(sticker: Sticker): AppResult<Sticker>
}

interface AgentRepository {
    val messages: StateFlow<List<ChatMessage>>

    val traces: StateFlow<List<ToolTrace>>

    val artifacts: StateFlow<List<ArtifactCard>>

    val turns: StateFlow<List<AgentTurn>>

    suspend fun appendUserMessage(text: String, turnId: String): ChatMessage

    /** Сохранить сообщение ассистента (например, финальный ответ хода). */
    suspend fun appendMessage(message: ChatMessage) = Unit

    /** Создать/обновить ход агента. */
    suspend fun upsertTurn(turn: AgentTurn) = Unit

    /** Создать/обновить трейс инструмента. */
    suspend fun upsertTrace(trace: ToolTrace) = Unit

    /** Создать/обновить артефакт хода. */
    suspend fun upsertArtifact(card: ArtifactCard) = Unit

    suspend fun clearHistory()
}

interface AiHubRepository {
    val routingProfile: StateFlow<RoutingProfile>

    val providers: StateFlow<List<OpenAiProvider>>

    val liteRtCatalog: StateFlow<List<LiteRtModelInfo>>

    val gigaAmCatalog: StateFlow<List<GigaAmVariant>>

    val piperCatalog: StateFlow<List<PiperVoice>>

    val downloads: StateFlow<Map<String, ModelDownloadState>>

    val installed: StateFlow<List<InstalledModel>>

    val benchmark: StateFlow<BenchmarkResult?>

    val sttSettings: StateFlow<SttSettings>

    val ttsSettings: StateFlow<TtsSettings>

    val vadSettings: StateFlow<VadSettings>

    val mainLlmConfig: StateFlow<LlmProviderConfig>

    val backgroundLlmConfig: StateFlow<LlmProviderConfig>

    val embeddingModel: StateFlow<String>

    val catalogQuery: StateFlow<String>

    suspend fun setRoutingProfile(profile: RoutingProfile)

    suspend fun addProvider(provider: OpenAiProvider): AppResult<Unit>

    suspend fun updateProvider(provider: OpenAiProvider): AppResult<Unit>

    suspend fun removeProvider(id: String)

    suspend fun testProvider(id: String): ProviderTestResult

    fun openAiModels(provider: OpenAiProvider): Flow<List<String>>

    suspend fun selectMainModel(providerId: String, model: String)

    suspend fun selectBackgroundModel(providerId: String, model: String)

    suspend fun startDownload(model: Any)

    suspend fun pauseDownload(modelId: String)

    suspend fun resumeDownload(model: Any)

    suspend fun deleteModel(modelId: String)

    suspend fun runBenchmark(modelId: String): BenchmarkResult

    suspend fun updateSttSettings(settings: SttSettings)

    suspend fun updateTtsSettings(settings: TtsSettings)

    suspend fun updateVadSettings(settings: VadSettings)

    suspend fun searchLiteRt(query: String)

    suspend fun filterPiper(lang: String?, quality: String?)

    suspend fun importLocalModel(uri: String, layer: ModelLayer): AppResult<InstalledModel>

    suspend fun previewVoice(voiceId: String)
}

interface CompanionRepository {
    val linkState: StateFlow<CompanionLinkState>

    val device: StateFlow<CompanionDevice?>

    val scanResults: StateFlow<List<CompanionDevice>>

    val preview: StateFlow<CompanionScreenPreview>

    val buttonProfile: StateFlow<CompanionButtonProfile>

    val brightness: StateFlow<Int>

    val screenTimeoutSec: StateFlow<Int>

    val events: Flow<BleEvent>

    suspend fun startScan()

    suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice>

    suspend fun forget()

    suspend fun updateConfig(
        profile: CompanionButtonProfile? = null,
        brightness: Int? = null,
        screenTimeoutSec: Int? = null,
    )

    suspend fun findDevice()

    suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame>

    suspend fun reboot()
}

interface TelephonyRepository {
    val roleState: StateFlow<TelephonyRoleState>

    val incomingCall: StateFlow<CallSession?>

    val activeCall: StateFlow<CallSession?>

    val transcript: StateFlow<List<CallTranscriptEntry>>

    val callLog: StateFlow<List<CallLogEntry>>

    val schedules: StateFlow<List<ScheduledCall>>

    val secretary: StateFlow<SecretarySettings>

    val contacts: StateFlow<List<Contact>>

    val screeningDecision: StateFlow<ScreeningDecision?>

    suspend fun prepareCall(draft: CallDraft): AppResult<CallSession>

    suspend fun confirmCall(id: String): AppResult<CallSession>

    suspend fun endCall(): AppResult<Unit>

    suspend fun intercept(): AppResult<Unit>

    suspend fun answerIncoming(id: String): AppResult<Unit>

    suspend fun declineIncoming(id: String): AppResult<Unit>

    suspend fun setHandsfree(enabled: Boolean): AppResult<Unit>

    suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit>

    suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String)

    suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall>

    suspend fun cancelScheduledCall(id: String): AppResult<Unit>

    suspend fun searchContacts(query: String): List<Contact>
}

interface SettingsRepository {
    val permissions: StateFlow<Map<ToolCategory, PermissionLevel>>

    val privacy: StateFlow<PrivacySettings>

    val mcpServers: StateFlow<List<McpServerConfig>>

    val mcpStatus: StateFlow<Map<String, McpServerStatus>>

    val networkLog: StateFlow<List<NetworkLogEntry>>

    val routingPolicy: StateFlow<RoutingPolicy>

    suspend fun setPermission(category: ToolCategory, level: PermissionLevel)

    suspend fun setAirGap(enabled: Boolean)

    suspend fun updatePrivacy(settings: PrivacySettings)

    suspend fun setMcpEnabled(serverId: String, enabled: Boolean)

    suspend fun addMcpServer(server: McpServerConfig): AppResult<McpServerConfig>

    suspend fun removeMcpServer(serverId: String)

    suspend fun clearNetworkLog()

    suspend fun setRoutingPolicy(policy: RoutingPolicy)

    suspend fun setBatteryOptimizationExempt(exempt: Boolean)
}
