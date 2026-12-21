package com.potslab.potsy.di

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.*
import com.potslab.potsy.core.model.*
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * Заглушки production-движков (flavor `prod`): каждый метод падает с
 * NotImplementedError("подключить движок: ...") до подключения реальных SDK.
 */
private fun prodEngine(what: String): Nothing = throw NotImplementedError("подключить движок: $what")

class ProdLlmProvider @Inject constructor() : LlmProvider {
    override fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent> = prodEngine("LLM (LiteRT-LM / OpenAI-compatible)")

    override suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult =
        prodEngine("LLM (проверка соединения)")

    override suspend fun listModels(config: LlmProviderConfig): List<String> = prodEngine("LLM (каталог моделей)")
}

class ProdEmbeddingProvider @Inject constructor() : EmbeddingProvider {
    override suspend fun embed(texts: List<String>): List<FloatArray> = prodEngine("эмбеддинги (LiteRT/ONNX)")

    override suspend fun dimension(): Int = prodEngine("эмбеддинги (размерность)")
}

class ProdSttProvider @Inject constructor() : SttProvider {
    override fun startStreaming(settings: SttSettings, recordingId: String): Flow<SttEvent> =
        prodEngine("STT GigaAM-v4 (поток)")

    override fun transcribeFile(uri: String, settings: SttSettings): Flow<SttEvent> =
        prodEngine("STT GigaAM-v4 (файл)")

    override suspend fun diarize(segments: List<TranscriptSegment>): List<TranscriptSegment> =
        prodEngine("диаризация STT")
}

class ProdTtsProvider @Inject constructor() : TtsProvider {
    override fun synthesize(text: String, voice: PiperVoice?, speed: Float): Flow<AudioChunk> =
        prodEngine("TTS Piper")

    override suspend fun preview(voice: PiperVoice): AudioChunk = prodEngine("TTS Piper (превью голоса)")
}

class ProdModelCatalogRepository @Inject constructor() : ModelCatalogRepository {
    override fun openAiModels(baseUrl: String, apiKey: String): Flow<List<String>> =
        prodEngine("каталог моделей OpenAI-compatible")

    override fun liteRtCatalog(query: String): Flow<List<LiteRtModelInfo>> = prodEngine("каталог LiteRT-LM")

    override fun downloadLiteRt(model: LiteRtModelInfo): Flow<ModelDownloadState> = prodEngine("загрузчик LiteRT-LM")

    override fun gigaAmCatalog(): Flow<List<GigaAmVariant>> = prodEngine("каталог GigaAM-v4")

    override fun downloadGigaAm(variant: GigaAmVariant): Flow<ModelDownloadState> = prodEngine("загрузчик GigaAM-v4")

    override fun piperCatalog(lang: String?, quality: String?): Flow<List<PiperVoice>> = prodEngine("каталог Piper")

    override fun downloadPiper(voice: PiperVoice): Flow<ModelDownloadState> = prodEngine("загрузчик Piper")

    override fun installedModels(): Flow<List<InstalledModel>> = prodEngine("реестр установленных моделей")

    override fun deleteModel(modelId: String): Flow<ModelDownloadState> = prodEngine("удаление модели")

    override fun downloadStates(): Flow<Map<String, ModelDownloadState>> = prodEngine("состояния загрузок")

    override fun pauseDownload(modelId: String): Unit = prodEngine("пауза загрузки")
}

class ProdAgentOrchestrator @Inject constructor() : AgentOrchestrator {
    override fun send(text: String, chips: List<ContextChip>): Flow<AgentEvent> = prodEngine("оркестратор агента")

    override fun confirmTool(callId: String): Flow<AgentEvent> = prodEngine("агент (подтверждение инструмента)")

    override fun cancelTurn(turnId: String): Unit = prodEngine("агент (отмена хода)")

    override fun askAbout(recordingId: String): Flow<AgentEvent> = prodEngine("агент (вопрос по записи)")

