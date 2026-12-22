package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.engine.openai.NetworkGate
import com.potslab.potsy.core.engine.openai.OpenAiCompatibleClient
import com.potslab.potsy.core.engine.openai.OpenAiLlmProvider
import com.potslab.potsy.core.engine.openai.StoreNetworkPolicy
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.security.SecretRedactor
import java.net.InetAddress
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class RoutingLlmProviderTest {

    private lateinit var server: MockWebServer
    private lateinit var cloudServer: MockWebServer
    private val clock = FixedClockProvider(1_000_000L)
    private val dispatchers = UnconfinedDispatchers()
    private val sink = RecordingNetworkLogSink()

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        cloudServer = MockWebServer().also { it.start() }
    }

    @After
    fun tearDown() {
        server.shutdown()
        cloudServer.shutdown()
    }

    private fun sseResponse(content: String = "Ок"): MockResponse =
        MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "text/event-stream; charset=utf-8")
            .setBody(
                "data: {\"choices\":[{\"delta\":{\"content\":\"$content\"}}]}\n\n" +
                    "data: {\"choices\":[],\"usage\":{\"total_tokens\":3}}\n\n" +
                    "data: [DONE]\n\n"
            )

    private fun localUrl(): String = server.url("/v1").toString()

    private fun externalUrl(port: Int = server.port): String = "http://api.openai.test:$port/v1"

    private fun openAi(store: FakeConfigStore, customDns: Boolean = true, log: RecordingNetworkLogSink = sink): OpenAiLlmProvider {
        val gate = NetworkGate(StoreNetworkPolicy(store), log, clock, SecretRedactor.Default)
        val builder = OkHttpClient.Builder()
        if (customDns) {
            builder.dns(object : Dns {
                override fun lookup(hostname: String): List<InetAddress> = listOf(InetAddress.getByName("127.0.0.1"))
            })
        }
        val client =
            OpenAiCompatibleClient(
                httpClient = builder.build(),
                networkGate = gate,
                redactor = SecretRedactor.Default,
                safeStorage = null,
                clock = clock,
                dispatchers = dispatchers,
            )
        return OpenAiLlmProvider(client, SecretRedactor.Default, clock)
    }

    private fun routing(
        store: FakeConfigStore,
        settings: FakeSettingsRepository,
    ): RoutingLlmProvider = RoutingLlmProvider(openAi(store), store, settings)

    private fun config(baseUrl: String, model: String = "test-model"): LlmProviderConfig =
        LlmProviderConfig(providerId = "test", providerName = "Test", baseUrl = baseUrl, model = model, timeoutSec = 5)

    private fun messages(): List<ChatMessage> =
        listOf(ChatMessage(id = "m1", role = ChatRole.USER, text = "Привет", timestamp = 1L))

    @Test
    fun `local endpoint rewrite Done source to LOCAL`() = runBlocking {
        server.enqueue(sseResponse("Привет"))
        val store = FakeConfigStore(mainConfig = config(localUrl()))
        val provider = routing(store, FakeSettingsRepository())

        val events = provider.streamChat(messages(), emptyList(), config(localUrl())).toList()

        val done = events.filterIsInstance<LlmStreamEvent.Done>().single()
        assertThat(done.fullText).isEqualTo("Привет")
        assertThat(done.source).isEqualTo(AgentSource.LOCAL)
        assertThat(events.filterIsInstance<LlmStreamEvent.Token>().map { it.text }).containsExactly("Привет")
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `external endpoint keeps source CLOUD`() = runBlocking {
        server.enqueue(sseResponse("Из облака"))
        val store = FakeConfigStore(mainConfig = config(externalUrl()))
        val provider = routing(store, FakeSettingsRepository())

        val events = provider.streamChat(messages(), emptyList(), config(externalUrl())).toList()

        val done = events.filterIsInstance<LlmStreamEvent.Done>().single()
        assertThat(done.source).isEqualTo(AgentSource.CLOUD)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `blank config baseUrl resolves from main config store`() = runBlocking {
        server.enqueue(sseResponse("Ок"))
        val store = FakeConfigStore(mainConfig = config(localUrl()))
        val provider = routing(store, FakeSettingsRepository())

        val events = provider.streamChat(messages(), emptyList(), LlmProviderConfig(baseUrl = "")).toList()

        assertThat(events.filterIsInstance<LlmStreamEvent.Done>().single().source).isEqualTo(AgentSource.LOCAL)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `air gap blocks external endpoint with zero network requests`() = runBlocking {
        val store = FakeConfigStore(mainConfig = config(externalUrl()), profile = RoutingProfile.AIR_GAP)
        val settings = FakeSettingsRepository(privacy = PrivacySettings(airGap = true), routing = RoutingPolicy(profile = RoutingProfile.AIR_GAP, allowCloud = false, fallbackToCloud = false))
        val provider = routing(store, settings)

        val events = provider.streamChat(messages(), emptyList(), config(externalUrl())).toList()

        assertThat(events).containsExactly(LlmStreamEvent.Error("Локальная модель не настроена"))
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(sink.records).isEmpty()
    }

    @Test
    fun `settings routingPolicy AIR_GAP alone blocks external endpoint`() = runBlocking {
        val store = FakeConfigStore(mainConfig = config(externalUrl()), profile = RoutingProfile.HYBRID, airGap = false)
        val settings = FakeSettingsRepository(routing = RoutingPolicy(profile = RoutingProfile.AIR_GAP, allowCloud = false, fallbackToCloud = false))
        val provider = routing(store, settings)

        val events = provider.streamChat(messages(), emptyList(), config(externalUrl())).toList()

        assertThat(events).containsExactly(LlmStreamEvent.Error("Локальная модель не настроена"))
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `air gap allows loopback endpoint`() = runBlocking {
        server.enqueue(sseResponse("Локально"))
        val store = FakeConfigStore(mainConfig = config(localUrl()), profile = RoutingProfile.AIR_GAP, airGap = true)
        val settings = FakeSettingsRepository(privacy = PrivacySettings(airGap = true), routing = RoutingPolicy(profile = RoutingProfile.AIR_GAP, allowCloud = false, fallbackToCloud = false))
        val provider = routing(store, settings)

        val events = provider.streamChat(messages(), emptyList(), config(localUrl())).toList()

        val done = events.filterIsInstance<LlmStreamEvent.Done>().single()
        assertThat(done.source).isEqualTo(AgentSource.LOCAL)
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `LOCAL_CLOUD falls back to cloud when allowed`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"message":"local down"}}"""))
        cloudServer.enqueue(sseResponse("Облако"))
        val cloudUrl = externalUrl(cloudServer.port)
        val store =
            FakeConfigStore(
                mainConfig = config(localUrl(), "local-model"),
                profile = RoutingProfile.LOCAL_CLOUD,
            ).also {
                it.providers["openai"] =
                    OpenAiProvider(id = "openai", name = "OpenAI", baseUrl = cloudUrl, apiKey = "")
            }
        val settings =
            FakeSettingsRepository(
                privacy = PrivacySettings(allowCloudFallback = true),
                routing = RoutingPolicy(profile = RoutingProfile.LOCAL_CLOUD, allowCloud = true, fallbackToCloud = true, cloudProviderId = "openai"),
            )
        val provider = routing(store, settings)

        val events = provider.streamChat(messages(), emptyList(), config(localUrl(), "local-model")).toList()

        val done = events.filterIsInstance<LlmStreamEvent.Done>().single()
        assertThat(done.fullText).isEqualTo("Облако")
        assertThat(done.source).isEqualTo(AgentSource.CLOUD)
        assertThat(server.requestCount).isEqualTo(1)
        assertThat(cloudServer.requestCount).isEqualTo(1)
    }

    @Test
    fun `LOCAL_CLOUD does not fall back when fallbackToCloud is false or cloud fallback privacy disabled`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"message":"local down"}}"""))
        val cloudUrl = externalUrl(cloudServer.port)
        val store =
            FakeConfigStore(
                mainConfig = config(localUrl(), "local-model"),
                profile = RoutingProfile.LOCAL_CLOUD,
            ).also {
                it.providers["openai"] =
                    OpenAiProvider(id = "openai", name = "OpenAI", baseUrl = cloudUrl, apiKey = "")
            }
        val settings =
            FakeSettingsRepository(
                privacy = PrivacySettings(allowCloudFallback = false),
                routing = RoutingPolicy(profile = RoutingProfile.LOCAL_CLOUD, allowCloud = true, fallbackToCloud = true, cloudProviderId = "openai"),
            )
        val provider = routing(store, settings)

        val events = provider.streamChat(messages(), emptyList(), config(localUrl(), "local-model")).toList()

        assertThat(events.filterIsInstance<LlmStreamEvent.Error>()).isNotEmpty()
        assertThat(cloudServer.requestCount).isEqualTo(0)
    }

    @Test
    fun `LOCAL_CLOUD does not fall back when allowCloud false`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("""{"error":{"message":"local down"}}"""))
        val cloudUrl = externalUrl(cloudServer.port)
        val store =
            FakeConfigStore(
                mainConfig = config(localUrl(), "local-model"),
                profile = RoutingProfile.LOCAL_CLOUD,
            ).also {
                it.providers["openai"] =
                    OpenAiProvider(id = "openai", name = "OpenAI", baseUrl = cloudUrl, apiKey = "")
            }
        val settings =
            FakeSettingsRepository(
                privacy = PrivacySettings(allowCloudFallback = true),
                routing = RoutingPolicy(profile = RoutingProfile.LOCAL_CLOUD, allowCloud = false, fallbackToCloud = true, cloudProviderId = "openai"),
            )
        val provider = routing(store, settings)

        val events = provider.streamChat(messages(), emptyList(), config(localUrl(), "local-model")).toList()

        assertThat(events.filterIsInstance<LlmStreamEvent.Error>()).isNotEmpty()
        assertThat(cloudServer.requestCount).isEqualTo(0)
    }

    @Test
    fun `testConnection and listModels in air gap refuse external without network`() = runBlocking {
        val store = FakeConfigStore(mainConfig = config(externalUrl()), profile = RoutingProfile.AIR_GAP, airGap = true)
        val settings = FakeSettingsRepository(privacy = PrivacySettings(airGap = true))
        val provider = routing(store, settings)

        val test = provider.testConnection(config(externalUrl()))
        assertThat(test.ok).isFalse()
        assertThat(test.message).contains("Air-Gap")
        assertThat(provider.listModels(config(externalUrl()))).isEmpty()
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `testConnection works for loopback provider`() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"data":[{"id":"model-a"},{"id":"model-b"}]}""")
        )
        val store = FakeConfigStore(mainConfig = config(localUrl()))
        val provider = routing(store, FakeSettingsRepository())

        val test = provider.testConnection(config(localUrl()))
        assertThat(test.ok).isTrue()
        assertThat(test.modelsFound).isEqualTo(2)
    }

    @Test
    fun `blank main config uses local background config in HYBRID and CLOUD_LOCAL`() = runBlocking {
        server.enqueue(sseResponse("Фон 1"))
        server.enqueue(sseResponse("Фон 2"))
        val store =
            FakeConfigStore(
                mainConfig = config(""),
                backgroundConfig = config(localUrl()),
                profile = RoutingProfile.HYBRID,
            )
        val provider = routing(store, FakeSettingsRepository())

        val hybrid = provider.streamChat(messages(), emptyList(), LlmProviderConfig(baseUrl = "")).toList()
        assertThat(hybrid.filterIsInstance<LlmStreamEvent.Done>().single().fullText).isEqualTo("Фон 1")
        assertThat(hybrid.filterIsInstance<LlmStreamEvent.Done>().single().source).isEqualTo(AgentSource.LOCAL)

        store.profile = RoutingProfile.CLOUD_LOCAL
        val cloudLocal = provider.streamChat(messages(), emptyList(), LlmProviderConfig(baseUrl = "")).toList()
        assertThat(cloudLocal.filterIsInstance<LlmStreamEvent.Done>().single().fullText).isEqualTo("Фон 2")
        assertThat(cloudLocal.filterIsInstance<LlmStreamEvent.Done>().single().source).isEqualTo(AgentSource.LOCAL)
        assertThat(server.requestCount).isEqualTo(2)
    }

    @Test
    fun `isLocalEndpoint classifies local and external hosts`() {
        listOf(
            "http://localhost:11434/v1",
            "http://127.0.0.1:1234/v1",
            "http://10.0.2.2:11434/v1",
            "http://192.168.1.50:1234/v1",
            "http://172.16.0.1:8080/v1",
            "http://[::1]:8080/v1",
            "http://potsy.local:11434/v1",
        ).forEach { assertThat(RoutingLlmProvider.isLocalEndpoint(it)).isTrue() }
        listOf(
            "https://api.openai.com/v1",
            "https://openrouter.ai/api/v1",
            "http://8.8.8.8:80/v1",
            "http://172.32.0.1:8080/v1",
            "",
            "not-a-url",
        ).forEach { assertThat(RoutingLlmProvider.isLocalEndpoint(it)).isFalse() }
    }
}
