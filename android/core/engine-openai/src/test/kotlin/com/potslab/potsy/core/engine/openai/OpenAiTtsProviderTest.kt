package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.PiperVoice
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Dns
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class OpenAiTtsProviderTest {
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

    private val voice = PiperVoice(
        id = "alloy",
        name = "Alloy",
        lang = "ru",
        quality = "medium",
        sizeMb = 0,
    )

    private fun pcmBytes(size: Int): ByteArray =
        ByteArray(size) { index -> ((index % 251) - 125).toByte() }

    @Test
    fun `synthesize pcm splits into 4k chunks with last flag`() = runBlocking {
        val pcm = pcmBytes(9000)
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/pcm").setBody(okio.Buffer().write(pcm)))
        val env = TestEnv(server)
        env.store.setTtsConfig(env.ttsConfig())
        val provider = OpenAiTtsProvider(env.client, env.store, responseFormat = "pcm")

        val chunks = provider.synthesize("Привет", voice, speed = 1.25f).toList()

        assertThat(chunks).hasSize(3)
        assertThat(chunks.map { it.data.size }).containsExactly(4096, 4096, 808).inOrder()
        assertThat(chunks.map { it.sequence }).containsExactly(0, 1, 2).inOrder()
        assertThat(chunks.map { it.isLast }).containsExactly(false, false, true).inOrder()
        assertThat(chunks.all { it.sampleRate == 24_000 }).isTrue()
        val merged = ByteArrayOutputStream().also { out -> chunks.forEach { out.write(it.data) } }.toByteArray()
        assertThat(merged).isEqualTo(pcm)

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/audio/speech")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
        val body = openAiJson.parseToJsonElement(request.body.readUtf8()).jsonObject
        assertThat(body.getValue("model").jsonPrimitive.content).isEqualTo("tts-1")
        assertThat(body.getValue("input").jsonPrimitive.content).isEqualTo("Привет")
        assertThat(body.getValue("voice").jsonPrimitive.content).isEqualTo("alloy")
        assertThat(body.getValue("response_format").jsonPrimitive.content).isEqualTo("pcm")
        assertThat(body.getValue("speed").jsonPrimitive.double).isEqualTo(1.25)
    }

    @Test
    fun `synthesize wav decodes header sample rate and pcm payload`() = runBlocking {
        val pcm = pcmBytes(1200)
        val wav = WavCodec.encodePcm16(pcm, sampleRate = 22_050)
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/wav").setBody(okio.Buffer().write(wav)))
        val env = TestEnv(server)
        env.store.setTtsConfig(env.ttsConfig())
        val provider = OpenAiTtsProvider(env.client, env.store, responseFormat = "wav")

        val chunks = provider.synthesize("Привет", null, speed = 1.0f).toList()

        assertThat(chunks).hasSize(1)
        val chunk = chunks.single()
        assertThat(chunk.isLast).isTrue()
        assertThat(chunk.sampleRate).isEqualTo(22_050)
        assertThat(chunk.data).isEqualTo(pcm)
        val body = openAiJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertThat(body.getValue("response_format").jsonPrimitive.content).isEqualTo("wav")
        assertThat(body.getValue("voice").jsonPrimitive.content).isEqualTo("alloy")
    }

    @Test
    fun `wav with non 16 bit samples is rejected`() = runBlocking {
        val pcm = pcmBytes(400)
        val wav = WavCodec.encodePcm16(pcm, sampleRate = 24_000)
        wav[34] = 8
        wav[35] = 0
        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "audio/wav").setBody(okio.Buffer().write(wav)))
        val env = TestEnv(server)
        env.store.setTtsConfig(env.ttsConfig())
        val provider = OpenAiTtsProvider(env.client, env.store, responseFormat = "wav")

        val error = runCatching { provider.synthesize("x", null).toList() }.exceptionOrNull()

        assertThat(error).isInstanceOf(IllegalArgumentException::class.java)
        assertThat(error!!.message).contains("16-bit")
    }

    @Test
    fun `http error on speech is thrown redacted`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"bad key $TEST_API_KEY"}"""))
        val env = TestEnv(server)
        env.store.setTtsConfig(env.ttsConfig())
        val provider = OpenAiTtsProvider(env.client, env.store)

        val error = runCatching { provider.synthesize("x", null).toList() }.exceptionOrNull()

        assertThat(error).isInstanceOf(OpenAiHttpException::class.java)
        assertThat(error!!.message).contains("401")
        assertThat(error.message).doesNotContain(TEST_API_KEY)
    }

    @Test
    fun `air gap blocks tts with zero requests`() = runBlocking {
        val dns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> =
                if (hostname == "api.openai.com") listOf(InetAddress.getByName("127.0.0.1")) else Dns.SYSTEM.lookup(hostname)
        }
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store, dns = dns)
        val external = server.url("/v1").newBuilder().host("api.openai.com").build().toString()
        store.setTtsConfig(env.ttsConfig(baseUrl = external))
        val provider = OpenAiTtsProvider(env.client, env.store)

        val error = runCatching { provider.synthesize("x", null).toList() }.exceptionOrNull()

        assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(error!!.message).contains("Air-Gap")
        assertThat(server.requestCount).isEqualTo(0)
        assertThat(env.sink.records.single().blocked).isTrue()
    }

    @Test
    fun `preview merges chunks into single audio chunk`() = runBlocking {
        val pcm = pcmBytes(5000)
        server.enqueue(MockResponse().setResponseCode(200).setBody(okio.Buffer().write(pcm)))
        val env = TestEnv(server)
        env.store.setTtsConfig(env.ttsConfig())
        val provider = OpenAiTtsProvider(env.client, env.store, responseFormat = "pcm")

        val preview = provider.preview(voice)

        assertThat(preview.isLast).isTrue()
        assertThat(preview.sequence).isEqualTo(0)
        assertThat(preview.sampleRate).isEqualTo(24_000)
        assertThat(preview.data).isEqualTo(pcm)
        val body = openAiJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertThat(body.getValue("input").jsonPrimitive.content).isEqualTo(OpenAiTtsProvider.PREVIEW_TEXT)
    }

    @Test
    fun `mp3 decoding is unsupported on jvm`() {
        val counter = AtomicInteger(0)
        val error = runCatching {
            counter.incrementAndGet()
            AudioDecoders.decode(ByteArray(32), "audio/mpeg", "mp3")
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(UnsupportedOperationException::class.java)
        assertThat(counter.get()).isEqualTo(1)
    }
}
