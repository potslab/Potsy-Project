package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.LlmProvider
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
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow

/**
 * Prod AI Hub: постоянные провайдеры/настройки из [ProdAiStore], реальные вызовы `/models`
 * через движок E1 ([LlmProvider]). Загрузка и импорт локальных моделей вне скоупа E2 —
 * безопасные пустые состояния и явные ошибки.
 */
class ProdAiHubRepository(
    private val store: ProdAiStore,
    private val llm: LlmProvider,
    private val clock: ClockProvider,
    dispatchers: DispatcherProvider = AppDispatchers,
) : AiHubRepository {

    @Suppress("unused")
    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)

    private val _liteRtCatalog = MutableStateFlow(ProdSeed.liteRtCatalog)
    private val _gigaAmCatalog = MutableStateFlow(ProdSeed.gigaAmCatalog)
    private val _piperCatalog = MutableStateFlow(ProdSeed.piperCatalog)
    private val _downloads = MutableStateFlow<Map<String, ModelDownloadState>>(emptyMap())
    private val _installed = MutableStateFlow<List<InstalledModel>>(emptyList())
    private val _benchmark = MutableStateFlow<BenchmarkResult?>(null)
    private val _catalogQuery = MutableStateFlow("")

    override val routingProfile: StateFlow<RoutingProfile> = store.routingProfileFlow

    override val providers: StateFlow<List<OpenAiProvider>> = store.providers

    override val liteRtCatalog: StateFlow<List<LiteRtModelInfo>> = _liteRtCatalog.asStateFlow()

    override val gigaAmCatalog: StateFlow<List<GigaAmVariant>> = _gigaAmCatalog.asStateFlow()

    override val piperCatalog: StateFlow<List<PiperVoice>> = _piperCatalog.asStateFlow()

    override val downloads: StateFlow<Map<String, ModelDownloadState>> = _downloads.asStateFlow()

    override val installed: StateFlow<List<InstalledModel>> = _installed.asStateFlow()

    override val benchmark: StateFlow<BenchmarkResult?> = _benchmark.asStateFlow()

    override val sttSettings: StateFlow<SttSettings> = store.sttSettingsFlow

    override val ttsSettings: StateFlow<TtsSettings> = store.ttsSettingsFlow

    override val vadSettings: StateFlow<VadSettings> = store.vadSettingsFlow

    override val mainLlmConfig: StateFlow<LlmProviderConfig> = store.mainLlmConfigFlow

    override val backgroundLlmConfig: StateFlow<LlmProviderConfig> = store.backgroundLlmConfigFlow

    override val embeddingModel: StateFlow<String> = store.embeddingModelFlow

    override val catalogQuery: StateFlow<String> = _catalogQuery.asStateFlow()

    override suspend fun setRoutingProfile(profile: RoutingProfile) {
        store.setRoutingProfile(profile)
    }

    override suspend fun addProvider(provider: OpenAiProvider): AppResult<Unit> = store.addProvider(provider)

    override suspend fun updateProvider(provider: OpenAiProvider): AppResult<Unit> = store.updateProvider(provider)

    override suspend fun removeProvider(id: String) = store.removeProvider(id)

    override suspend fun testProvider(id: String): ProviderTestResult {
        val provider = store.providerConfig(id)
            ?: return ProviderTestResult(ok = false, latencyMs = 0, message = "Провайдер не найден: $id", modelsFound = 0)
        val config = store.configForProvider(provider, model = provider.id)
        return llm.testConnection(config)
    }

    override fun openAiModels(provider: OpenAiProvider): Flow<List<String>> =
        flow {
            val merged = store.providerConfig(provider.id)?.let { stored ->
                provider.copy(apiKey = provider.apiKey.ifBlank { stored.apiKey })
            } ?: provider
            if (merged.baseUrl.isBlank()) {
                emit(emptyList())
                return@flow
            }
            val config = store.configForProvider(merged, model = "")
            val models =
                try {
                    llm.listModels(config)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            emit(models)
        }

    override suspend fun selectMainModel(providerId: String, model: String) {
        store.selectMainModel(providerId, model)
    }

    override suspend fun selectBackgroundModel(providerId: String, model: String) {
        store.selectBackgroundModel(providerId, model)
    }

    override suspend fun startDownload(model: Any) = Unit

    override suspend fun pauseDownload(modelId: String) = Unit

    override suspend fun resumeDownload(model: Any) = Unit

    override suspend fun deleteModel(modelId: String) = Unit

    override suspend fun runBenchmark(modelId: String): BenchmarkResult {
        val result =
            BenchmarkResult(
                modelId = modelId,
                ttftMs = 0,
                tokensPerSecond = 0f,
                ramMb = 0,
                backend = "недоступно в прототипе",
                timestamp = clock.nowMillis(),
            )
        _benchmark.value = result
        return result
    }

    override suspend fun updateSttSettings(settings: SttSettings) = store.updateSttSettings(settings)

    override suspend fun updateTtsSettings(settings: TtsSettings) = store.updateTtsSettings(settings)

    override suspend fun updateVadSettings(settings: VadSettings) = store.updateVadSettings(settings)

    override suspend fun searchLiteRt(query: String) {
        _catalogQuery.value = query
        val q = query.trim().lowercase()
        _liteRtCatalog.value =
            ProdSeed.liteRtCatalog.filter { model ->
                q.isEmpty() ||
                    model.name.lowercase().contains(q) ||
                    model.hfRepo.lowercase().contains(q) ||
                    model.paramsLabel.lowercase().contains(q)
            }
    }

    override suspend fun filterPiper(lang: String?, quality: String?) {
        _piperCatalog.value =
            ProdSeed.piperCatalog.filter { voice ->
                (lang.isNullOrBlank() || voice.lang.equals(lang, ignoreCase = true)) &&
                    (quality.isNullOrBlank() || voice.quality.equals(quality, ignoreCase = true))
            }
    }

    override suspend fun importLocalModel(uri: String, layer: ModelLayer): AppResult<InstalledModel> =
        AppResult.Error("Импорт моделей вне прототипа")

    override suspend fun previewVoice(voiceId: String) = Unit
}
