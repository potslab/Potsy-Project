package com.potslab.potsy.feature.aihub

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.model.BenchmarkResult
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.InstalledModel
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SttEngine
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsEngine
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние AI Hub: профили маршрутизации, провайдеры, локальные модели STT/TTS/LLM. */
data class AiHubUiState(
    val section: Int = 0,
    val routingProfile: RoutingProfile = RoutingProfile.HYBRID,
    val providers: List<OpenAiProvider> = emptyList(),
    val providerDraft: OpenAiProvider? = null,
    val providerDraftHeaders: String = "",
    val providerDraftIsNew: Boolean = false,
    val providerTestResults: Map<String, ProviderTestResult> = emptyMap(),
    val testingProviderId: String? = null,
    val providerModels: Map<String, List<String>> = emptyMap(),
    val modelsProviderId: String? = null,
    val liteRtCatalog: List<LiteRtModelInfo> = emptyList(),
    val catalogQuery: String = "",
    val hfToken: String = "",
    val safImportUri: String = "",
    val backendAuto: Boolean = true,
    val contextTokens: Int = 4096,
    val temperature: Float = 0.4f,
    val autoUnload: Boolean = true,
    val downloads: Map<String, ModelDownloadState> = emptyMap(),
    val installed: List<InstalledModel> = emptyList(),
    val benchmark: BenchmarkResult? = null,
    val benchmarkingId: String? = null,
    val embeddingModel: String = "",
    val gigaAmCatalog: List<GigaAmVariant> = emptyList(),
    val piperCatalog: List<PiperVoice> = emptyList(),
    val piperLang: String? = null,
    val piperQuality: String? = null,
    val previewingVoice: String? = null,
    val sttSettings: SttSettings = SttSettings(),
    val ttsSettings: TtsSettings = TtsSettings(),
    val vadSettings: VadSettings = VadSettings(),
    val mainConfig: LlmProviderConfig = LlmProviderConfig(),
    val backgroundConfig: LlmProviderConfig = LlmProviderConfig(),
    val message: String? = null,
) {
    companion object {
        /** Короткие подписи вкладок: 6 секций помещаются в одну строку NeonTabRow на 411dp. */
        val SECTIONS = listOf("Профили", "LLM", "LiteRT", "Векторы", "STT", "TTS")
    }
}

/**
 * ViewModel AI Hub: 4 профиля маршрутизации, OpenAI-compatible провайдеры с тестом и
 * выбором моделей Main/Background, LiteRT-LM (SAF-импорт, HF-браузер, загрузки, SHA-256,
 * бенчмарк), Embeddings, STT GigaAM-v4 и TTS Piper.
 */
