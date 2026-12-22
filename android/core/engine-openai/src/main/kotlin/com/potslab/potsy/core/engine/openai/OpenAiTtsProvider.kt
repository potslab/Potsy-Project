package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.model.AudioChunk
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.security.SecretRedactor
import java.io.ByteArrayOutputStream
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI-compatible TTS: `POST {baseUrl}/audio/speech` (`model`, `input`, `voice`,
 * `response_format=pcm|wav|mp3`, `speed`). Ответ декодируется в PCM 16-bit LE и режется
 * на [AudioChunk] по ~4 КБ с `isLast` на последнем. MP3 декодируется только на Android.
 * Ошибки бросаются исключением потока (обёртка `TtsProvider` транслирует в событие).
 */
class OpenAiTtsProvider(
    private val client: OpenAiCompatibleClient,
    private val configStore: AiProviderConfigStore,
    private val responseFormat: String = "pcm",
    private val defaultVoiceId: String = "alloy",
    private val chunkSizeBytes: Int = DEFAULT_CHUNK_SIZE,
    private val redactor: SecretRedactor = SecretRedactor.Default,
) : TtsProvider {

    override fun synthesize(
        text: String,
        voice: PiperVoice?,
        speed: Float,
    ): Flow<AudioChunk> = flow {
        val config = configStore.ttsConfig()
        val endpoint = OpenAiEndpoint.from(config)
        if (endpoint.baseUrl.isBlank()) {
            throw OpenAiConfigurationException("Провайдер TTS не настроен: пустой baseUrl")
        }
        val voiceId = voice?.id?.takeIf { it.isNotBlank() } ?: defaultVoiceId
        val format = responseFormat.trim().lowercase()
        val payload = buildJsonObject {
            put("model", config.model.ifBlank { "tts-1" })
            put("input", text)
            put("voice", voiceId)
            put("response_format", format)
            put("speed", speed)
        }
        val response = client.execute(
            endpoint = endpoint,
            method = "POST",
            path = "/audio/speech",
            body = payload.toString().toRequestBody(OpenAiJsonMediaType),
            purpose = "tts.synthesize",
        )
        val decoded = AudioDecoders.decode(response.bytes, response.contentType, format)
        if (decoded.pcm.isEmpty()) throw IllegalStateException("Провайдер TTS вернул пустое аудио")
        val step = chunkSizeBytes.coerceAtLeast(2)
        var offset = 0
        var sequence = 0
        while (offset < decoded.pcm.size) {
            val end = minOf(offset + step, decoded.pcm.size)
            val isLast = end >= decoded.pcm.size
            emit(
                AudioChunk(
                    data = decoded.pcm.copyOfRange(offset, end),
                    sampleRate = decoded.sampleRate,
                    sequence = sequence,
                    isLast = isLast,
                )
            )
            sequence++
            offset = end
        }
    }

    override suspend fun preview(voice: PiperVoice): AudioChunk {
        val chunks = synthesize(PREVIEW_TEXT, voice, speed = 1.0f).toList()
        if (chunks.isEmpty()) throw IllegalStateException("Провайдер TTS не вернул аудио для превью")
        val merged = ByteArrayOutputStream()
        chunks.forEach { merged.write(it.data) }
        return AudioChunk(
            data = merged.toByteArray(),
            sampleRate = chunks.first().sampleRate,
            sequence = 0,
            isLast = true,
        )
    }

    companion object {
        const val DEFAULT_CHUNK_SIZE = 4096
        const val PREVIEW_TEXT = "Привет! Это Potsy."
    }
}
