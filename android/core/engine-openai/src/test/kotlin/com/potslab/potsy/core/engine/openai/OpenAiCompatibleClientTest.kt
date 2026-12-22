package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.NetworkCallRecord
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class OpenAiCompatibleClientTest {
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

    private val localDns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> =
            if (hostname == "api.openai.com") {
                listOf(InetAddress.getByName("127.0.0.1"))
            } else {
                Dns.SYSTEM.lookup(hostname)
            }
    }

    private fun externalBaseUrl(): String =
        server.url("/v1").newBuilder().host("api.openai.com").build().toString()

    @Test
    fun `normalizeBaseUrl adds scheme and v1`() {
        val env = TestEnv(server)
        assertThat(env.client.normalizeBaseUrl("api.example.com")).isEqualTo("https://api.example.com/v1")
        assertThat(env.client.normalizeBaseUrl("https://api.example.com/")).isEqualTo("https://api.example.com/v1")
        assertThat(env.client.normalizeBaseUrl("https://openrouter.ai/api/v1/")).isEqualTo("https://openrouter.ai/api/v1")
        assertThat(env.client.normalizeBaseUrl("http://127.0.0.1:1234/v1?key=secret#frag"))
            .isEqualTo("http://127.0.0.1:1234/v1")
        assertThat(env.client.normalizeBaseUrl("  https://host.example/v1  ")).isEqualTo("https://host.example/v1")
        assertThat(env.client.normalizeBaseUrl("")).isEqualTo("")
    }

    @Test
    fun `sends bearer token and custom headers and logs call`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val env = TestEnv(server)
        val endpoint = OpenAiEndpoint(
            baseUrl = env.baseUrl,
            apiKey = TEST_API_KEY,
            providerId = "openai",
            headers = mapOf("HTTP-Referer" to "https://potsy.local", "X-Custom" to "42"),
            timeoutSec = 3,
        )
        val response = env.client.execute(endpoint, "get", "/models", body = null, purpose = "llm.models")
        assertThat(response.status).isEqualTo(200)

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).isEqualTo("/v1/models")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
        assertThat(request.getHeader("HTTP-Referer")).isEqualTo("https://potsy.local")
        assertThat(request.getHeader("X-Custom")).isEqualTo("42")

        val record = env.sink.records.single()
        assertThat(record.method).isEqualTo("GET")
        assertThat(record.host).isEqualTo("localhost")
        assertThat(record.path).isEqualTo("/v1/models")
        assertThat(record.status).isEqualTo(200)
        assertThat(record.blocked).isFalse()
        assertThat(record.latencyMs).isAtLeast(0)
        assertThat(record.provider).isEqualTo("openai")
        assertThat(record.purpose).isEqualTo("llm.models")
        assertThat(record.timestamp).isEqualTo(env.clock.nowMillis())
    }

    @Test
    fun `uses api key from SafeStorage when config key is blank`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val storage = FixedSafeStorage()
        storage.put("provider.openai.apiKey", TEST_API_KEY)
        val env = TestEnv(server, safeStorage = storage)
        val endpoint = OpenAiEndpoint(baseUrl = env.baseUrl, apiKey = "", providerId = "openai", timeoutSec = 3)
        env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        val request = server.takeRequest()
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
    }

    @Test
    fun `http error message redacts api key echo`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401)
                .setBody("""{"error":{"message":"Incorrect API key provided: $TEST_API_KEY"}}""")
        )
        val env = TestEnv(server)
        val endpoint = OpenAiEndpoint(baseUrl = env.baseUrl, apiKey = TEST_API_KEY, providerId = "openai", timeoutSec = 3)
        val body = "{}".toRequestBody(OpenAiJsonMediaType)
        val error = runCatching {
            env.client.execute(endpoint, "POST", "/chat/completions?api_key=$TEST_API_KEY", body = body, purpose = "llm.chat")
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(OpenAiHttpException::class.java)
        val message = error!!.message.orEmpty()
        assertThat(message).contains("HTTP 401")
        assertThat(message).contains("[REDACTED]")
        assertThat(message).doesNotContain(TEST_API_KEY)
        val record = env.sink.records.last()
        assertThat(record.path).doesNotContain("?")
        assertThat(record.path).doesNotContain(TEST_API_KEY)
        assertThat(record.status).isEqualTo(401)
    }

    @Test
    fun `network log strips query and redacts secrets`() = runBlocking {
        val env = TestEnv(server, clock = FixedClockProvider(777L))
        env.gate.record(
            NetworkCallRecord(
                method = "post",
                host = "api.example.com",
                path = "/v1/chat/completions?api_key=leaksecret123",
                status = 200,
                latencyMs = 12,
                blocked = false,
                timestamp = 0,
                provider = "openai",
                purpose = "llm.chat",
            )
        )
        env.gate.record(
            NetworkCallRecord(
                method = "GET",
                host = "api.example.com",
                path = "/v1/$TEST_API_KEY/foo",
                status = 200,
                blocked = false,
            )
        )
        assertThat(env.sink.records).hasSize(2)
        val first = env.sink.records[0]
        assertThat(first.method).isEqualTo("POST")
        assertThat(first.path).isEqualTo("/v1/chat/completions")
        assertThat(first.timestamp).isEqualTo(777L)
        val second = env.sink.records[1]
        assertThat(second.path).isEqualTo("/v1/[REDACTED]/foo")
        assertThat(second.path).doesNotContain(TEST_API_KEY)
    }

    @Test
    fun `air gap blocks external host with zero requests`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = localDns, clock = FixedClockProvider(4321L))
        val endpoint = OpenAiEndpoint(
            baseUrl = externalBaseUrl(),
            apiKey = TEST_API_KEY,
            providerId = "openai",
            timeoutSec = 3,
        )
        val error = runCatching {
            env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(error!!.message).contains("Air-Gap")
        assertThat(error.message).contains("api.openai.com")
        assertThat(server.requestCount).isEqualTo(0)
        val record = env.sink.records.single()
        assertThat(record.blocked).isTrue()
        assertThat(record.status).isNull()
        assertThat(record.latencyMs).isEqualTo(0)
        assertThat(record.host).isEqualTo("api.openai.com")
        assertThat(record.path).isEqualTo("/v1/models")
        assertThat(record.timestamp).isEqualTo(4321L)
    }

    @Test
    fun `air gap allows loopback host`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store)
        val endpoint = OpenAiEndpoint(baseUrl = env.baseUrl, apiKey = TEST_API_KEY, providerId = "openai", timeoutSec = 3)
        val response = env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        assertThat(response.status).isEqualTo(200)
        assertThat(server.requestCount).isEqualTo(1)
        assertThat(env.sink.records.single().blocked).isFalse()
    }

    @Test
    fun `air gap blocks lan host unless explicitly allowed`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store)
        val endpoint = OpenAiEndpoint(
            baseUrl = "http://192.168.1.10:1234/v1",
            apiKey = TEST_API_KEY,
            providerId = "lan-local",
            timeoutSec = 1,
        )
        val error = runCatching {
            env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(env.sink.records.single().blocked).isTrue()
        assertThat(env.sink.records.single().host).isEqualTo("192.168.1.10")

        store.allowLanHost("192.168.1.10")
        // После явного разрешения LAN шлюз пропускает хост (HTTP не выполняем — проверяем только гейт).
        env.gate.ensureAllowed(
            okhttp3.HttpUrl.Builder().scheme("http").host("192.168.1.10").port(1234).addPathSegment("v1").build(),
            "GET",
            "lan-local",
            "llm.models",
        )
        assertThat(env.sink.records).hasSize(1)
    }

    @Test
    fun `non air gap allows external host`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"data":[]}"""))
        val env = TestEnv(server, dns = localDns)
        val endpoint = OpenAiEndpoint(
            baseUrl = externalBaseUrl(),
            apiKey = TEST_API_KEY,
            providerId = "openai",
            timeoutSec = 3,
        )
        val response = env.client.execute(endpoint, "GET", "/models", body = null, purpose = "llm.models")
        assertThat(response.status).isEqualTo(200)
        assertThat(server.requestCount).isEqualTo(1)
        assertThat(env.sink.records.single().blocked).isFalse()
    }
}