    override fun activeProfile(): RoutingProfile = prodEngine("оркестратор агента (профиль маршрутизации)")
}

class ProdMcpClient @Inject constructor() : McpClient {
    override val status: StateFlow<Map<String, McpServerStatus>> get() = prodEngine("MCP-клиент")

    override suspend fun connect(server: McpServerConfig): AppResult<Unit> = prodEngine("MCP-клиент (подключение)")

    override suspend fun disconnect(serverId: String) = prodEngine("MCP-клиент (отключение)")

    override suspend fun listTools(server: McpServerConfig): List<McpTool> = prodEngine("MCP-клиент (инструменты)")

    override suspend fun callTool(server: McpServerConfig, tool: String, args: Map<String, String>): AppResult<String> =
        prodEngine("MCP-клиент (вызов инструмента)")
}

class ProdDeviceTools @Inject constructor() : DeviceTools {
    override fun definitions(): List<ToolDefinition> = prodEngine("встроенные инструменты агента")

    override suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult =
        prodEngine("встроенные инструменты агента (выполнение)")
}

class ProdVaultRepository @Inject constructor() : VaultRepository {
    override suspend fun connectTree(uri: String): AppResult<VaultFolder> = prodEngine("Vault (SAF-дерево)")

    override fun tree(): Flow<List<VaultNode>> = prodEngine("Vault (дерево)")

    override suspend fun read(path: String): AppResult<VaultDocument> = prodEngine("Vault (чтение)")

    override suspend fun write(path: String, content: String): AppResult<VaultDocument> = prodEngine("Vault (запись)")

    override suspend fun create(path: String, content: String): AppResult<VaultNode> = prodEngine("Vault (создание)")

    override suspend fun rename(path: String, newName: String): AppResult<VaultNode> = prodEngine("Vault (переименование)")

    override suspend fun delete(path: String): AppResult<Unit> = prodEngine("Vault (удаление)")

    override fun links(): Flow<List<VaultEdge>> = prodEngine("Vault (граф ссылок)")

    override suspend fun search(query: String, mode: SearchMode): List<RagHit> = prodEngine("Vault (поиск)")

    override fun documents(): Flow<List<VaultDocument>> = prodEngine("Vault (документы)")
}

class ProdRagEngine @Inject constructor() : RagEngine {
    override val indexStatus: StateFlow<IndexStatus> get() = prodEngine("RAG-индекс")

    override suspend fun indexVault(): Int = prodEngine("RAG (индексация)")

    override suspend fun hybridSearch(query: String, k: Int): List<RagHit> = prodEngine("RAG (гибридный поиск)")
}

class ProdAudioPipelineService @Inject constructor() : AudioPipelineService {
    override val state: StateFlow<AudioPipelineState> get() = prodEngine("аудио-пайплайн")

    override val recentLevels: StateFlow<AudioLevel> get() = prodEngine("аудио-пайплайн (уровни)")

    override val events: Flow<CaptureEvent> get() = prodEngine("аудио-пайплайн (события захвата)")

    override fun startCapture(source: RecordingSource): Unit = prodEngine("аудио-пайплайн (захват)")

    override fun stopCapture(): Unit = prodEngine("аудио-пайплайн (остановка)")
}

class ProdCompanionBleClient @Inject constructor() : CompanionBleClient {
    override val state: StateFlow<CompanionLinkState> get() = prodEngine("BLE-клиент компаньона")

    override val device: StateFlow<CompanionDevice?> get() = prodEngine("BLE-клиент компаньона (устройство)")

    override val scanResults: StateFlow<List<CompanionDevice>> get() = prodEngine("BLE-клиент компаньона (скан)")

    override val events: Flow<BleEvent> get() = prodEngine("BLE-клиент компаньона (события)")

    override val lastPreview: StateFlow<CompanionScreenPreview> get() = prodEngine("BLE-клиент компаньона (превью)")

    override suspend fun scan(): List<CompanionDevice> = prodEngine("BLE-клиент компаньона (скан)")

