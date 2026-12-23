package com.potslab.potsy.core.mock.repositories

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.mock.fixtures.AiFixtures
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.telephony.MockTelephonyGateway
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.BenchmarkResult
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.HfModelInfo
import com.potslab.potsy.core.model.InstalledModel
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TelephonyRoleState
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Демо-AI Hub: провайдеры, каталоги LiteRT/HF/GigaAM/Piper, симуляция загрузок,
 * бенчмарк и настройки STT/TTS/VAD. Ключи провайдеров пустые — демо не выходит в сеть.
 */
class MockAiHubRepository @Inject constructor(
    private val catalog: MockModelCatalogRepository,
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
    private val routing: MockRoutingState = MockRoutingState(),
) : AiHubRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val serverCounter = AtomicInteger(100)
    private val importCounter = AtomicInteger(0)
    private val resumedModels = ConcurrentHashMap<String, Any>()

    private val _providers = MutableStateFlow(AiFixtures.providers)
    private val _liteRtCatalog = MutableStateFlow(AiFixtures.liteRtCatalog)
    private val _gigaAmCatalog = MutableStateFlow(AiFixtures.gigaAmCatalog)
    private val _piperCatalog = MutableStateFlow(AiFixtures.piperCatalog)
    private val _benchmark = MutableStateFlow<BenchmarkResult?>(null)
    private val _sttSettings = MutableStateFlow(AiFixtures.sttSettings)
    private val _ttsSettings = MutableStateFlow(AiFixtures.ttsSettings)
    private val _vadSettings = MutableStateFlow(AiFixtures.vadSettings)
    private val _mainLlmConfig = MutableStateFlow(AiFixtures.mainLlmConfig)
    private val _backgroundLlmConfig = MutableStateFlow(AiFixtures.backgroundLlmConfig)
    private val _embeddingModel = MutableStateFlow("bge-small-ru-int8")
    private val _catalogQuery = MutableStateFlow("")
    private val _previewingVoice = MutableStateFlow<String?>(null)

    override val routingProfile: StateFlow<RoutingProfile> = routing.profile

    override val providers: StateFlow<List<OpenAiProvider>> = _providers.asStateFlow()

    override val liteRtCatalog: StateFlow<List<LiteRtModelInfo>> = _liteRtCatalog.asStateFlow()

    override val gigaAmCatalog: StateFlow<List<GigaAmVariant>> = _gigaAmCatalog.asStateFlow()

    override val piperCatalog: StateFlow<List<PiperVoice>> = _piperCatalog.asStateFlow()

    override val downloads: StateFlow<Map<String, ModelDownloadState>> = catalog.downloadsState

    override val installed: StateFlow<List<InstalledModel>> = catalog.installedState

    override val benchmark: StateFlow<BenchmarkResult?> = _benchmark.asStateFlow()

    override val sttSettings: StateFlow<SttSettings> = _sttSettings.asStateFlow()

    override val ttsSettings: StateFlow<TtsSettings> = _ttsSettings.asStateFlow()

    override val vadSettings: StateFlow<VadSettings> = _vadSettings.asStateFlow()

    override val mainLlmConfig: StateFlow<LlmProviderConfig> = _mainLlmConfig.asStateFlow()

    override val backgroundLlmConfig: StateFlow<LlmProviderConfig> = _backgroundLlmConfig.asStateFlow()

    override val embeddingModel: StateFlow<String> = _embeddingModel.asStateFlow()

    override val catalogQuery: StateFlow<String> = _catalogQuery.asStateFlow()

    val previewingVoice: StateFlow<String?> = _previewingVoice.asStateFlow()

    override suspend fun setRoutingProfile(profile: RoutingProfile) {
        routing.setProfile(profile)
        val current = routing.policy.value.profile
        _mainLlmConfig.update { it.copy(routingProfile = current) }
        _backgroundLlmConfig.update { it.copy(routingProfile = current) }
    }

    override suspend fun addProvider(provider: OpenAiProvider): AppResult<Unit> {
        if (provider.id.isBlank()) return AppResult.Error("Пустой идентификатор провайдера")
        if (provider.name.isBlank()) return AppResult.Error("Пустое имя провайдера")
        if (!isHttpUrl(provider.baseUrl)) return AppResult.Error("Некорректный baseUrl: ${provider.baseUrl}")
        delay(20)
        if (_providers.value.any { it.id == provider.id }) {
            return AppResult.Error("Провайдер уже существует: ${provider.id}")
        }
        _providers.update { it + provider }
        return AppResult.Success(Unit)
    }

    override suspend fun updateProvider(provider: OpenAiProvider): AppResult<Unit> {
        if (!isHttpUrl(provider.baseUrl)) return AppResult.Error("Некорректный baseUrl: ${provider.baseUrl}")
        delay(20)
        if (_providers.value.none { it.id == provider.id }) {
            return AppResult.Error("Провайдер не найден: ${provider.id}")
        }
        _providers.update { list -> list.map { if (it.id == provider.id) provider else it } }
        syncConfigsWithProvider(provider)
        return AppResult.Success(Unit)
    }

    override suspend fun removeProvider(id: String) {
        delay(20)
        _providers.update { list -> list.filterNot { it.id == id } }
        if (_mainLlmConfig.value.providerId == id) _mainLlmConfig.value = AiFixtures.mainLlmConfig
        if (_backgroundLlmConfig.value.providerId == id) _backgroundLlmConfig.value = AiFixtures.backgroundLlmConfig
    }

    override suspend fun testProvider(id: String): ProviderTestResult {
        delay(150)
        val provider = _providers.value.firstOrNull { it.id == id }
            ?: return ProviderTestResult(ok = false, latencyMs = 0, message = "Провайдер не найден: $id")
        if (!isHttpUrl(provider.baseUrl)) {
            return ProviderTestResult(ok = false, latencyMs = 12, message = "Некорректный baseUrl")
        }
        val isLocal = provider.baseUrl.contains("localhost") || provider.baseUrl.contains("127.0.0.1") || provider.baseUrl.contains("192.168.")
        return if (isLocal) {
            ProviderTestResult(ok = true, latencyMs = 42, message = "Локальный провайдер доступен", modelsFound = 2)
        } else if (provider.apiKey.isBlank()) {
            ProviderTestResult(ok = false, latencyMs = 24, message = "Нет API-ключа — добавьте ключ в защищённое хранилище", modelsFound = 0)
        } else {
            ProviderTestResult(ok = true, latencyMs = 640, message = "Соединение установлено", modelsFound = 3)
        }
    }

    override fun openAiModels(provider: OpenAiProvider): Flow<List<String>> =
        catalog.openAiModels(provider.baseUrl, provider.apiKey)

    override suspend fun selectMainModel(providerId: String, model: String) {
        val provider = _providers.value.firstOrNull { it.id == providerId }
        _mainLlmConfig.update { config ->
            if (provider == null) {
                config.copy(providerId = "local", providerName = "LiteRT-LM", model = model, localModelId = model)
            } else {
                config.copy(
                    providerId = providerId,
                    providerName = provider.name,
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    headers = provider.headers,
                    timeoutSec = provider.timeoutSec,
                    model = model,
                    localModelId = null,
                )
            }
        }
    }

    override suspend fun selectBackgroundModel(providerId: String, model: String) {
        val provider = _providers.value.firstOrNull { it.id == providerId }
        _backgroundLlmConfig.update { config ->
            if (provider == null) {
                config.copy(providerId = "local", providerName = "LiteRT-LM", model = model, localModelId = model)
            } else {
                config.copy(
                    providerId = providerId,
                    providerName = provider.name,
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    headers = provider.headers,
                    timeoutSec = provider.timeoutSec,
                    model = model,
                    localModelId = null,
                )
            }
        }
    }

    override suspend fun startDownload(model: Any) {
        val flow = downloadFlowFor(model) ?: return
        resumedModels[downloadKey(model)] = model
        scope.launch { flow.collect { /* побочный эффект: каталог обновляет downloads */ } }
    }

    override suspend fun pauseDownload(modelId: String) {
        catalog.pauseDownload(modelId)
    }

    override suspend fun resumeDownload(model: Any) {
        val target = resumedModels[downloadKey(model)] ?: model
        val flow = downloadFlowFor(target) ?: return
        scope.launch { flow.collect { /* продолжение с сохранённого прогресса */ } }
    }

    override suspend fun deleteModel(modelId: String) {
        scope.launch { catalog.deleteModel(modelId).collect { } }
    }

    override suspend fun runBenchmark(modelId: String): BenchmarkResult {
        delay(400)
        val liteRt = _liteRtCatalog.value.firstOrNull { it.id == modelId }
        val result =
            when (modelId) {
                "qwen3-1.7b" -> BenchmarkResult(modelId, ttftMs = 180, tokensPerSecond = 24.6f, ramMb = 2_400, backend = "NPU → GPU → CPU")
                "gemma3-1b" -> BenchmarkResult(modelId, ttftMs = 140, tokensPerSecond = 31.2f, ramMb = 1_800, backend = "NPU → GPU → CPU")
                "phi4-mini" -> BenchmarkResult(modelId, ttftMs = 320, tokensPerSecond = 14.8f, ramMb = 4_200, backend = "GPU → CPU")
                else -> BenchmarkResult(
                    modelId = modelId,
                    ttftMs = 220,
                    tokensPerSecond = 20.0f,
                    ramMb = liteRt?.ramRequiredMb ?: 2_400,
                    backend = liteRt?.backendLabel ?: "CPU",
                )
            }.copy(timestamp = clock.nowMillis())
        _benchmark.value = result
        return result
    }

    override suspend fun updateSttSettings(settings: SttSettings) {
        _sttSettings.value = settings
    }

    override suspend fun updateTtsSettings(settings: TtsSettings) {
        _ttsSettings.value = settings
    }

    override suspend fun updateVadSettings(settings: VadSettings) {
        _vadSettings.value = settings
    }

    override suspend fun searchLiteRt(query: String) {
        _catalogQuery.value = query
        delay(20)
        val q = query.trim().lowercase()
        _liteRtCatalog.value =
            AiFixtures.liteRtCatalog.filter { model ->
                q.isEmpty() ||
                    model.name.lowercase().contains(q) ||
                    model.hfRepo.lowercase().contains(q) ||
                    model.paramsLabel.lowercase().contains(q)
            }
    }

    override suspend fun filterPiper(lang: String?, quality: String?) {
        delay(20)
        _piperCatalog.value =
            AiFixtures.piperCatalog.filter { voice ->
                (lang.isNullOrBlank() || voice.lang.equals(lang, ignoreCase = true)) &&
                    (quality.isNullOrBlank() || voice.quality.equals(quality, ignoreCase = true))
            }
    }

    override suspend fun importLocalModel(uri: String, layer: ModelLayer): AppResult<InstalledModel> {
        delay(40)
        if (!uri.startsWith("content://") && !uri.startsWith("file://")) {
            return AppResult.Error("Неподдерживаемый URI: используйте content:// или file://")
        }
        val fileName = uri.substringAfterLast('/').ifBlank { "local-model.bin" }
        val id = "imported_${importCounter.incrementAndGet()}_${fileName.hashCode() and 0xFFFF}"
        val model =
            InstalledModel(
                id = id,
                name = fileName,
                layer = layer,
                sizeMb = 512,
                path = uri,
                installedAt = clock.nowMillis(),
                active = true,
            )
        catalog.addImported(model)
        return AppResult.Success(model)
    }

    override suspend fun previewVoice(voiceId: String) {
        val voice = _piperCatalog.value.firstOrNull { it.id == voiceId } ?: return
        _previewingVoice.value = voice.id
        delay(120)
        _previewingVoice.value = null
    }

    /** Демо-помощник: лог облачного/локального запроса для экрана приватности. */
    fun recordNetworkRequest(entry: NetworkLogEntry) {
        // Хранилище сетевого лога живёт в MockSettingsRepository; метод оставлен для K3-интеграции.
    }

    private fun downloadFlowFor(model: Any): Flow<ModelDownloadState>? =
        when (model) {
            is LiteRtModelInfo -> catalog.downloadLiteRt(model)
            is GigaAmVariant -> catalog.downloadGigaAm(model)
            is PiperVoice -> catalog.downloadPiper(model)
            is HfModelInfo ->
                AiFixtures.liteRtCatalog.firstOrNull { it.id == model.id }?.let { catalog.downloadLiteRt(it) }
            else -> null
        }

    private fun downloadKey(model: Any): String =
        when (model) {
            is LiteRtModelInfo -> model.id
            is GigaAmVariant -> model.id
            is PiperVoice -> model.id
            is HfModelInfo -> model.id
            else -> model.toString()
        }

    private fun syncConfigsWithProvider(provider: OpenAiProvider) {
        _mainLlmConfig.update { config ->
            if (config.providerId == provider.id) {
                config.copy(
                    providerName = provider.name,
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    headers = provider.headers,
                    timeoutSec = provider.timeoutSec,
                )
            } else {
                config
            }
        }
        _backgroundLlmConfig.update { config ->
            if (config.providerId == provider.id) {
                config.copy(
                    providerName = provider.name,
                    baseUrl = provider.baseUrl,
                    apiKey = provider.apiKey,
                    headers = provider.headers,
                    timeoutSec = provider.timeoutSec,
                )
            } else {
                config
            }
        }
    }

    private fun isHttpUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")
}

