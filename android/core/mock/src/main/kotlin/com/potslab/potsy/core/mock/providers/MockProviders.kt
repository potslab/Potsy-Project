package com.potslab.potsy.core.mock.providers

import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.EmbeddingProvider
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.mock.fixtures.AiFixtures
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AudioChunk
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.TranscriptSegment
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.abs
import kotlin.math.sin

/** Демо-LLM: потоковые токены с задержкой 25 мс, tool call по ключевым словам. */
class MockLlmProvider @Inject constructor() : LlmProvider {
    override fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent> =
        flow {
            val prompt = messages.lastOrNull { it.role == ChatRole.USER }?.text.orEmpty()
            // Air-Gap и локальная модель (без baseUrl) — LOCAL; удалённый провайдер — CLOUD.
            val source = if (config.routingProfile == RoutingProfile.AIR_GAP || config.baseUrl.isBlank()) AgentSource.LOCAL else AgentSource.CLOUD
            val reply = buildReply(prompt, config)
            val words = reply.split(" ")
            val full = StringBuilder()
            words.forEachIndexed { index, word ->
                val chunk = if (index == 0) word else " $word"
                full.append(chunk)
                emit(LlmStreamEvent.Token(chunk))
                delay(25)
            }
            val wantsCall = tools.any { it.name == "phone_prepare_call" } &&
                (prompt.contains("позвони", ignoreCase = true) || prompt.contains("столик", ignoreCase = true))
            if (wantsCall) {
                emit(
                    LlmStreamEvent.ToolCallRequest(
                        id = "llm_tool_1",
                        name = "phone_prepare_call",
                        argumentsJson = """{"contact":"Ресторан «Пряный»","goal":"Забронировать столик на 20:00"}""",
                    )
                )
            }
            emit(LlmStreamEvent.Done(full.toString(), source, usageTokens = words.size * 2))
        }

    private fun buildReply(prompt: String, config: LlmProviderConfig): String {
        val shortPrompt = prompt.trim().take(64).ifBlank { "…" }
        val modelLabel = config.model.ifBlank { "local-model" }
        return "Локальная модель $modelLabel разобрала запрос «$shortPrompt». " +
            "Главное уже в Vault: столик на 20:00 подтверждён, релиз 0.1.0 в приоритете. " +
            "Могу подготовить звонок, задачу или заметку."
    }

    override suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult {
        delay(120)
        if (config.routingProfile == RoutingProfile.AIR_GAP && config.baseUrl.isNotBlank()) {
            return ProviderTestResult(false, 120, "Air-Gap: облачный провайдер недоступен", 0)
        }
        return ProviderTestResult(
            ok = true,
            latencyMs = 120,
            message = "Соединение установлено: ${config.providerName} (${config.baseUrl.ifBlank { "on-device" }})",
            modelsFound = 3,
        )
    }

    override suspend fun listModels(config: LlmProviderConfig): List<String> {
        delay(40)
        return when {
            config.baseUrl.contains("openrouter") -> listOf("openai/gpt-4o-mini", "anthropic/claude-3.5-haiku", "qwen/qwen3-1.7b")
            config.baseUrl.contains("1234") -> listOf("qwen2.5-7b-instruct", "gemma-3-4b-it")
            else -> listOf("gpt-4o-mini", "gpt-4o", "o4-mini")
        }
    }
}

/** Демо-эмбеддинги: детерминированный вектор из хеша текста. */
class MockEmbeddingProvider @Inject constructor() : EmbeddingProvider {
    override suspend fun embed(texts: List<String>): List<FloatArray> =
        texts.map { text ->
            val seed = text.hashCode().toDouble()
            FloatArray(DIM) { i ->
                val v = sin(seed * 0.001 + i * 0.37) * 0.5 + 0.5
                (v * 2 - 1).toFloat()
            }.let { vec ->
                val norm = kotlin.math.sqrt(vec.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-4f)
                FloatArray(DIM) { i -> vec[i] / norm }
            }
        }

    override suspend fun dimension(): Int = DIM

    companion object {
        const val DIM = 64
    }
}

/** Демо-STT: эмуляция частичных/финальных сегментов и диаризации. */
class MockSttProvider @Inject constructor() : SttProvider {
    override fun startStreaming(settings: SttSettings, recordingId: String): Flow<SttEvent> =
        flow {
            emit(SttEvent.Partial("Закажи"))
            delay(40)
            emit(SttEvent.Partial("Закажи столик"))
            delay(40)
            emit(SttEvent.Partial("Закажи столик на вечер"))
            delay(40)
            emit(SttEvent.Final("Закажи столик на вечер в «Пряном»", 0, 2_400, 0.95f))
            emit(
                SttEvent.Diarized(
                    TranscriptSegment(
                        id = "live_${recordingId}_1",
                        recordingId = recordingId,
                        speaker = SpeakerLabel("Алексей", SpeakerRole.USER),
                        text = "Закажи столик на вечер в «Пряном»",
                        startMs = 0,
                        endMs = 2_400,
                        confidence = 0.95f,
                    )
                )
            )
        }

    override fun transcribeFile(uri: String, settings: SttSettings): Flow<SttEvent> =
        flow {
            val name = uri.substringAfterLast('/').removeSuffix(".opus").ifBlank { "файл" }
            emit(SttEvent.Partial("Расшифровываю $name…"))
            delay(60)
            emit(SttEvent.Final("Расшифровка $name: обсудили релиз 0.1.0 и бронь столика.", 0, 4_000, 0.93f))
            emit(
                SttEvent.Diarized(
                    TranscriptSegment(
                        id = "file_${abs(uri.hashCode())}_1",
                        recordingId = "file",
                        speaker = SpeakerLabel("Спикер 1", SpeakerRole.OTHER),
                        text = "Обсудили релиз 0.1.0 и бронь столика.",
                        startMs = 0,
                        endMs = 4_000,
                        confidence = 0.93f,
                    )
                )
            )
        }

    override suspend fun diarize(segments: List<TranscriptSegment>): List<TranscriptSegment> =
        segments.mapIndexed { index, segment ->
            if (index % 2 == 0) segment
            else segment.copy(speaker = SpeakerLabel("Спикер 2", SpeakerRole.CONTACT))
        }
}

/** Демо-TTS: аудио-чанки с нарастающим номером и задержкой. */
class MockTtsProvider @Inject constructor(
    private val audioLevelBus: AudioLevelBus,
    private val dispatchers: DispatcherProvider,
) : TtsProvider {
    override fun synthesize(text: String, voice: PiperVoice?, speed: Float): Flow<AudioChunk> =
        flow {
            val chunks = (text.length / 24 + 2).coerceIn(2, 6)
            val sampleRate = voice?.sampleRate ?: 22_050
            for (i in 0 until chunks) {
                delay((18 * speed).toLong().coerceAtLeast(10))
                emit(
                    AudioChunk(
                        data = ByteArray(1024) { b -> ((i * 31 + b) % 127).toByte() },
                        sampleRate = sampleRate,
                        sequence = i,
                        isLast = i == chunks - 1,
                    )
                )
            }
        }

    override suspend fun preview(voice: PiperVoice): AudioChunk {
        delay(80)
        audioLevelBus.publish(AudioLevelBus.syntheticLevel(com.potslab.potsy.core.model.AvatarState.SPEAKING, 0))
        return AudioChunk(ByteArray(4096) { 0 }, sampleRate = voice.sampleRate, sequence = 0, isLast = true)
    }
}