    override suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice> = prodEngine("BLE-клиент компаньона (спаривание)")

    override suspend fun forget() = prodEngine("BLE-клиент компаньона (отвязка)")

    override fun sendUiState(preview: CompanionScreenPreview): Unit = prodEngine("BLE-клиент компаньона (UI_STATE)")

    override suspend fun sendChat(text: String, fromUser: Boolean) = prodEngine("BLE-клиент компаньона (CHAT_STREAM)")

    override suspend fun sendStickerAlert(sticker: Sticker) = prodEngine("BLE-клиент компаньона (STICKER_ALERT)")

    override suspend fun sendCallState(call: CallSession) = prodEngine("BLE-клиент компаньона (состояние звонка)")

    override suspend fun updateConfig(profile: CompanionButtonProfile, brightness: Int, screenTimeoutSec: Int, theme: String) =
        prodEngine("BLE-клиент компаньона (конфиг)")

    override suspend fun findDevice() = prodEngine("BLE-клиент компаньона (поиск устройства)")

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> = prodEngine("BLE-клиент компаньона (OTA info)")

    override suspend fun rebootDevice(): AppResult<Unit> = prodEngine("BLE-клиент компаньона (reboot)")
}

class ProdTelephonyGateway @Inject constructor() : TelephonyGateway {
    override fun roleState(): StateFlow<TelephonyRoleState> = prodEngine("телефония (роли)")

    override fun callLog(): Flow<List<CallLogEntry>> = prodEngine("телефония (журнал звонков)")

    override fun contacts(query: String): Flow<List<Contact>> = prodEngine("телефония (контакты)")

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> = prodEngine("телефония (подготовка звонка)")

    override suspend fun confirmCall(id: String): AppResult<CallSession> = prodEngine("телефония (SIP/SIM звонок)")

    override suspend fun endCall(): AppResult<Unit> = prodEngine("телефония (завершение звонка)")

    override suspend fun intercept(): AppResult<Unit> = prodEngine("телефония (перехват)")

    override suspend fun answerCall(id: String): AppResult<Unit> = prodEngine("телефония (ответ на входящий)")

    override suspend fun declineCall(id: String): AppResult<Unit> = prodEngine("телефония (отклонение входящего)")

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> = prodEngine("телефония (handsfree ESP32)")

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> = prodEngine("телефония (маршрут аудио)")

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) =
        prodEngine("телефония (секретарь «Занят»)")

    override suspend fun setSecretarySettings(settings: SecretarySettings) = prodEngine("телефония (настройки секретаря)")

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> =
        prodEngine("телефония (расписание звонков)")

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> = prodEngine("телефония (отмена расписания)")

    override suspend fun simulateIncomingCall(party: CallParty, mode: CallMode): CallSession? =
        prodEngine("телефония (CallScreeningService)")

    override val incomingCall: StateFlow<CallSession?> get() = prodEngine("телефония (входящий звонок)")

    override val activeCall: StateFlow<CallSession?> get() = prodEngine("телефония (активный звонок)")

    override val callTranscript: StateFlow<List<CallTranscriptEntry>> get() = prodEngine("телефония (транскрипт звонка)")

    override val screeningDecision: StateFlow<ScreeningDecision?> get() = prodEngine("телефония (решение скрининга)")

    override val schedules: StateFlow<List<ScheduledCall>> get() = prodEngine("телефония (расписания)")

    override val secretarySettings: StateFlow<SecretarySettings> get() = prodEngine("телефония (секретарь)")
}

class ProdPulseRepository @Inject constructor() : PulseRepository {
    override val feed: StateFlow<PulseFeed> get() = prodEngine("Pulse (репозиторий)")

    override fun recordings(): Flow<List<RecordingSession>> = prodEngine("Pulse (записи)")

    override suspend fun detail(recordingId: String): AppResult<RecordingDetail> = prodEngine("Pulse (детали записи)")