/** Демо-репозиторий телефонии: обёртка над шлюзом с кэшем журнала и контактов. */
class MockTelephonyRepository @Inject constructor(
    private val gateway: MockTelephonyGateway,
    private val dispatchers: DispatcherProvider,
    private val clock: ClockProvider,
) : TelephonyRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val _callLog = MutableStateFlow(SystemFixtures.callLog)
    private val _contacts = MutableStateFlow(SystemFixtures.contacts)

    init {
        scope.launch { gateway.callLog().collect { _callLog.value = it } }
        scope.launch { gateway.contacts("").collect { _contacts.value = it } }
    }

    override val roleState: StateFlow<TelephonyRoleState> = gateway.roleState()

    override val incomingCall: StateFlow<CallSession?> = gateway.incomingCall

    override val activeCall: StateFlow<CallSession?> = gateway.activeCall

    override val transcript: StateFlow<List<CallTranscriptEntry>> = gateway.callTranscript

    override val callLog: StateFlow<List<CallLogEntry>> = _callLog.asStateFlow()

    override val schedules: StateFlow<List<ScheduledCall>> = gateway.schedules

    override val secretary: StateFlow<SecretarySettings> = gateway.secretarySettings

    override val contacts: StateFlow<List<Contact>> = _contacts.asStateFlow()

    override val screeningDecision: StateFlow<ScreeningDecision?> = gateway.screeningDecision

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> = gateway.prepareCall(draft)

    override suspend fun confirmCall(id: String): AppResult<CallSession> = gateway.confirmCall(id)

    override suspend fun endCall(): AppResult<Unit> = gateway.endCall()

    override suspend fun intercept(): AppResult<Unit> = gateway.intercept()

    override suspend fun answerIncoming(id: String): AppResult<Unit> = gateway.answerCall(id)

    override suspend fun declineIncoming(id: String): AppResult<Unit> = gateway.declineCall(id)

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> = gateway.setHandsfree(enabled)

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> = gateway.setAudioRoute(route)

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) =
        gateway.setBusyAutoAnswer(enabled, greeting)

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> = gateway.scheduleCall(request)

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> = gateway.cancelScheduledCall(id)

    override suspend fun searchContacts(query: String): List<Contact> {
        delay(30)
        val q = query.trim().lowercase()
        if (q.isEmpty()) return _contacts.value
        return _contacts.value.filter {
            it.name.lowercase().contains(q) ||
                it.phoneNumber.contains(q) ||
                it.organization.orEmpty().lowercase().contains(q)
        }
    }

    fun cancelScope() {
        scope.cancel()
    }
}

