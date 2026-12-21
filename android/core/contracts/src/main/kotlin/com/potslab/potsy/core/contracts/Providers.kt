package com.potslab.potsy.core.contracts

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
import kotlinx.coroutines.flow.Flow

/** LLM: потоковый чат с tool calling через OpenAI-compatible эндпоинт или LiteRT-LM. */
interface LlmProvider {
    fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition> = emptyList(),
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent>

    suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult

    suspend fun listModels(config: LlmProviderConfig): List<String>
}

/** Эмбеддинги для локального RAG (LiteRT/ONNX или `/v1/embeddings`). */
interface EmbeddingProvider {
    suspend fun embed(texts: List<String>): List<FloatArray>

    suspend fun dimension(): Int = 384
}

/** STT: потоковое распознавание (GigaAM-v4 / cloud) + офлайн-файлы. */
interface SttProvider {
    fun startStreaming(
        settings: SttSettings = SttSettings(),
        recordingId: String = "live",
    ): Flow<SttEvent>

    fun transcribeFile(
        uri: String,
        settings: SttSettings = SttSettings(),
    ): Flow<SttEvent>

    suspend fun diarize(segments: List<TranscriptSegment>): List<TranscriptSegment> = segments
}

/** TTS: синтез (Piper / cloud) чанками PCM. */
interface TtsProvider {
    fun synthesize(
        text: String,
        voice: PiperVoice? = null,
        speed: Float = 1.0f,
    ): Flow<AudioChunk>

    suspend fun preview(voice: PiperVoice): AudioChunk
}

/** Каталоги моделей и симуляция/загрузка с прогрессом. */
interface ModelCatalogRepository {
    fun openAiModels(baseUrl: String, apiKey: String): Flow<List<String>>

    fun liteRtCatalog(query: String = ""): Flow<List<LiteRtModelInfo>>

    fun downloadLiteRt(model: LiteRtModelInfo): Flow<ModelDownloadState>

    fun gigaAmCatalog(): Flow<List<GigaAmVariant>>

    fun downloadGigaAm(variant: GigaAmVariant): Flow<ModelDownloadState>

    fun piperCatalog(lang: String? = null, quality: String? = null): Flow<List<PiperVoice>>

    fun downloadPiper(voice: PiperVoice): Flow<ModelDownloadState>

    fun installedModels(): Flow<List<InstalledModel>>

    fun deleteModel(modelId: String): Flow<ModelDownloadState>

    fun downloadStates(): Flow<Map<String, ModelDownloadState>> = kotlinx.coroutines.flow.flowOf(emptyMap())

    fun pauseDownload(modelId: String) = Unit
}
