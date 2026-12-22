package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.EmbeddingProvider
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * OpenAI-compatible эмбеддинги: `POST {baseUrl}/embeddings` батчами; порядок векторов
 * соответствует порядку входа (сортировка по `data[].index`). Размерность проверяется против
 * [dimension] — несовпадение даёт [IllegalArgumentException] с обеими размерностями.
 */
class OpenAiEmbeddingProvider(
    private val client: OpenAiCompatibleClient,
    private val configStore: AiProviderConfigStore,
    private val expectedDimension: Int = 1536,
    private val batchSize: Int = 64,
) : EmbeddingProvider {

    override suspend fun embed(texts: List<String>): List<FloatArray> {
        if (texts.isEmpty()) return emptyList()
        val config = configStore.embeddingConfig()
        if (config.baseUrl.isBlank()) throw OpenAiConfigurationException("Провайдер эмбеддингов не настроен: пустой baseUrl")
        val endpoint = OpenAiEndpoint.from(config)
        val dimension = dimension()
        return texts.chunked(batchSize.coerceAtLeast(1)).flatMap { batch ->
            val payload = buildJsonObject {
                put("model", config.model)
                putJsonArray("input") {
                    batch.forEach { add(it) }
                }
            }
            val response = client.execute(
                endpoint = endpoint,
                method = "POST",
                path = "/embeddings",
                body = payload.toString().toRequestBody(OpenAiJsonMediaType),
                purpose = "embeddings",
            )
            parseEmbeddings(response.bodyText(), batch.size, dimension)
        }
    }

    override suspend fun dimension(): Int = expectedDimension

    private fun parseEmbeddings(body: String, expectedCount: Int, dimension: Int): List<FloatArray> {
        val root = parseJsonObjectOrThrow(body)
        val data = root.arrayOrNull("data") ?: throw OpenAiParseException("Некорректный ответ эмбеддингов: нет data")
        val items = data.mapIndexedNotNull { position, element ->
            val obj = element.asObjectOrNull() ?: return@mapIndexedNotNull null
            val index = obj.intOrNull("index") ?: position
            val embedding = obj.arrayOrNull("embedding")
                ?: throw OpenAiParseException("Некорректный ответ эмбеддингов: нет embedding")
            val vector = FloatArray(embedding.size) { i ->
                val value = embedding[i].primitiveOrNull()?.floatValueOrNull()
                    ?: throw OpenAiParseException("Некорректный ответ эмбеддингов: вектор содержит не число")
                value
            }
            index to vector
        }
        val ordered = items.sortedBy { it.first }.map { it.second }
        require(ordered.size == expectedCount) {
            "Провайдер вернул ${ordered.size} эмбеддингов вместо $expectedCount"
        }
        ordered.forEach { vector ->
            require(vector.size == dimension) {
                "Размерность эмбеддинга ${vector.size} не совпадает с ожидаемой $dimension"
            }
        }
        return ordered
    }
}