    override suspend fun renameSpeaker(recordingId: String, from: String, to: String): AppResult<Unit> =
        prodEngine("Pulse (переименование спикера)")

    override suspend fun rateDigestPoint(pointId: String, rating: Int) = prodEngine("Pulse (оценка пункта дайджеста)")

    override suspend fun togglePromise(promiseId: String) = prodEngine("Pulse (обещания)")
}

class ProdStickerRepository @Inject constructor() : StickerRepository {
    override val stickers: StateFlow<List<Sticker>> get() = prodEngine("Stickers (репозиторий)")

    override val pendingCount: StateFlow<Int> get() = prodEngine("Stickers (счётчик ожидающих)")

    override fun byRecording(recordingId: String): Flow<List<Sticker>> = prodEngine("Stickers (по записи)")

    override suspend fun accept(id: String): AppResult<Sticker> = prodEngine("Stickers (принять)")

    override suspend fun decline(id: String): AppResult<Sticker> = prodEngine("Stickers (отклонить)")

    override suspend fun archive(id: String): AppResult<Sticker> = prodEngine("Stickers (архив)")

    override suspend fun update(sticker: Sticker): AppResult<Sticker> = prodEngine("Stickers (обновить)")

    override suspend fun create(sticker: Sticker): AppResult<Sticker> = prodEngine("Stickers (создать)")
}

class ProdAgentRepository @Inject constructor() : AgentRepository {
    override val messages: StateFlow<List<ChatMessage>> get() = prodEngine("история агента (сообщения)")

    override val traces: StateFlow<List<ToolTrace>> get() = prodEngine("история агента (трейсы)")

    override val artifacts: StateFlow<List<ArtifactCard>> get() = prodEngine("история агента (артефакты)")

    override val turns: StateFlow<List<AgentTurn>> get() = prodEngine("история агента (ходы)")

    override suspend fun appendUserMessage(text: String, turnId: String): ChatMessage =
        prodEngine("история агента (добавление сообщения)")

    override suspend fun clearHistory() = prodEngine("история агента (очистка)")
}

class ProdAiHubRepository @Inject constructor() : AiHubRepository {
    override val routingProfile: StateFlow<RoutingProfile> get() = prodEngine("AI Hub (профиль маршрутизации)")

    override val providers: StateFlow<List<OpenAiProvider>> get() = prodEngine("AI Hub (провайдеры)")

    override val liteRtCatalog: StateFlow<List<LiteRtModelInfo>> get() = prodEngine("AI Hub (каталог LiteRT)")

    override val gigaAmCatalog: StateFlow<List<GigaAmVariant>> get() = prodEngine("AI Hub (каталог GigaAM)")

    override val piperCatalog: StateFlow<List<PiperVoice>> get() = prodEngine("AI Hub (каталог Piper)")

    override val downloads: StateFlow<Map<String, ModelDownloadState>> get() = prodEngine("AI Hub (загрузки)")

    override val installed: StateFlow<List<InstalledModel>> get() = prodEngine("AI Hub (установленные модели)")

    override val benchmark: StateFlow<BenchmarkResult?> get() = prodEngine("AI Hub (бенчмарк)")

    override val sttSettings: StateFlow<SttSettings> get() = prodEngine("AI Hub (настройки STT)")

    override val ttsSettings: StateFlow<TtsSettings> get() = prodEngine("AI Hub (настройки TTS)")

    override val vadSettings: StateFlow<VadSettings> get() = prodEngine("AI Hub (настройки VAD)")

    override val mainLlmConfig: StateFlow<LlmProviderConfig> get() = prodEngine("AI Hub (основная LLM)")

    override val backgroundLlmConfig: StateFlow<LlmProviderConfig> get() = prodEngine("AI Hub (фоновая LLM)")

    override val embeddingModel: StateFlow<String> get() = prodEngine("AI Hub (модель эмбеддингов)")

