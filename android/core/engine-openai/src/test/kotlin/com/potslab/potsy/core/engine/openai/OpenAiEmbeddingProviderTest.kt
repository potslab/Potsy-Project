package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import java.io.IOException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class OpenAiEmbeddingProviderTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `embeds in batches and orders by index`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"index":1,"embedding":[4.0,5.0,6.0]},{"index":0,"embedding":[1.0,2.0,3.0]}]}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"data":[{"index":0,"embedding":[7.0,8.0,9.0]}]}"""
            )
        )
        val env = TestEnv(server)
        env.store.setEmbeddingConfig(env.embeddingConfig())
        val provider = OpenAiEmbeddingProvider(env.client, env.store, expectedDimension = 3, batchSize = 2)

        val vectors = provider.embed(listOf("a", "b", "c"))

        assertThat(vectors.map { it.toList() }).containsExactly(
            listOf(1f, 2f, 3f),
            listOf(4f, 5f, 6f),
            listOf(7f, 8f, 9f),
        ).inOrder()
        assertThat(server.requestCount).isEqualTo(2)

        val first = server.takeRequest()
        assertThat(first.method).isEqualTo("POST")
        assertThat(first.path).isEqualTo("/v1/embeddings")
        assertThat(first.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
        val firstBody = openAiJson.parseToJsonElement(first.body.readUtf8()).jsonObject
        assertThat(firstBody.getValue("model").jsonPrimitive.content).isEqualTo("text-embedding-3-small")
        assertThat(firstBody.getValue("input").jsonArray.map { it.jsonPrimitive.content }).containsExactly("a", "b").inOrder()

        val second = server.takeRequest()
        val secondBody = openAiJson.parseToJsonElement(second.body.readUtf8()).jsonObject
        assertThat(secondBody.getValue("input").jsonArray.map { it.jsonPrimitive.content }).containsExactly("c")
        Unit
    }

    @Test
    fun `dimension mismatch throws illegal argument with sizes`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"data":[{"index":0,"embedding":[1.0,2.0]}]}""")
        )
        val env = TestEnv(server)
        env.store.setEmbeddingConfig(env.embeddingConfig())
        val provider = OpenAiEmbeddingProvider(env.client, env.store, expectedDimension = 3)

        val error = runCatching { provider.embed(listOf("a")) }.exceptionOrNull()

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(error!!.message).contains("2")
        assertThat(error.message).contains("3")
    }

    @Test
    fun `dimension and empty input make no requests`() = runBlocking {
        val env = TestEnv(server)
        env.store.setEmbeddingConfig(env.embeddingConfig())
        val provider = OpenAiEmbeddingProvider(env.client, env.store, expectedDimension = 768)

        assertThat(provider.dimension()).isEqualTo(768)
        assertThat(provider.embed(emptyList())).isEmpty()
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `http error propagates without api key`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(400).setBody("""{"error":"bad key $TEST_API_KEY"}""")
        )
        val env = TestEnv(server)
        env.store.setEmbeddingConfig(env.embeddingConfig())
        val provider = OpenAiEmbeddingProvider(env.client, env.store, expectedDimension = 3)

        val error = runCatching { provider.embed(listOf("a")) }.exceptionOrNull()

        assertThat(error).isInstanceOf(IOException::class.java)
        assertThat(error!!.message).contains("400")
        assertThat(error.message).doesNotContain(TEST_API_KEY)
    }
}