/** Демо-настройки: права инструментов, приватность/Air-Gap, MCP-серверы, сетевой лог. */
class MockSettingsRepository @Inject constructor(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
    private val routing: MockRoutingState = MockRoutingState(),
) : SettingsRepository {

    private val _permissions = MutableStateFlow(SystemFixtures.defaultPermissions)
    private val _privacy = MutableStateFlow(SystemFixtures.privacySettings)
    private val _mcpServers = MutableStateFlow(SystemFixtures.mcpServers)
    private val _mcpStatus = MutableStateFlow(SystemFixtures.mcpStatuses)
    private val _networkLog = MutableStateFlow(SystemFixtures.networkLog)

    init {
        // Зеркало политики в приватность: Air-Gap ⇔ профиль AIR_GAP, allowCloudFallback ⇔ fallbackToCloud.
        routing.addListener { policy ->
            val airGap = policy.profile == RoutingProfile.AIR_GAP
            _privacy.update { current ->
                if (current.airGap == airGap && current.allowCloudFallback == policy.fallbackToCloud) {
                    current
                } else {
                    current.copy(airGap = airGap, allowCloudFallback = policy.fallbackToCloud)
                }
            }
        }
    }

    override val permissions: StateFlow<Map<ToolCategory, PermissionLevel>> = _permissions.asStateFlow()

    override val privacy: StateFlow<PrivacySettings> = _privacy.asStateFlow()

    override val mcpServers: StateFlow<List<McpServerConfig>> = _mcpServers.asStateFlow()

    override val mcpStatus: StateFlow<Map<String, McpServerStatus>> = _mcpStatus.asStateFlow()

    override val networkLog: StateFlow<List<NetworkLogEntry>> = _networkLog.asStateFlow()

    override val routingPolicy: StateFlow<RoutingPolicy> = routing.policy

    override suspend fun setPermission(category: ToolCategory, level: PermissionLevel) {
        _permissions.update { it + (category to level) }
    }

    override suspend fun setAirGap(enabled: Boolean) {
        val current = routing.policy.value
        val nextPolicy =
            if (enabled) {
                current.copy(profile = RoutingProfile.AIR_GAP, allowCloud = false, fallbackToCloud = false)
            } else {
                current.copy(profile = RoutingProfile.LOCAL_CLOUD, allowCloud = true, fallbackToCloud = true)
            }
        routing.setPolicy(nextPolicy)
        val entry =
            NetworkLogEntry(
                id = "nl_airgap_${clock.nowMillis()}",
                timestamp = clock.nowMillis(),
                host = "local",
                method = "SYSTEM",
                path = "/airgap",
                provider = "Potsy",
                purpose = if (enabled) "Air-Gap включён: облачные маршруты заблокированы" else "Air-Gap выключен: облачные маршруты разрешены",
            )
        _networkLog.update { listOf(entry) + it }
    }

    override suspend fun updatePrivacy(settings: PrivacySettings) {
        val previous = _privacy.value
        _privacy.value = settings
        when {
            settings.airGap != previous.airGap -> setAirGap(settings.airGap)
            settings.allowCloudFallback != previous.allowCloudFallback ->
                routing.setPolicy(routing.policy.value.copy(fallbackToCloud = settings.allowCloudFallback))
        }
    }

    override suspend fun setMcpEnabled(serverId: String, enabled: Boolean) {
        val exists = _mcpServers.value.any { it.id == serverId }
        if (!exists) return
        _mcpServers.update { list -> list.map { if (it.id == serverId) it.copy(enabled = enabled) else it } }
        _mcpStatus.update { map ->
            val current = map[serverId] ?: McpServerStatus(serverId)
            map + (serverId to current.copy(connected = enabled, message = if (enabled) "включён" else "выключен"))
        }
    }

    override suspend fun addMcpServer(server: McpServerConfig): AppResult<McpServerConfig> {
        if (!server.url.startsWith("http://") && !server.url.startsWith("https://")) {
            return AppResult.Error("Некорректный URL MCP-сервера: ${server.url}")
        }
        if (_mcpServers.value.any { it.id == server.id || it.name == server.name }) {
            return AppResult.Error("MCP-сервер уже существует: ${server.id}")
        }
        val created = server.copy(lastConnectedAt = if (server.enabled) clock.nowMillis() else server.lastConnectedAt)
        _mcpServers.update { it + created }
        _mcpStatus.update {
            it + (
                created.id to
                    McpServerStatus(
                        serverId = created.id,
                        connected = created.enabled,
                        toolCount = created.tools.size,
                        message = if (created.enabled) "включён" else "выключен",
                    )
                )
        }
        return AppResult.Success(created)
    }

    override suspend fun removeMcpServer(serverId: String) {
        _mcpServers.update { list -> list.filterNot { it.id == serverId } }
        _mcpStatus.update { it - serverId }
    }

    override suspend fun clearNetworkLog() {
        _networkLog.value = emptyList()
    }

    override suspend fun setRoutingPolicy(policy: RoutingPolicy) {
        routing.setPolicy(policy)
    }

    override suspend fun setBatteryOptimizationExempt(exempt: Boolean) {
        _privacy.update { it.copy(batteryOptimizationExempt = exempt) }
    }

    /** Демо-помощник: добавить запись в сетевой лог (для K3-интеграции с экраном приватности). */
    fun logNetworkRequest(entry: NetworkLogEntry) {
        _networkLog.update { listOf(entry) + it }
    }
}
