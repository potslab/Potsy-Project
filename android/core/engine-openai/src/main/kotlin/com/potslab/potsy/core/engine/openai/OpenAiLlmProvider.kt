package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.SystemClockProvider
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.security.SecretRedactor
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI-compatible LLM-провайдер: `POST {baseUrl}/chat/completions` (SSE или обычный JSON),
 * `GET {baseUrl}/models`, `testConnection`.
 */
class OpenAiLlmProvider(
    private val client: OpenAiCompatibleClient,
    private val redactor: SecretRedactor = SecretRedactor.Default,
    private val clock: ClockProvider = SystemClockProvider,
) : LlmProvider {

    override fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent> = flow {
        if (config.baseUrl.isBlank()) {
            emit(LlmStreamEvent.Error("Провайдер не настроен: пустой baseUrl"))
            return@flow
        }
        val endpoint = OpenAiEndpoint.from(config)
        val fullText = StringBuilder()
        val toolCalls = sortedMapOf<Int, ToolCallBuilder>()
        var usageTokens = 0
        var doneEmitted = false

        suspend fun emitToolCalls() {
            toolCalls.values.forEach { acc ->
                if (acc.name.isBlank()) return@forEach
                emit(
                    LlmStreamEvent.ToolCallRequest(
                        id = acc.id.ifBlank { "call_${acc.index + 1}" },
                        name = acc.name,
                        argumentsJson = acc.arguments.toString().ifBlank { "{}" },
                    )
                )
            }
            toolCalls.clear()
        }

        suspend fun finish() {
            if (doneEmitted) return
            doneEmitted = true
            emitToolCalls()
            emit(LlmStreamEvent.Done(fullText.toString(), AgentSource.CLOUD, usageTokens))
        }

        suspend fun processChunk(text: String) {
            val root = parseJsonObjectOrThrow(text)
            root.objOrNull("usage")?.let { usage ->
                val total = usage.intOrNull("total_tokens")
                    ?: ((usage.intOrNull("prompt_tokens") ?: 0) + (usage.intOrNull("completion_tokens") ?: 0))
                usageTokens = total
            }
            val choice = root.arrayOrNull("choices")?.firstOrNull()?.asObjectOrNull() ?: return
            val delta = choice.objOrNull("delta") ?: choice.objOrNull("message")
            if (delta != null) {
                delta.stringOrNull("content")?.takeIf { it.isNotEmpty() }?.let { token ->
                    fullText.append(token)
                    emit(LlmStreamEvent.Token(token))
                }
                delta.arrayOrNull("tool_calls")?.forEachIndexed { position, element ->
                    val call = element.asObjectOrNull() ?: return@forEachIndexed
                    val index = call.intOrNull("index") ?: position
                    val acc = toolCalls.getOrPut(index) { ToolCallBuilder(index) }
                    call.stringOrNull("id")?.takeIf { it.isNotBlank() }?.let { acc.id = it }
                    val function = call.objOrNull("function")
                    function?.stringOrNull("name")?.takeIf { it.isNotEmpty() }?.let { name ->
                        if (acc.name != name) acc.name += name
                    }
                    function?.stringOrNull("arguments")?.let { acc.arguments.append(it) }
                }
            }
        }

        val requestBody = buildChatRequest(messages, tools, config)
        try {
            client.stream(endpoint, "POST", "/chat/completions", requestBody, purpose = "llm.chat").collect { item ->
                when (item) {
                    is OpenAiStreamItem.SseData -> {
                        if (item.data == "[DONE]") {
                            finish()
                        } else if (!doneEmitted) {
                            processChunk(item.data)
                        }
                    }
                    is OpenAiStreamItem.JsonBody -> {
                        if (!doneEmitted) processChunk(item.text)
                    }
                }
            }
            if (!doneEmitted) finish()
        } catch (e: CancellationException) {
            throw e
        } catch (e: BlockedByAirGapException) {
            emit(LlmStreamEvent.Error(e.message ?: "Air-Gap: запрос заблокирован"))
        } catch (e: OpenAiHttpException) {
            emit(LlmStreamEvent.Error(client.redact(e.message ?: "HTTP ${e.status}", config.apiKey)))
        } catch (e: IOException) {
            emit(LlmStreamEvent.Error(client.redact(e.message ?: "Сетевая ошибка", config.apiKey)))
        } catch (e: Exception) {
            val reason = e.message ?: e.javaClass.simpleName
            emit(LlmStreamEvent.Error(client.redact("Некорректный ответ провайдера: $reason", config.apiKey)))
        }
    }

    override suspend fun listModels(config: LlmProviderConfig): List<String> {
        if (config.baseUrl.isBlank()) throw OpenAiConfigurationException("Провайдер не настроен: пустой baseUrl")
        val endpoint = OpenAiEndpoint.from(config)
        val response = client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        val root = parseJsonObjectOrThrow(response.bodyText())
        val data = root.arrayOrNull("data") ?: return emptyList()
        return data.mapNotNull { element ->
            element.asObjectOrNull()?.stringOrNull("id")?.takeIf { it.isNotBlank() }
        }
    }

    override suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult {
        if (config.baseUrl.isBlank()) {
            return ProviderTestResult(false, 0, "Провайдер не настроен: пустой baseUrl", 0)
        }
        val start = clock.nowMillis()
        return try {
            val models = listModels(config)
            val latency = (clock.nowMillis() - start).coerceAtLeast(0)
            ProviderTestResult(
                ok = true,
                latencyMs = latency,
                message = "Соединение установлено: ${config.providerName} (${client.normalizeBaseUrl(config.baseUrl)})",
                modelsFound = models.size,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: BlockedByAirGapException) {
            val latency = (clock.nowMillis() - start).coerceAtLeast(0)
            ProviderTestResult(false, latency, e.message ?: "Air-Gap: запрос заблокирован", 0)
        } catch (e: Exception) {
            val latency = (clock.nowMillis() - start).coerceAtLeast(0)
            val message = client.redact(e.message ?: "Ошибка подключения: ${e.javaClass.simpleName}", config.apiKey)
            ProviderTestResult(false, latency, message, 0)
        }
    }

    private fun buildChatRequest(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): RequestBody {
        val payload = buildJsonObject {
            put("model", config.model)
            put("stream", true)
            put("temperature", config.temperature)
            put("max_tokens", config.maxTokens)
            putJsonArray("messages") {
                messages.forEach { message ->
                    addJsonObject {
                        when (message.role) {
                            ChatRole.SYSTEM -> {
                                put("role", "system")
                                put("content", message.text)
                            }
                            ChatRole.USER -> {
                                put("role", "user")
                                put("content", message.text)
                            }
                            ChatRole.ASSISTANT -> {
                                put("role", "assistant")
                                put("content", message.text)
                                if (message.toolCalls.isNotEmpty()) {
                                    putJsonArray("tool_calls") {
                                        message.toolCalls.forEach { call ->
                                            addJsonObject {
                                                put("id", call.id)
                                                put("type", "function")
                                                putJsonObject("function") {
                                                    put("name", call.name)
                                                    put("arguments", call.argumentsJson)
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            ChatRole.TOOL -> {
                                put("role", "tool")
                                put("tool_call_id", message.toolCallId ?: message.turnId ?: message.id)
                                put("content", message.text)
                            }
                        }
                    }
                }
            }
            if (tools.isNotEmpty()) {
                putJsonArray("tools") {
                    tools.forEach { definition ->
                        addJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", definition.name)
                                put("description", definition.description)
                                put("parameters", parseSchema(definition.parametersJsonSchema))
                            }
                        }
                    }
                }
            }
        }
        return payload.toString().toRequestBody(OpenAiJsonMediaType)
    }

    private fun parseSchema(schema: String): JsonElement =
        runCatching { openAiJson.parseToJsonElement(schema) }
            .getOrElse { buildJsonObject { put("type", "object") } }

    private class ToolCallBuilder(val index: Int) {
        var id: String = ""
        var name: String = ""
        val arguments: StringBuilder = StringBuilder()
    }
}
