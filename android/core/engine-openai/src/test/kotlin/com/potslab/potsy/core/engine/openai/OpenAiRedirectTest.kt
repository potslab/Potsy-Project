package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmStreamEvent
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

/** Air-Gap не обходится HTTP-редиректами: каждый хоп проверяется шлюзом и пишется в журнал. */
class OpenAiRedirectTest {
    private lateinit var server: MockWebServer
    private lateinit var second: MockWebServer
    private lateinit var external: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        second = MockWebServer()
        second.start()
        external = MockWebServer()
        external.start()
    }

    @After
    fun tearDown() {
        runCatching { server.shutdown() }
        runCatching { second.shutdown() }
        runCatching { external.shutdown() }
    }

    private val testDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            if (hostname == "api.openai.com" || hostname == "external.example") {
                listOf(InetAddress.getByName("127.0.0.1"))
            } else {
                Dns.SYSTEM.lookup(hostname)
            }
    }

    private fun externalUrl(path: String = "/v1/models"): String =
        "http://api.openai.com:${external.port}$path"

    private fun secondLoopbackUrl(path: String = "/v1/models"): String =
        "http://127.0.0.1:${second.port}$path"

    private fun loopbackRedirect(code: Int, location: String): MockResponse =
        MockResponse().setResponseCode(code).setHeader("Location", location)

    @Test
    fun `air gap blocks redirect from loopback to external host on execute`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = testDns)
        server.enqueue(loopbackRedirect(307, externalUrl()))
        external.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))

        val error = runCatching {
            env.client.execute(
                OpenAiEndpoint(baseUrl = env.baseUrl, apiKey = TEST_API_KEY, providerId = "openai", timeoutSec = 3),
                "GET",
                "/models",
                body = null,
                purpose = "llm.models",
            )
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(error!!.message).contains("Air-Gap")
        assertThat(error.message).contains("api.openai.com")
        assertThat(external.requestCount).isEqualTo(0)
        val blocked = env.sink.records.filter { it.blocked }
        assertThat(blocked).hasSize(1)
        assertThat(blocked.single().host).isEqualTo("api.openai.com")
        assertThat(blocked.single().path).isEqualTo("/v1/models")
        assertThat(blocked.single().status).isNull()
        assertThat(env.sink.records.first().status).isEqualTo(307)
        assertThat(env.sink.records.first().host).isEqualTo("localhost")
    }

    @Test
    fun `air gap blocks redirect to external host on stream with zero external requests`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = testDns)
        server.enqueue(loopbackRedirect(302, externalUrl("/v1/chat/completions")))
        external.enqueue(MockResponse().setResponseCode(200).setBody("""{"choices":[]}"""))
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)
        val config = env.llmConfig()

        val events = provider.streamChat(
            listOf(ChatMessage(id = "m1", role = ChatRole.USER, text = "hi", timestamp = 1L)),
            emptyList(),
            config,
        ).toList()

        assertThat(events).hasSize(1)
        val event = events.single()
        assertThat(event).isInstanceOf(LlmStreamEvent.Error::class.java)
        val message = (event as LlmStreamEvent.Error).message
        assertThat(message).contains("Air-Gap")
        assertThat(message).contains("api.openai.com")
        assertThat(external.requestCount).isEqualTo(0)
        assertThat(env.sink.records.any { it.blocked && it.host == "api.openai.com" }).isTrue()
        assertThat(env.sink.records.any { !it.blocked && it.status == 302 }).isTrue()
    }

    @Test
    fun `follows allowed redirect within loopback and logs every hop`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = testDns)
        server.enqueue(loopbackRedirect(302, secondLoopbackUrl()))
        second.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[{"id":"m1"}]}"""))
        val endpoint = OpenAiEndpoint(
            baseUrl = env.baseUrl,
            apiKey = TEST_API_KEY,
            providerId = "openai",
            headers = mapOf("X-Custom" to "42"),
            timeoutSec = 3,
        )

        val response = env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")

        assertThat(response.status).isEqualTo(200)
        assertThat(response.bodyText()).contains("m1")
        assertThat(server.takeRequest(1, TimeUnit.SECONDS)?.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
        val redirected = second.takeRequest(1, TimeUnit.SECONDS)
        assertThat(redirected).isNotNull()
        assertThat(redirected!!.path).isEqualTo("/v1/models")
        // Кросс-origin редирект не пересылает ключ и кастомные заголовки.
        assertThat(redirected.getHeader("Authorization")).isNull()
        assertThat(redirected.getHeader("X-Custom")).isNull()
        val records = env.sink.records
        assertThat(records.map { it.status }).containsExactly(302, 200).inOrder()
        assertThat(records[0].host).isEqualTo("localhost")
        assertThat(records[1].host).isEqualTo("127.0.0.1")
        assertThat(records.none { it.blocked }).isTrue()
    }

    @Test
    fun `follows external redirect with per-hop logging when air gap is off`() = runBlocking {
        val env = TestEnv(server, dns = testDns)
        server.enqueue(loopbackRedirect(301, externalUrl()))
        external.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val endpoint = OpenAiEndpoint(
            baseUrl = env.baseUrl,
            apiKey = TEST_API_KEY,
            providerId = "openai",
            headers = mapOf("X-Custom" to "42"),
            timeoutSec = 3,
        )

        val response = env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")

        assertThat(response.status).isEqualTo(200)
        assertThat(external.requestCount).isEqualTo(1)
        val request = external.takeRequest(1, TimeUnit.SECONDS)!!
        assertThat(request.getHeader("Authorization")).isNull()
        assertThat(request.getHeader("X-Custom")).isNull()
        val records = env.sink.records
        assertThat(records.map { it.host }).containsExactly("localhost", "api.openai.com").inOrder()
        assertThat(records.map { it.status }).containsExactly(301, 200).inOrder()
        assertThat(records.last().path).isEqualTo("/v1/models")
    }

    @Test
    fun `stream follows 307 redirect preserving method and body and logs both hops`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = testDns)
        server.enqueue(loopbackRedirect(307, secondLoopbackUrl("/v1/chat/completions")))
        second.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream; charset=utf-8")
                .setBody(
                    "data: {\"choices\":[{\"delta\":{\"content\":\"ок\"}}]}\n\n" +
                        "data: {\"choices\":[],\"usage\":{\"total_tokens\":7}}\n\n" +
                        "data: [DONE]\n\n"
                )
        )
        val provider = OpenAiLlmProvider(env.client, env.redactor, env.clock)

        val events = provider.streamChat(
            listOf(ChatMessage(id = "m1", role = ChatRole.USER, text = "hi", timestamp = 1L)),
            emptyList(),
            env.llmConfig(),
        ).toList()

        assertThat(events).containsExactly(
            LlmStreamEvent.Token("ок"),
            LlmStreamEvent.Done("ок", AgentSource.CLOUD, 7),
        ).inOrder()
        val firstRequest = server.takeRequest(1, TimeUnit.SECONDS)!!
        assertThat(firstRequest.method).isEqualTo("POST")
        val redirected = second.takeRequest(1, TimeUnit.SECONDS)!!
        assertThat(redirected.method).isEqualTo("POST")
        assertThat(redirected.path).isEqualTo("/v1/chat/completions")
        assertThat(redirected.body.readUtf8()).contains("\"stream\":true")
        assertThat(redirected.getHeader("Authorization")).isNull()
        val records = env.sink.records
        assertThat(records.map { it.status }).containsExactly(307, 200).inOrder()
        assertThat(records.map { it.host }).containsExactly("localhost", "127.0.0.1").inOrder()
    }

    @Test
    fun `redirect loop fails after max hops`() = runBlocking {
        val env = TestEnv(server, dns = testDns)
        repeat(10) { server.enqueue(loopbackRedirect(302, "/v1/models")) }
        val endpoint = OpenAiEndpoint(baseUrl = env.baseUrl, apiKey = TEST_API_KEY, providerId = "openai", timeoutSec = 3)

        val error = runCatching {
            env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(OpenAiHttpException::class.java)
        assertThat(error!!.message).contains("редирект")
        assertThat(server.requestCount).isEqualTo(6)
    }

    @Test
    fun `redirect without location is treated as http error`() = runBlocking {
        val env = TestEnv(server, dns = testDns)
        server.enqueue(MockResponse().setResponseCode(302))
        val endpoint = OpenAiEndpoint(baseUrl = env.baseUrl, apiKey = TEST_API_KEY, providerId = "openai", timeoutSec = 3)

        val error = runCatching {
            env.client.execute(endpoint, "POST", "/chat/completions", body = "{}".toRequestBody(OpenAiJsonMediaType), purpose = "llm.chat")
        }.exceptionOrNull()

        assertThat(error).isInstanceOf(OpenAiHttpException::class.java)
        assertThat((error as OpenAiHttpException).status).isEqualTo(302)
        assertThat(server.requestCount).isEqualTo(1)
    }
}
