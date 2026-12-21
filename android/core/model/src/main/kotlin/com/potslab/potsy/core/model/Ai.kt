package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ModelLayer { LLM, EMBEDDINGS, STT, TTS }

@Serializable
enum class RoutingProfile(val label: String) {
    AIR_GAP("Air-Gap Local"),
    LOCAL_CLOUD("Локально → облако"),
    CLOUD_LOCAL("Облако → локально"),
    HYBRID("Гибридный"),
}

@Serializable
enum class SttEngine { GIGAAM_LOCAL, OPENAI_CLOUD }

@Serializable
enum class TtsEngine { PIPER_LOCAL, OPENAI_CLOUD }

@Serializable
data class OpenAiProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val apiKey: String = "",
    val headers: Map<String, String> = emptyMap(),
    val timeoutSec: Int = 60,
    val enabled: Boolean = true,
)

@Serializable
data class RoutingPolicy(
    val profile: RoutingProfile = RoutingProfile.HYBRID,
    val allowCloud: Boolean = true,
    val fallbackToCloud: Boolean = false,
    val cloudProviderId: String? = "openai",
)

@Serializable
data class LlmProviderConfig(
    val providerId: String = "local",
    val providerName: String = "LiteRT-LM",
    val baseUrl: String = "",
    val apiKey: String = "",
    val model: String = "qwen3-1.7b",
    val systemPrompt: String = "",
    val temperature: Float = 0.4f,
    val maxTokens: Int = 1024,
    val headers: Map<String, String> = emptyMap(),
    val timeoutSec: Int = 60,
    val layer: ModelLayer = ModelLayer.LLM,
    val localModelId: String? = null,
    val routingProfile: RoutingProfile = RoutingProfile.HYBRID,
)

@Serializable
data class LiteRtModelInfo(
    val id: String,
    val name: String,
    val paramsLabel: String,
    val sizeMb: Int,
    val ramRequiredMb: Int,
    val quantization: String,
    val supportsTools: Boolean,
    val hfRepo: String,
    val fileName: String,
    val sha256: String = "",
    val backendLabel: String = "Auto: NPU → GPU → CPU",
)

@Serializable
data class HfModelInfo(
    val id: String,
    val repoId: String,
    val fileName: String,
    val sizeMb: Int,
    val ramRequiredMb: Int,
    val quantization: String,
    val supportsTools: Boolean,
    val downloads: Int = 0,
    val sha256: String = "",
)

@Serializable
data class GigaAmVariant(
    val id: String,
    val name: String,
    val kind: String,
    val sizeMb: Int,
    val accuracyLabel: String,
    val description: String = "",
    val installed: Boolean = false,
)

@Serializable
data class PiperVoice(
    val id: String,
    val name: String,
    val lang: String,
    val quality: String,
    val sizeMb: Int,
    val sampleRate: Int = 22050,
    val description: String = "",
    val installed: Boolean = false,
)

@Serializable
data class InstalledModel(
    val id: String,
    val name: String,
    val layer: ModelLayer,
    val sizeMb: Int,
    val path: String,
    val installedAt: Long = 0,
    val active: Boolean = false,
)

sealed class ModelDownloadState {
    data class Queued(val modelId: String, val name: String) : ModelDownloadState()

    data class Downloading(
        val modelId: String,
        val name: String,
        val progress: Float,
        val downloadedMb: Float,
        val totalMb: Float,
        val bytesPerSec: Long = 0,
        val etaSec: Int = 0,
    ) : ModelDownloadState()

    data class Paused(
        val modelId: String,
        val name: String,
        val progress: Float,
    ) : ModelDownloadState()

    data class Installed(
        val modelId: String,
        val name: String,
        val path: String,
    ) : ModelDownloadState()

    data class Failed(val modelId: String, val message: String) : ModelDownloadState()

    data class Deleted(val modelId: String) : ModelDownloadState()
}

@Serializable
data class ProviderTestResult(
    val ok: Boolean,
    val latencyMs: Long,
    val message: String,
    val modelsFound: Int = 0,
)

@Serializable
data class BenchmarkResult(
    val modelId: String,
    val ttftMs: Long,
    val tokensPerSecond: Float,
    val ramMb: Int,
    val backend: String,
    val timestamp: Long = 0,
)

@Serializable
data class SttSettings(
    val engine: SttEngine = SttEngine.GIGAAM_LOCAL,
    val variantId: String = "gigaam-v4-ctc-int8",
    val streaming: Boolean = true,
    val chunkMs: Int = 1000,
    val vadEnabled: Boolean = true,
    val silencePauseMs: Int = 800,
    val diarization: Boolean = true,
    val myVoiceSampleRecorded: Boolean = false,
    val cloudFallback: Boolean = false,
)

@Serializable
data class TtsSettings(
    val engine: TtsEngine = TtsEngine.PIPER_LOCAL,
    val voiceId: String = "ru_irina_medium",
    val speed: Float = 1.0f,
    val pauseMs: Int = 150,
    val cloudFallback: Boolean = false,
)

@Serializable
data class VadSettings(
    val threshold: Float = 0.5f,
    val minSpeechMs: Int = 250,
    val silencePauseMs: Int = 800,
    val mergeGapMs: Int = 400,
    val sensitivity: Float = 0.5f,
)

@Serializable
data class AudioChunk(
    val data: ByteArray = ByteArray(0),
    val sampleRate: Int = 22050,
    val sequence: Int = 0,
    val isLast: Boolean = false,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioChunk) return false
        return data.contentEquals(other.data) &&
            sampleRate == other.sampleRate &&
            sequence == other.sequence &&
            isLast == other.isLast
    }

    override fun hashCode(): Int {
        var result = data.contentHashCode()
        result = 31 * result + sampleRate
        result = 31 * result + sequence
        result = 31 * result + isLast.hashCode()
        return result
    }
}

sealed class SttEvent {
    data class Partial(val text: String) : SttEvent()

    data class Final(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val confidence: Float = 0.9f,
    ) : SttEvent()

    data class Diarized(val segment: TranscriptSegment) : SttEvent()

    data class Error(val message: String) : SttEvent()
}
