package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TranscriptSegment
import com.potslab.potsy.core.security.SecretRedactor
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.exp
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI-compatible STT: multipart `POST {baseUrl}/audio/transcriptions` (`file`, `model`,
 * `response_format`).
 *
 * - [transcribeFile] отправляет файл целиком и маппит ответ в [SttEvent.Final] на сегмент
 *   (+ [SttEvent.Diarized], если сервер вернул `segments` и включена `diarization`).
 * - [startStreaming] читает PCM 16 кГц mono 16-bit LE из [PcmAudioSource], накапливает по
 *   `chunkMs`/VAD-паузе, отправляет WAV-чанки и эмитит `Final`; тишина при VAD не отправляется.
 * - Ошибки транслируются в [SttEvent.Error] с отредактированным текстом.
 */
class OpenAiSttProvider(
    private val client: OpenAiCompatibleClient,
    private val configStore: AiProviderConfigStore,
    private val audioUriReader: AudioUriReader = DefaultAudioUriReader(),
    private val pcmSource: PcmAudioSource = PcmAudioSource.Empty,
    private val vadThreshold: Float = 0.02f,
    private val redactor: SecretRedactor = SecretRedactor.Default,
) : SttProvider {

    override fun transcribeFile(uri: String, settings: SttSettings): Flow<SttEvent> = flow {
        val config = configStore.sttConfig()
        val endpoint = OpenAiEndpoint.from(config)
        if (endpoint.baseUrl.isBlank()) {
            emit(SttEvent.Error("Провайдер STT не настроен: пустой baseUrl"))
            return@flow
        }
        val file = try {
            audioUriReader.read(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emit(SttEvent.Error("Не удалось прочитать аудиофайл: ${redactFor(config, e.message ?: uri)}"))
            return@flow
        }
        if (file == null) {
            emit(SttEvent.Error("Аудиофайл не найден: $uri"))
            return@flow
        }
        try {
            val body = transcribe(
                endpoint = endpoint,
                model = modelName(config.model),
                fileName = file.fileName,
                mimeType = file.mimeType,
                bytes = file.bytes,
                responseFormat = responseFormat(settings),
                purpose = "stt.transcribe",
            )
            mapTranscription(body, recordingId = "file", settings = settings, timeOffsetMs = 0L).forEach { emit(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: BlockedByAirGapException) {
            emit(SttEvent.Error(e.message ?: "Air-Gap: запрос заблокирован"))
        } catch (e: OpenAiHttpException) {
            emit(SttEvent.Error(redactFor(config, e.message ?: "HTTP ${e.status}")))
        } catch (e: IOException) {
            emit(SttEvent.Error(redactFor(config, e.message ?: "Сетевая ошибка STT")))
        } catch (e: Exception) {
            emit(SttEvent.Error(redactFor(config, "Ошибка STT: ${e.message ?: e.javaClass.simpleName}")))
        }
    }

    override fun startStreaming(settings: SttSettings, recordingId: String): Flow<SttEvent> = flow {
        val config = configStore.sttConfig()
        val endpoint = OpenAiEndpoint.from(config)
        if (endpoint.baseUrl.isBlank()) {
            emit(SttEvent.Error("Провайдер STT не настроен: пустой baseUrl"))
            return@flow
        }
        val model = modelName(config.model)
        val chunkBytes = settings.chunkMs.coerceAtLeast(MIN_CHUNK_MS) * BYTES_PER_MS
        val silencePauseBytes = settings.silencePauseMs.coerceAtLeast(MIN_CHUNK_MS) * BYTES_PER_MS
        val buffer = ByteArrayOutputStream()
        var hasSpeech = false
        var silenceBytes = 0
        var chunkIndex = 0
        var timeOffsetMs = 0L

        suspend fun flush() {
            val pcm = buffer.toByteArray()
            val speech = hasSpeech
            val offset = timeOffsetMs
            val chunkDurationMs = pcm.size / BYTES_PER_MS
            buffer.reset()
            hasSpeech = false
            silenceBytes = 0
            if (pcm.isEmpty()) return
            timeOffsetMs += chunkDurationMs
            if (settings.vadEnabled && !speech) return
            val wav = WavCodec.encodePcm16(pcm, SAMPLE_RATE)
            val body = transcribe(
                endpoint = endpoint,
                model = model,
                fileName = "chunk_${chunkIndex++}.wav",
                mimeType = "audio/wav",
                bytes = wav,
                responseFormat = responseFormat(settings),
                purpose = "stt.stream",
            )
            mapTranscription(body, recordingId, settings, offset).forEach { emit(it) }
        }

        try {
            pcmSource.frames().collect { frame ->
                if (frame.isEmpty()) return@collect
                buffer.write(frame)
                val voiced = !settings.vadEnabled || PcmMath.rms16le(frame) >= vadThreshold
                if (voiced) {
                    hasSpeech = true
                    silenceBytes = 0
                } else {
                    silenceBytes += frame.size
                }
                val reachedChunk = buffer.size() >= chunkBytes
                val silencePause = settings.vadEnabled && hasSpeech && silenceBytes >= silencePauseBytes
                if (reachedChunk || silencePause) flush()
            }
            flush()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BlockedByAirGapException) {
            emit(SttEvent.Error(e.message ?: "Air-Gap: запрос заблокирован"))
        } catch (e: OpenAiHttpException) {
            emit(SttEvent.Error(redactFor(config, e.message ?: "HTTP ${e.status}")))
        } catch (e: IOException) {
            emit(SttEvent.Error(redactFor(config, e.message ?: "Сетевая ошибка STT")))
        } catch (e: Exception) {
            emit(SttEvent.Error(redactFor(config, "Ошибка STT: ${e.message ?: e.javaClass.simpleName}")))
        }
    }

    private suspend fun transcribe(
        endpoint: OpenAiEndpoint,
        model: String,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        responseFormat: String,
        purpose: String,
    ): String {
        val mediaType = mimeType.toMediaTypeOrNull() ?: "application/octet-stream".toMediaTypeOrNull()
        val multipart = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("file", fileName, bytes.toRequestBody(mediaType))
            .addFormDataPart("model", model)
            .addFormDataPart("response_format", responseFormat)
            .build()
        val response = client.execute(endpoint, "POST", "/audio/transcriptions", multipart, purpose)
        return response.bodyText()
    }

    private fun responseFormat(settings: SttSettings): String =
        if (settings.diarization) "verbose_json" else "json"

    private fun modelName(configured: String): String = configured.ifBlank { "whisper-1" }

    private fun mapTranscription(
        body: String,
        recordingId: String,
        settings: SttSettings,
        timeOffsetMs: Long,
    ): List<SttEvent> {
        val root = parseJsonObjectOrThrow(body)
        val plainText = root.stringOrNull("text").orEmpty()
        val segments = root.arrayOrNull("segments")
        val events = mutableListOf<SttEvent>()
        if (segments != null && segments.isNotEmpty()) {
            val parsed = segments.mapIndexedNotNull { index, element ->
                val segment = element.asObjectOrNull() ?: return@mapIndexedNotNull null
                val text = segment.stringOrNull("text").orEmpty()
                val startMs = (segment.doubleOrNull("start") ?: 0.0).let { (it * 1000).toLong() }
                val endMs = (segment.doubleOrNull("end") ?: 0.0).let { (it * 1000).toLong() }
                val confidence = segment.doubleOrNull("avg_logprob")
                    ?.let { exp(it).toFloat().coerceIn(0f, 1f) }
                    ?: 0.9f
                val speaker = segment.stringOrNull("speaker")?.takeIf { it.isNotBlank() }
                    ?: "Спикер ${index + 1}"
                ParsedSegment(text, startMs, endMs, confidence, speaker)
            }
            parsed.forEach { segment ->
                events += SttEvent.Final(
                    text = segment.text,
                    startMs = segment.startMs + timeOffsetMs,
                    endMs = segment.endMs + timeOffsetMs,
                    confidence = segment.confidence,
                )
            }
            if (settings.diarization) {
                parsed.forEachIndexed { index, segment ->
                    events += SttEvent.Diarized(
                        TranscriptSegment(
                            id = "stt_${recordingId}_${timeOffsetMs}_${index}",
                            recordingId = recordingId,
                            speaker = SpeakerLabel(segment.speaker, SpeakerRole.OTHER),
                            text = segment.text,
                            startMs = segment.startMs + timeOffsetMs,
                            endMs = segment.endMs + timeOffsetMs,
                            confidence = segment.confidence,
                        )
                    )
                }
            }
        } else {
            val durationMs = root.doubleOrNull("duration")?.let { (it * 1000).toLong() }?.takeIf { it > 0 } ?: 0L
            events += SttEvent.Final(
                text = plainText,
                startMs = timeOffsetMs,
                endMs = timeOffsetMs + durationMs,
                confidence = 0.9f,
            )
        }
        return events
    }

    private fun redactFor(config: com.potslab.potsy.core.model.LlmProviderConfig, text: String): String =
        client.redact(text, config.apiKey)

    private data class ParsedSegment(
        val text: String,
        val startMs: Long,
        val endMs: Long,
        val confidence: Float,
        val speaker: String,
    )

    companion object {
        const val SAMPLE_RATE = 16_000
        private const val BYTES_PER_MS = SAMPLE_RATE * 2 / 1000
        private const val MIN_CHUNK_MS = 20
    }
}