    override val catalogQuery: StateFlow<String> get() = prodEngine("AI Hub (поиск по каталогу)")

    override suspend fun setRoutingProfile(profile: RoutingProfile) = prodEngine("AI Hub (маршрутизация)")

    override suspend fun addProvider(provider: OpenAiProvider): AppResult<Unit> = prodEngine("AI Hub (провайдеры)")

    override suspend fun updateProvider(provider: OpenAiProvider): AppResult<Unit> = prodEngine("AI Hub (провайдеры)")

    override suspend fun removeProvider(id: String) = prodEngine("AI Hub (провайдеры)")

    override suspend fun testProvider(id: String): ProviderTestResult = prodEngine("AI Hub (проверка провайдера)")

    override fun openAiModels(provider: OpenAiProvider): Flow<List<String>> = prodEngine("AI Hub (каталог провайдера)")

    override suspend fun selectMainModel(providerId: String, model: String) = prodEngine("AI Hub (выбор основной LLM)")

    override suspend fun selectBackgroundModel(providerId: String, model: String) =
        prodEngine("AI Hub (выбор фоновой LLM)")

    override suspend fun startDownload(model: Any) = prodEngine("AI Hub (загрузка модели)")

    override suspend fun pauseDownload(modelId: String) = prodEngine("AI Hub (пауза загрузки)")

    override suspend fun resumeDownload(model: Any) = prodEngine("AI Hub (продолжение загрузки)")

    override suspend fun deleteModel(modelId: String) = prodEngine("AI Hub (удаление модели)")

    override suspend fun runBenchmark(modelId: String): BenchmarkResult = prodEngine("AI Hub (бенчмарк)")

    override suspend fun updateSttSettings(settings: SttSettings) = prodEngine("AI Hub (настройки STT)")

    override suspend fun updateTtsSettings(settings: TtsSettings) = prodEngine("AI Hub (настройки TTS)")

    override suspend fun updateVadSettings(settings: VadSettings) = prodEngine("AI Hub (настройки VAD)")

    override suspend fun searchLiteRt(query: String) = prodEngine("AI Hub (поиск LiteRT)")

    override suspend fun filterPiper(lang: String?, quality: String?) = prodEngine("AI Hub (фильтр Piper)")

    override suspend fun importLocalModel(uri: String, layer: ModelLayer): AppResult<InstalledModel> =
        prodEngine("AI Hub (импорт локальной модели)")

    override suspend fun previewVoice(voiceId: String) = prodEngine("AI Hub (превью голоса)")
}

class ProdCompanionRepository @Inject constructor() : CompanionRepository {
    override val linkState: StateFlow<CompanionLinkState> get() = prodEngine("компаньон (состояние связи)")

    override val device: StateFlow<CompanionDevice?> get() = prodEngine("компаньон (устройство)")

    override val scanResults: StateFlow<List<CompanionDevice>> get() = prodEngine("компаньон (скан)")

    override val preview: StateFlow<CompanionScreenPreview> get() = prodEngine("компаньон (превью экрана)")

    override val buttonProfile: StateFlow<CompanionButtonProfile> get() = prodEngine("компаньон (профиль кнопок)")

    override val brightness: StateFlow<Int> get() = prodEngine("компаньон (яркость)")

    override val screenTimeoutSec: StateFlow<Int> get() = prodEngine("компаньон (таймаут экрана)")

    override val events: Flow<BleEvent> get() = prodEngine("компаньон (события BLE)")

    override suspend fun startScan() = prodEngine("компаньон (скан)")

    override suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice> =
        prodEngine("компаньон (спаривание)")

    override suspend fun forget() = prodEngine("компаньон (отвязка)")

    override suspend fun updateConfig(profile: CompanionButtonProfile?, brightness: Int?, screenTimeoutSec: Int?) =
        prodEngine("компаньон (конфиг)")

    override suspend fun findDevice() = prodEngine("компаньон (поиск устройства)")

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> = prodEngine("компаньон (OTA info)")

