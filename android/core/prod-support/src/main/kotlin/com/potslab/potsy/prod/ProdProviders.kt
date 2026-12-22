package com.potslab.potsy.prod

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.EmbeddingProvider
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.ModelCatalogRepository
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.engine.openai.OpenAiEmbeddingProvider
import com.potslab.potsy.core.engine.openai.OpenAiLlmProvider
import com.potslab.potsy.core.engine.openai.OpenAiSttProvider
import com.potslab.potsy.core.engine.openai.OpenAiTtsProvider
import com.potslab.potsy.core.model.AudioChunk
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.InstalledModel
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.TranscriptSegment
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Контрактные обёртки над движком E1: берут конфиг из [AiProviderConfigStore] и не падают
 * при ненастроенном провайдере (пустой baseUrl) — возвращают явную ошибку/пустой поток.
 */
class ProdLlmProvider(
    private val delegate: OpenAiLlmProvider,
    private val configStore: AiProviderConfigStore,
) : LlmProvider {

    private suspend fun resolve(config: LlmProviderConfig): LlmProviderConfig {
        if (config.baseUrl.isNotBlank()) return config
        val stored = configStore.llmConfig(main = true)
        return if (stored.baseUrl.isNotBlank()) stored else config
    }

    override fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent> =
        flow {
            val resolved = resolve(config)
            if (resolved.baseUrl.isBlank()) {
                emit(LlmStreamEvent.Error("Провайдер не настроен"))
                return@flow
            }
            emitAll(delegate.streamChat(messages, tools, resolved))
        }

    override suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult {
        val resolved = resolve(config)
        if (resolved.baseUrl.isBlank()) {
            return ProviderTestResult(ok = false, latencyMs = 0, message = "Провайдер не настроен", modelsFound = 0)
        }
        return delegate.testConnection(resolved)
    }

    override suspend fun listModels(config: LlmProviderConfig): List<String> {
        val resolved = resolve(config)
        if (resolved.baseUrl.isBlank()) return emptyList()
        return delegate.listModels(resolved)
    }
}

class ProdEmbeddingProvider(
    private val delegate: OpenAiEmbeddingProvider,
    private val configStore: AiProviderConfigStore,
) : EmbeddingProvider {

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        if (configStore.embeddingConfig().baseUrl.isBlank()) return emptyList()
        return delegate.embed(texts)
    }

    override suspend fun dimension(): Int = delegate.dimension()
}

class ProdSttProvider(
    private val delegate: OpenAiSttProvider,
    private val configStore: AiProviderConfigStore,
) : SttProvider {

    override fun startStreaming(settings: SttSettings, recordingId: String): Flow<SttEvent> =
        flow {
            if (configStore.sttConfig().baseUrl.isBlank()) {
                emit(SttEvent.Error("Провайдер не настроен"))
                return@flow
            }
            emitAll(delegate.startStreaming(settings, recordingId))
        }

    override fun transcribeFile(uri: String, settings: SttSettings): Flow<SttEvent> =
        flow {
            if (configStore.sttConfig().baseUrl.isBlank()) {
                emit(SttEvent.Error("Провайдер не настроен"))
                return@flow
            }
            emitAll(delegate.transcribeFile(uri, settings))
        }

    override suspend fun diarize(segments: List<TranscriptSegment>): List<TranscriptSegment> = delegate.diarize(segments)
}

class ProdTtsProvider(
    private val delegate: OpenAiTtsProvider,
    private val configStore: AiProviderConfigStore,
) : TtsProvider {

    override fun synthesize(text: String, voice: PiperVoice?, speed: Float): Flow<AudioChunk> =
        flow {
            if (configStore.ttsConfig().baseUrl.isBlank()) return@flow
            emitAll(delegate.synthesize(text, voice, speed))
        }

    override suspend fun preview(voice: PiperVoice): AudioChunk {
        if (configStore.ttsConfig().baseUrl.isBlank()) return AudioChunk()
        return delegate.preview(voice)
    }
}

/** Каталог моделей prod: OpenAI-модели через E1, остальные каталоги — seed-фикстуры. */
class ProdModelCatalogRepository(
    private val llm: LlmProvider,
) : ModelCatalogRepository {

    override fun openAiModels(baseUrl: String, apiKey: String): Flow<List<String>> =
        flow {
            if (baseUrl.isBlank()) {
                emit(emptyList())
                return@flow
            }
            val config =
                LlmProviderConfig(
                    providerId = "",
                    providerName = "",
                    baseUrl = baseUrl,
                    apiKey = apiKey,
                    model = "",
                )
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

    override fun liteRtCatalog(query: String): Flow<List<LiteRtModelInfo>> =
        flow {
            val q = query.trim().lowercase()
            emit(
                ProdSeed.liteRtCatalog.filter { model ->
                    q.isEmpty() ||
                        model.name.lowercase().contains(q) ||
                        model.hfRepo.lowercase().contains(q) ||
                        model.paramsLabel.lowercase().contains(q)
                }
            )
        }

    override fun downloadLiteRt(model: LiteRtModelInfo): Flow<ModelDownloadState> =
        flowOf(ModelDownloadState.Failed(model.id, DOWNLOAD_UNAVAILABLE))

    override fun gigaAmCatalog(): Flow<List<GigaAmVariant>> = flowOf(ProdSeed.gigaAmCatalog)

    override fun downloadGigaAm(variant: GigaAmVariant): Flow<ModelDownloadState> =
        flowOf(ModelDownloadState.Failed(variant.id, DOWNLOAD_UNAVAILABLE))

    override fun piperCatalog(lang: String?, quality: String?): Flow<List<PiperVoice>> =
        flowOf(
            ProdSeed.piperCatalog.filter { voice ->
                (lang.isNullOrBlank() || voice.lang.equals(lang, ignoreCase = true)) &&
                    (quality.isNullOrBlank() || voice.quality.equals(quality, ignoreCase = true))
            }
        )

    override fun downloadPiper(voice: PiperVoice): Flow<ModelDownloadState> =
        flowOf(ModelDownloadState.Failed(voice.id, DOWNLOAD_UNAVAILABLE))

    override fun installedModels(): Flow<List<InstalledModel>> = flowOf(emptyList())

    override fun deleteModel(modelId: String): Flow<ModelDownloadState> = flowOf(ModelDownloadState.Deleted(modelId))

    override fun downloadStates(): Flow<Map<String, ModelDownloadState>> = flowOf(emptyMap())

    override fun pauseDownload(modelId: String) = Unit

    private companion object {
        const val DOWNLOAD_UNAVAILABLE = "Загрузка моделей вне прототипа"
    }
}