class AiHubViewModel(
    private val repository: AiHubRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(AiHubUiState())
    val uiState: StateFlow<AiHubUiState> = _ui.asStateFlow()

    private val downloadTargets = mutableMapOf<String, Any>()

    init {
        viewModelScope.launch { repository.routingProfile.collect { p -> _ui.update { it.copy(routingProfile = p) } } }
        viewModelScope.launch { repository.providers.collect { list -> _ui.update { it.copy(providers = list) } } }
        viewModelScope.launch { repository.liteRtCatalog.collect { list -> _ui.update { it.copy(liteRtCatalog = list) } } }
        viewModelScope.launch { repository.gigaAmCatalog.collect { list -> _ui.update { it.copy(gigaAmCatalog = list) } } }
        viewModelScope.launch { repository.piperCatalog.collect { list -> _ui.update { it.copy(piperCatalog = list) } } }
        viewModelScope.launch { repository.downloads.collect { map -> _ui.update { it.copy(downloads = map) } } }
        viewModelScope.launch { repository.installed.collect { list -> _ui.update { it.copy(installed = list) } } }
        viewModelScope.launch { repository.benchmark.collect { b -> _ui.update { it.copy(benchmark = b) } } }
        viewModelScope.launch { repository.sttSettings.collect { s -> _ui.update { it.copy(sttSettings = s) } } }
        viewModelScope.launch { repository.ttsSettings.collect { s -> _ui.update { it.copy(ttsSettings = s) } } }
        viewModelScope.launch { repository.vadSettings.collect { s -> _ui.update { it.copy(vadSettings = s) } } }
        viewModelScope.launch { repository.mainLlmConfig.collect { c -> _ui.update { it.copy(mainConfig = c, temperature = if (c.temperature > 0f) c.temperature else it.temperature) } } }
        viewModelScope.launch { repository.backgroundLlmConfig.collect { c -> _ui.update { it.copy(backgroundConfig = c) } } }
        viewModelScope.launch { repository.embeddingModel.collect { m -> _ui.update { it.copy(embeddingModel = m) } } }
        viewModelScope.launch { repository.catalogQuery.collect { q -> _ui.update { it.copy(catalogQuery = q) } } }
    }

    fun selectSection(index: Int) {
        _ui.update { it.copy(section = index.coerceIn(0, AiHubUiState.SECTIONS.lastIndex)) }
    }

    fun setRoutingProfile(profile: RoutingProfile) {
        viewModelScope.launch {
            repository.setRoutingProfile(profile)
            _ui.update { it.copy(message = "Профиль маршрутизации: ${profile.label}") }
        }
    }

    fun setHfToken(value: String) {
        _ui.update { it.copy(hfToken = value) }
    }

    // ---------- Провайдеры ----------

    fun startNewProvider() {
        val draft =
            OpenAiProvider(
                id = "prov_" + UUID.randomUUID().toString().take(6),
                name = "",
                baseUrl = "https://api.openai.com/v1",
                apiKey = "",
                timeoutSec = 60,
            )
        _ui.update { it.copy(providerDraft = draft, providerDraftHeaders = "", providerDraftIsNew = true) }
    }

    fun editProvider(id: String) {
        val provider = _ui.value.providers.firstOrNull { it.id == id } ?: return
        val headers = provider.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }
        _ui.update { it.copy(providerDraft = provider, providerDraftHeaders = headers, providerDraftIsNew = false) }
    }

    fun updateDraft(transform: (OpenAiProvider) -> OpenAiProvider) {
        _ui.update { state -> state.copy(providerDraft = state.providerDraft?.let(transform)) }
    }

    fun updateDraftHeaders(value: String) {
        _ui.update { it.copy(providerDraftHeaders = value) }
    }

    fun cancelProviderDraft() {
        _ui.update { it.copy(providerDraft = null, providerDraftHeaders = "", providerDraftIsNew = false) }
    }

    fun saveProvider() {
        val state = _ui.value
        val draft = state.providerDraft ?: return
        val name = draft.name.trim()
        val baseUrl = draft.baseUrl.trim().trimEnd('/')
        if (name.isEmpty()) {
            _ui.update { it.copy(message = "Укажите название провайдера") }
            return
        }
        if (!baseUrl.startsWith("http://") && !baseUrl.startsWith("https://")) {
            _ui.update { it.copy(message = "Base URL должен начинаться с http:// или https://") }
            return
        }
        val headers =
            state.providerDraftHeaders
                .lines()
                .mapNotNull { line ->
                    val idx = line.indexOf(':')
                    if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
                }
                .toMap()
        val clean = draft.copy(name = name, baseUrl = baseUrl, headers = headers, timeoutSec = draft.timeoutSec.coerceIn(5, 300))
        viewModelScope.launch {
            val result = if (state.providerDraftIsNew) repository.addProvider(clean) else repository.updateProvider(clean)
            when (result) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            providerDraft = null,
                            providerDraftHeaders = "",
                            providerDraftIsNew = false,
                            message = "Провайдер сохранён: ${clean.name}",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun deleteProvider(id: String) {
        viewModelScope.launch {
            repository.removeProvider(id)
            _ui.update { it.copy(message = "Провайдер удалён: $id") }
        }
    }

    fun testProvider(id: String) {
        if (_ui.value.testingProviderId != null) return
        _ui.update { it.copy(testingProviderId = id) }
        viewModelScope.launch {
            val result = repository.testProvider(id)
            _ui.update {
                it.copy(
                    testingProviderId = null,
                    providerTestResults = it.providerTestResults + (id to result),
                    message = "Тест ${id}: ${if (result.ok) "OK" else "ошибка"} · ${result.message} (${result.latencyMs} мс)",
                )
            }
        }
    }

    fun loadModels(providerId: String) {
        val provider = _ui.value.providers.firstOrNull { it.id == providerId } ?: return
        _ui.update { it.copy(modelsProviderId = providerId) }
        viewModelScope.launch {
            val models = runCatching { repository.openAiModels(provider).first() }.getOrDefault(emptyList())
            _ui.update {
                it.copy(
                    providerModels = it.providerModels + (providerId to models),
                    message = if (models.isEmpty()) "Модели не найдены для $providerId" else "Загружено моделей: ${models.size}",
                )
            }
        }
    }

    fun closeModels() {
        _ui.update { it.copy(modelsProviderId = null) }
    }

    fun selectMainModel(providerId: String, model: String) {
        viewModelScope.launch {
            repository.selectMainModel(providerId, model)
            _ui.update { it.copy(modelsProviderId = null, message = "Main-модель: $model") }
        }
    }

    fun selectBackgroundModel(providerId: String, model: String) {
        viewModelScope.launch {
            repository.selectBackgroundModel(providerId, model)
            _ui.update { it.copy(modelsProviderId = null, message = "Background-модель: $model") }
        }
    }

    // ---------- LiteRT ----------

    fun updateCatalogQuery(value: String) {
        _ui.update { it.copy(catalogQuery = value) }
        viewModelScope.launch { repository.searchLiteRt(value) }
    }

    fun setHfBrowserOpen(open: Boolean) {
        _ui.update { it.copy(catalogQuery = it.catalogQuery) }
        if (open) viewModelScope.launch { repository.searchLiteRt(_ui.value.catalogQuery) }
    }

    fun updateSafImportUri(value: String) {
        _ui.update { it.copy(safImportUri = value) }
    }

    fun importSafModel() {
        val uri = _ui.value.safImportUri.trim()
        if (uri.isEmpty()) {
            _ui.update { it.copy(message = "Укажите content:// или file:// URI для импорта .litertlm") }
            return
        }
        viewModelScope.launch {
            when (val result = repository.importLocalModel(uri, ModelLayer.LLM)) {
                is AppResult.Success -> _ui.update { it.copy(safImportUri = "", message = "Импортировано: ${result.value.name}") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun downloadLiteRt(model: LiteRtModelInfo) {
        rememberTarget(model.id, model)
        viewModelScope.launch {
            repository.startDownload(model)
            _ui.update { it.copy(message = "Загрузка: ${model.name} (${model.sizeMb} МБ)") }
        }
    }

    fun pauseDownload(modelId: String) {
        viewModelScope.launch { repository.pauseDownload(modelId) }
    }

    fun resumeDownload(modelId: String) {
        val target = downloadTargets[modelId] ?: return
        viewModelScope.launch {
            repository.resumeDownload(target)
            _ui.update { it.copy(message = "Загрузка продолжена: $modelId") }
        }
    }

    fun deleteModel(modelId: String) {
        viewModelScope.launch {
            repository.deleteModel(modelId)
            _ui.update { it.copy(message = "Удалено: $modelId") }
        }
    }

    fun runBenchmark(modelId: String) {
        if (_ui.value.benchmarkingId != null) return
        _ui.update { it.copy(benchmarkingId = modelId) }
        viewModelScope.launch {
            val result = repository.runBenchmark(modelId)
            _ui.update {
                it.copy(
                    benchmarkingId = null,
                    benchmark = result,
                    message = "Бенчмарк ${result.modelId}: TTFT ${result.ttftMs} мс · ${result.tokensPerSecond} tok/s",
                )
            }
        }
    }

    fun setBackendAuto(auto: Boolean) {
        _ui.update { it.copy(backendAuto = auto) }
    }

    fun setContextTokens(tokens: Int) {
        _ui.update { it.copy(contextTokens = tokens) }
    }

    fun setTemperature(value: Float) {
        _ui.update { it.copy(temperature = value.coerceIn(0f, 2f)) }
    }

    fun setAutoUnload(enabled: Boolean) {
        _ui.update { it.copy(autoUnload = enabled) }
    }

    // ---------- STT / TTS ----------

    fun updateStt(transform: (SttSettings) -> SttSettings) {
        val next = transform(_ui.value.sttSettings)
        _ui.update { it.copy(sttSettings = next) }
        viewModelScope.launch { repository.updateSttSettings(next) }
    }

    fun selectSttEngine(engine: SttEngine) = updateStt { it.copy(engine = engine) }

    fun selectSttVariant(id: String) = updateStt { it.copy(variantId = id) }

    fun toggleMyVoiceSample() = updateStt { it.copy(myVoiceSampleRecorded = !it.myVoiceSampleRecorded) }

    fun updateVad(transform: (VadSettings) -> VadSettings) {
        val next = transform(_ui.value.vadSettings)
        _ui.update { it.copy(vadSettings = next) }
        viewModelScope.launch { repository.updateVadSettings(next) }
    }

    fun updateTts(transform: (TtsSettings) -> TtsSettings) {
        val next = transform(_ui.value.ttsSettings)
        _ui.update { it.copy(ttsSettings = next) }
        viewModelScope.launch { repository.updateTtsSettings(next) }
    }

    fun selectTtsEngine(engine: TtsEngine) = updateTts { it.copy(engine = engine) }

    fun selectVoice(voiceId: String) = updateTts { it.copy(voiceId = voiceId) }

    fun filterPiper(lang: String?, quality: String?) {
        _ui.update { it.copy(piperLang = lang, piperQuality = quality) }
        viewModelScope.launch { repository.filterPiper(lang, quality) }
    }

    fun previewVoice(voice: PiperVoice) {
        viewModelScope.launch {
            _ui.update { it.copy(previewingVoice = voice.id) }
            repository.previewVoice(voice.id)
            _ui.update { it.copy(previewingVoice = null, message = "Превью голоса: ${voice.name}") }
        }
    }

    fun downloadPiper(voice: PiperVoice) {
        rememberTarget(voice.id, voice)
        viewModelScope.launch {
            repository.startDownload(voice)
            _ui.update { it.copy(message = "Загрузка голоса: ${voice.name}") }
        }
    }

    fun downloadGigaAm(variant: GigaAmVariant) {
        rememberTarget(variant.id, variant)
        viewModelScope.launch {
            repository.startDownload(variant)
            _ui.update { it.copy(message = "Загрузка STT-модели: ${variant.name}") }
        }
    }

    fun downloadSafImportForGigaAm() {
        val first = _ui.value.gigaAmCatalog.firstOrNull() ?: return
        downloadGigaAm(first)
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }

    private fun rememberTarget(modelId: String, model: Any) {
        downloadTargets[modelId] = model
    }
}

internal fun downloadModelId(state: ModelDownloadState): String =
    when (state) {
        is ModelDownloadState.Queued -> state.modelId
        is ModelDownloadState.Downloading -> state.modelId
        is ModelDownloadState.Paused -> state.modelId
        is ModelDownloadState.Installed -> state.modelId
        is ModelDownloadState.Failed -> state.modelId
        is ModelDownloadState.Deleted -> state.modelId
    }

internal fun downloadProgress(state: ModelDownloadState): Float? =
    when (state) {
        is ModelDownloadState.Downloading -> state.progress
        is ModelDownloadState.Paused -> state.progress
        is ModelDownloadState.Installed -> 1f
        else -> null
    }
