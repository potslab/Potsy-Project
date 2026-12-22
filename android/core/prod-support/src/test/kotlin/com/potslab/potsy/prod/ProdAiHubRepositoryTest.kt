package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.engine.openai.OpenAiEmbeddingProvider
import com.potslab.potsy.core.engine.openai.OpenAiSttProvider
import com.potslab.potsy.core.engine.openai.OpenAiTtsProvider
import com.potslab.potsy.core.model.AudioChunk
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProdAiHubRepositoryTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private lateinit var env: ProdTestEnv
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        env = ProdTestEnv(tempFolder.newFolder())
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
        env.dispose()
    }

    private fun modelsResponse(vararg ids: String): MockResponse {
        val data = ids.joinToString(",") { """{"id":"$it","object":"model"}""" }
        return MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody("""{"object":"list","data":[$data]}""")
    }

    private fun provider(id: String = "ollama", baseUrl: String = server.url("/v1").toString(), apiKey: String = ""): OpenAiProvider =
        OpenAiProvider(id = id, name = "Ollama", baseUrl = baseUrl, apiKey = apiKey, timeoutSec = 5)

    @Test
    fun `provider persists between instances and api key stays only in SafeStorage`() = runBlocking {
        val apiKey = listOf("sk", "local", "test", "123456").joinToString("-")
        val added = env.aiHub.addProvider(provider(apiKey = apiKey))
        assertThat(added).isInstanceOf(AppResult.Success::class.java)

        val providers = env.aiHub.providers.awaitValue { list -> list.any { it.id == "ollama" } }
        assertThat(providers.first { it.id == "ollama" }.apiKey).isEqualTo(apiKey)
        assertThat(env.safeStorage.get("provider.ollama.apiKey")).isEqualTo(apiKey)

        val rawValues = env.dataStore.data.first().asMap().values.filterIsInstance<String>().joinToString("\n")
        assertThat(rawValues).contains("ollama")
        assertThat(rawValues).contains(""""apiKey":""""")
        assertThat(rawValues).doesNotContain(apiKey)
        assertThat(env.safeStorage.keys()).contains("provider.ollama.apiKey")

        val reloadedStore = env.newAiStore(env.newSettings())
        val reloadedProviders = reloadedStore.providers.awaitValue { list -> list.any { it.id == "ollama" } }
        val stored = reloadedProviders.first { it.id == "ollama" }
        assertThat(stored.baseUrl).isEqualTo(server.url("/v1").toString())
        assertThat(stored.apiKey).isEqualTo(apiKey)
        assertThat(reloadedStore.providerConfig("ollama")?.apiKey).isEqualTo(apiKey)
    }

    @Test
    fun `testProvider returns real model count and openAiModels returns provider list`() = runBlocking {
        env.aiHub.addProvider(provider())
        val modelsJson = """{"object":"list","data":[{"id":"model-a","object":"model"},{"id":"model-b","object":"model"}]}"""
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(modelsJson))
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(modelsJson))

        val test = env.aiHub.testProvider("ollama")
        assertThat(test.ok).isTrue()
        assertThat(test.modelsFound).isEqualTo(2)
        assertThat(test.message).contains("Соединение установлено")
        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("GET")
        assertThat(request.path).isEqualTo("/v1/models")

        val provider = env.aiHub.providers.awaitValue { list -> list.any { it.id == "ollama" } }.first { it.id == "ollama" }
        val models = env.aiHub.openAiModels(provider).first()
        assertThat(models).containsExactly("model-a", "model-b").inOrder()
        assertThat(server.takeRequest().path).isEqualTo("/v1/models")
    }

    @Test
    fun `testProvider reports http error and unknown provider`() = runBlocking {
        env.aiHub.addProvider(provider())
        server.enqueue(
            MockResponse()
                .setResponseCode(500)
                .setHeader("Content-Type", "application/json")
                .setBody("""{"error":{"message":"boom"}}""")
        )
        val failed = env.aiHub.testProvider("ollama")
        assertThat(failed.ok).isFalse()
        assertThat(failed.message).contains("HTTP 500")
        assertThat(failed.modelsFound).isEqualTo(0)

        val missing = env.aiHub.testProvider("nope")
        assertThat(missing.ok).isFalse()
        assertThat(missing.message).contains("не найден")
    }

    @Test
    fun `selected models routing profile and audio settings persist`() = runBlocking {
        val apiKey = listOf("sk", "select", "key", "654321").joinToString("-")
        env.aiHub.addProvider(provider(apiKey = apiKey))
        env.aiHub.selectMainModel("ollama", "model-a")
        env.aiHub.selectBackgroundModel("ollama", "model-b")
        env.aiHub.setRoutingProfile(RoutingProfile.CLOUD_LOCAL)
        env.aiHub.updateSttSettings(SttSettings(variantId = "gigaam-v4-rntt-int8", diarization = false))
        env.aiHub.updateTtsSettings(TtsSettings(voiceId = "ru_dmitri_medium", speed = 1.2f))
        env.aiHub.updateVadSettings(VadSettings(threshold = 0.4f, sensitivity = 0.3f))

        val main = env.aiHub.mainLlmConfig.awaitValue { it.model == "model-a" }
        assertThat(main.providerId).isEqualTo("ollama")
        assertThat(main.baseUrl).isEqualTo(server.url("/v1").toString())
        assertThat(main.apiKey).isEqualTo(apiKey)
        assertThat(main.routingProfile).isEqualTo(RoutingProfile.CLOUD_LOCAL)
        val background = env.aiHub.backgroundLlmConfig.awaitValue { it.model == "model-b" }
        assertThat(background.baseUrl).isEqualTo(server.url("/v1").toString())

        val settings2 = env.newSettings()
        val store2 = env.newAiStore(settings2)
        val hub2 = env.newAiHub(store = store2)
        val main2 = hub2.mainLlmConfig.awaitValue { it.model == "model-a" }
        assertThat(main2.baseUrl).isEqualTo(server.url("/v1").toString())
        assertThat(main2.providerName).isEqualTo("Ollama")
        assertThat(main2.apiKey).isEqualTo(apiKey)
        assertThat(hub2.backgroundLlmConfig.awaitValue { it.model == "model-b" }.providerId).isEqualTo("ollama")
        assertThat(hub2.routingProfile.awaitValue { it == RoutingProfile.CLOUD_LOCAL }).isEqualTo(RoutingProfile.CLOUD_LOCAL)
        assertThat(hub2.sttSettings.awaitValue { it.variantId == "gigaam-v4-rntt-int8" }.diarization).isFalse()
        assertThat(hub2.ttsSettings.awaitValue { it.voiceId == "ru_dmitri_medium" }.speed).isEqualTo(1.2f)
        assertThat(hub2.vadSettings.awaitValue { it.threshold == 0.4f }.sensitivity).isEqualTo(0.3f)
    }

    @Test
    fun `unselected provider yields empty baseUrl and removing provider resets selection`() = runBlocking {
        assertThat(env.aiHub.mainLlmConfig.value.baseUrl).isEmpty()
        env.aiHub.addProvider(provider())
        env.aiHub.selectMainModel("ollama", "model-a")
        assertThat(env.aiHub.mainLlmConfig.awaitValue { it.model == "model-a" }.baseUrl).isNotEmpty()

        env.aiHub.removeProvider("ollama")
        val reset = env.aiHub.mainLlmConfig.awaitValue { it.providerId == "local" }
        assertThat(reset.baseUrl).isEmpty()
        assertThat(env.safeStorage.get("provider.ollama.apiKey")).isNull()
        val providers = env.aiHub.providers.awaitValue { list -> list.none { it.id == "ollama" } }
        assertThat(providers).isNotEmpty()
        assertThat(providers.none { it.id == "ollama" }).isTrue()
    }

    @Test
    fun `air gap blocks external and lan providers without network call`() = runBlocking {
        env.aiHub.addProvider(provider(id = "cloud", baseUrl = "https://api.example.invalid/v1"))
        env.settings.setAirGap(true)

        val blocked = env.aiHub.testProvider("cloud")
        assertThat(blocked.ok).isFalse()
        assertThat(blocked.message).contains("Air-Gap")
        assertThat(server.requestCount).isEqualTo(0)

        val log = env.settings.networkLog.awaitValue { list ->
            list.any { it.blockedByAirGap && it.host.contains("example.invalid") }
        }
        assertThat(log.first { it.host.contains("example.invalid") }.blockedByAirGap).isTrue()

        env.aiHub.addProvider(provider(id = "lan", baseUrl = "http://192.168.1.50:1234/v1"))
        val lanBlocked = env.aiHub.testProvider("lan")
        assertThat(lanBlocked.ok).isFalse()
        assertThat(lanBlocked.message).contains("Air-Gap")
    }

    @Test
    fun `air gap profile blocks and unconfigured providers are safe`() = runBlocking {
        env.aiHub.setRoutingProfile(RoutingProfile.AIR_GAP)
        env.aiHub.addProvider(provider(id = "cloud", baseUrl = "https://api.example.invalid/v1"))
        val blocked = env.aiHub.testProvider("cloud")
        assertThat(blocked.ok).isFalse()
        assertThat(blocked.message).contains("Air-Gap")
        assertThat(server.requestCount).isEqualTo(0)

        env.aiHub.setRoutingProfile(RoutingProfile.HYBRID)
        val noConfig = LlmProviderConfig()
        val llmResult = env.llm.testConnection(noConfig)
        assertThat(llmResult.ok).isFalse()
        assertThat(llmResult.message).isEqualTo("Провайдер не настроен")
        assertThat(env.llm.listModels(noConfig)).isEmpty()
        val streamEvent = env.llm.streamChat(emptyList(), emptyList(), noConfig).first()
        assertThat(streamEvent).isInstanceOf(LlmStreamEvent.Error::class.java)

        val embedding = ProdEmbeddingProvider(OpenAiEmbeddingProvider(env.client, env.aiStore), env.aiStore)
        assertThat(embedding.embed(listOf("hello"))).isEmpty()

        val stt = ProdSttProvider(OpenAiSttProvider(env.client, env.aiStore), env.aiStore)
        val sttEvent = stt.transcribeFile("content://missing", SttSettings()).first()
        assertThat(sttEvent).isInstanceOf(SttEvent.Error::class.java)
        assertThat((sttEvent as SttEvent.Error).message).isEqualTo("Провайдер не настроен")

        val tts = ProdTtsProvider(OpenAiTtsProvider(env.client, env.aiStore), env.aiStore)
        val chunks: List<AudioChunk> = tts.synthesize("Привет", null, 1f).toList()
        assertThat(chunks).isEmpty()
        val preview = tts.preview(PiperVoice("ru_irina_medium", "Ирина", "ru", "medium", 63))
        assertThat(preview.data).isEmpty()
    }

    @Test
    fun `catalog filters and local import returns explicit error`() = runBlocking {
        env.aiHub.searchLiteRt("qwen")
        assertThat(env.aiHub.liteRtCatalog.value.map { it.id }).containsExactly("qwen3-1.7b", "qwen3-4b")
        assertThat(env.aiHub.catalogQuery.value).isEqualTo("qwen")
        env.aiHub.filterPiper(lang = "en", quality = "high")
        assertThat(env.aiHub.piperCatalog.value.map { it.id }).containsExactly("en_lessac_high")
        val imported = env.aiHub.importLocalModel("content://models/x.litertlm", com.potslab.potsy.core.model.ModelLayer.LLM)
        assertThat(imported).isInstanceOf(AppResult.Error::class.java)
        assertThat((imported as AppResult.Error).message).contains("Импорт моделей вне прототипа")
        val benchmark = env.aiHub.runBenchmark("qwen3-1.7b")
        assertThat(benchmark.ttftMs).isEqualTo(0)
        assertThat(env.aiHub.benchmark.value).isEqualTo(benchmark)
    }

    @Test
    fun `provider validation rejects bad url duplicate and external cleartext`() = runBlocking {
        val bad = env.aiHub.addProvider(provider(baseUrl = "not-a-url"))
        assertThat(bad).isInstanceOf(AppResult.Error::class.java)
        val externalHttp = env.aiHub.addProvider(provider(id = "remote-http", baseUrl = "http://api.example.com/v1"))
        assertThat(externalHttp).isInstanceOf(AppResult.Error::class.java)
        assertThat((externalHttp as AppResult.Error).message).contains("HTTPS")
        val externalHttps = env.aiHub.addProvider(provider(id = "remote-https", baseUrl = "https://api.example.com/v1"))
        assertThat(externalHttps).isInstanceOf(AppResult.Success::class.java)
        val lan = env.aiHub.addProvider(provider(id = "lan", baseUrl = "http://192.168.1.50:1234/v1"))
        assertThat(lan).isInstanceOf(AppResult.Success::class.java)
        env.aiHub.addProvider(provider())
        val duplicate = env.aiHub.addProvider(provider())
        assertThat(duplicate).isInstanceOf(AppResult.Error::class.java)
        assertThat((duplicate as AppResult.Error).message).contains("уже существует")
    }

    @Suppress("unused")
    private fun fixedClock(): FixedClockProvider = FixedClockProvider(1_000L)
}