    override suspend fun reboot() = prodEngine("компаньон (reboot)")
}

class ProdTelephonyRepository @Inject constructor() : TelephonyRepository {
    override val roleState: StateFlow<TelephonyRoleState> get() = prodEngine("телефония (роли)")

    override val incomingCall: StateFlow<CallSession?> get() = prodEngine("телефония (входящий звонок)")

    override val activeCall: StateFlow<CallSession?> get() = prodEngine("телефония (активный звонок)")

    override val transcript: StateFlow<List<CallTranscriptEntry>> get() = prodEngine("телефония (транскрипт)")

    override val callLog: StateFlow<List<CallLogEntry>> get() = prodEngine("телефония (журнал)")

    override val schedules: StateFlow<List<ScheduledCall>> get() = prodEngine("телефония (расписания)")

    override val secretary: StateFlow<SecretarySettings> get() = prodEngine("телефония (секретарь)")

    override val contacts: StateFlow<List<Contact>> get() = prodEngine("телефония (контакты)")

    override val screeningDecision: StateFlow<ScreeningDecision?> get() = prodEngine("телефония (скрининг)")

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> = prodEngine("телефония (подготовка звонка)")

    override suspend fun confirmCall(id: String): AppResult<CallSession> = prodEngine("телефония (звонок)")

    override suspend fun endCall(): AppResult<Unit> = prodEngine("телефония (завершение)")

    override suspend fun intercept(): AppResult<Unit> = prodEngine("телефония (перехват)")

    override suspend fun answerIncoming(id: String): AppResult<Unit> = prodEngine("телефония (ответ)")

    override suspend fun declineIncoming(id: String): AppResult<Unit> = prodEngine("телефония (отклонение)")

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> = prodEngine("телефония (handsfree)")

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> = prodEngine("телефония (маршрут аудио)")

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) = prodEngine("телефония (секретарь)")

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> = prodEngine("телефония (расписание)")

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> = prodEngine("телефония (отмена расписания)")

    override suspend fun searchContacts(query: String): List<Contact> = prodEngine("телефония (контакты)")
}

class ProdSettingsRepository @Inject constructor() : SettingsRepository {
    override val permissions: StateFlow<Map<ToolCategory, PermissionLevel>> get() = prodEngine("настройки (права инструментов)")

    override val privacy: StateFlow<PrivacySettings> get() = prodEngine("настройки (приватность)")

    override val mcpServers: StateFlow<List<McpServerConfig>> get() = prodEngine("настройки (MCP-серверы)")

    override val mcpStatus: StateFlow<Map<String, McpServerStatus>> get() = prodEngine("настройки (статус MCP)")

    override val networkLog: StateFlow<List<NetworkLogEntry>> get() = prodEngine("настройки (сетевой лог)")

    override val routingPolicy: StateFlow<RoutingPolicy> get() = prodEngine("настройки (маршрутизация)")

    override suspend fun setPermission(category: ToolCategory, level: PermissionLevel) =
        prodEngine("настройки (права инструментов)")

    override suspend fun setAirGap(enabled: Boolean) = prodEngine("настройки (Air-Gap)")

    override suspend fun updatePrivacy(settings: PrivacySettings) = prodEngine("настройки (приватность)")

    override suspend fun setMcpEnabled(serverId: String, enabled: Boolean) = prodEngine("настройки (MCP)")

    override suspend fun addMcpServer(server: McpServerConfig): AppResult<McpServerConfig> =
        prodEngine("настройки (MCP-серверы)")

    override suspend fun removeMcpServer(serverId: String) = prodEngine("настройки (MCP-серверы)")

    override suspend fun clearNetworkLog() = prodEngine("настройки (сетевой лог)")

    override suspend fun setRoutingPolicy(policy: RoutingPolicy) = prodEngine("настройки (маршрутизация)")

    override suspend fun setBatteryOptimizationExempt(exempt: Boolean) = prodEngine("настройки (батарея)")
}
