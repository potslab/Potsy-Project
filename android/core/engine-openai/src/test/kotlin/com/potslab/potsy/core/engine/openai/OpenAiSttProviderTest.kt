package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.SttEngine
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import java.io.File
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Before
import org.junit.Test

class OpenAiSttProviderTest {
    private lateinit var server: MockWebServer
    private lateinit var audioFile: File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        audioFile = File.createTempFile("meeting", ".opus")
        audioFile.writeBytes("FAKE-OPUS-BYTES".toByteArray())
    }

    @After
    fun tearDown() {
        server.shutdown()
        audioFile.delete()
    }

    private fun loudFrame(bytes: Int): ByteArray =
        ByteArray(bytes) { index -> if (index % 2 == 0) 0x00 else 0x40 }

    private fun silentFrame(bytes: Int): ByteArray = ByteArray(bytes)

    private fun source(vararg frames: ByteArray): PcmAudioSource = object : PcmAudioSource {
        override fun frames(): Flow<ByteArray> = flow {
            frames.forEach { emit(it) }
        }
    }

    private fun provider(env: TestEnv, pcmSource: PcmAudioSource = PcmAudioSource.Empty): OpenAiSttProvider =
        OpenAiSttProvider(env.client, env.store, DefaultAudioUriReader(), pcmSource)

    @Test
    fun `transcribeFile sends multipart and maps segments to final and diarized`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(
                """{"text":"Привет мир","segments":[{"start":0.0,"end":1.5,"text":"Привет","avg_logprob":-0.1,"speaker":"Алексей"},{"start":1.5,"end":3.0,"text":"мир"}]}"""
            )
        )
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, chunkMs = 1000, diarization = true)

        val events = provider(env).transcribeFile(audioFile.absolutePath, settings).toList()

        assertThat(events).hasSize(4)
        val first = events[0] as SttEvent.Final
        assertThat(first.text).isEqualTo("Привет")
        assertThat(first.startMs).isEqualTo(0L)
        assertThat(first.endMs).isEqualTo(1500L)
        assertThat(first.confidence).isWithin(0.01f).of(0.9048f)
        val second = events[1] as SttEvent.Final
        assertThat(second.text).isEqualTo("мир")
        assertThat(second.startMs).isEqualTo(1500L)
        assertThat(second.endMs).isEqualTo(3000L)
        assertThat(second.confidence).isEqualTo(0.9f)
        val diarizedFirst = events[2] as SttEvent.Diarized
        assertThat(diarizedFirst.segment.text).isEqualTo("Привет")
        assertThat(diarizedFirst.segment.recordingId).isEqualTo("file")
        assertThat(diarizedFirst.segment.speaker.name).isEqualTo("Алексей")
        assertThat(diarizedFirst.segment.speaker.role).isEqualTo(SpeakerRole.OTHER)
        val diarizedSecond = events[3] as SttEvent.Diarized
        assertThat(diarizedSecond.segment.speaker.name).isEqualTo("Спикер 2")

        val request = server.takeRequest()
        assertThat(request.method).isEqualTo("POST")
        assertThat(request.path).isEqualTo("/v1/audio/transcriptions")
        assertThat(request.getHeader("Authorization")).isEqualTo("Bearer $TEST_API_KEY")
        assertThat(request.getHeader("Content-Type")).startsWith("multipart/form-data; boundary=")
        val body = request.body.readUtf8()
        assertThat(body).contains("name=\"file\"")
        assertThat(body).contains(".opus")
        assertThat(body).contains("name=\"model\"")
        assertThat(body).contains("whisper-1")
        assertThat(body).contains("name=\"response_format\"")
        assertThat(body).contains("verbose_json")
        assertThat(body).contains("FAKE-OPUS-BYTES")
    }

    @Test
    fun `transcribeFile json without segments and diarization off`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"text":"без сегментов","duration":2.5}""")
        )
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, diarization = false)

        val events = provider(env).transcribeFile(audioFile.absolutePath, settings).toList()

        assertThat(events).containsExactly(SttEvent.Final("без сегментов", 0L, 2500L, 0.9f))
        val body = server.takeRequest().body.readUtf8()
        assertThat(body).contains("name=\"response_format\"")
        assertThat(body).contains("json")
        assertThat(body).doesNotContain("verbose_json")
    }

    @Test
    fun `transcribeFile missing file emits error without request`() = runBlocking {
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())

        val events = provider(env).transcribeFile("/nonexistent/potsy/missing.opus", SttSettings()).toList()

        val error = events.single() as SttEvent.Error
        assertThat(error.message).contains("не найден")
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `transcribeFile http error emits redacted error`() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(401).setBody("""{"error":"bad key $TEST_API_KEY"}""")
        )
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())

        val events = provider(env).transcribeFile(audioFile.absolutePath, SttSettings(diarization = false)).toList()

        val error = events.single() as SttEvent.Error
        assertThat(error.message).contains("401")
        assertThat(error.message).contains("[REDACTED]")
        assertThat(error.message).doesNotContain(TEST_API_KEY)
    }

    @Test
    fun `startStreaming sends wav chunk and emits final`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"поток"}"""))
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, chunkMs = 100, diarization = false, vadEnabled = true)

        val events = provider(env, source(loudFrame(3200))).startStreaming(settings, recordingId = "rec-1").toList()

        assertThat(events).containsExactly(SttEvent.Final("поток", 0L, 0L, 0.9f))
        assertThat(server.requestCount).isEqualTo(1)
        val request = server.takeRequest()
        assertThat(request.path).isEqualTo("/v1/audio/transcriptions")
        val body = request.body.readUtf8()
        assertThat(body).contains("chunk_0.wav")
        assertThat(body).contains("RIFF")
        assertThat(body).contains("whisper-1")
        assertThat(body).contains("json")
    }

    @Test
    fun `startStreaming vad skips silence without requests`() = runBlocking {
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, chunkMs = 100, diarization = false, vadEnabled = true)

        val events = provider(env, source(silentFrame(3200))).startStreaming(settings, recordingId = "rec-1").toList()

        assertThat(events).isEmpty()
        assertThat(server.requestCount).isEqualTo(0)
    }

    @Test
    fun `startStreaming with vad off sends silence chunk`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"text":"тишина"}"""))
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, chunkMs = 100, diarization = false, vadEnabled = false)

        val events = provider(env, source(silentFrame(3200))).startStreaming(settings, recordingId = "rec-1").toList()

        assertThat(events).containsExactly(SttEvent.Final("тишина", 0L, 0L, 0.9f))
        assertThat(server.requestCount).isEqualTo(1)
    }

    @Test
    fun `startStreaming maps error response to error event`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))
        val env = TestEnv(server)
        env.store.setSttConfig(env.sttConfig())
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, chunkMs = 100, diarization = false)

        val events = provider(env, source(loudFrame(3200))).startStreaming(settings, recordingId = "rec-1").toList()

        val error = events.single() as SttEvent.Error
        assertThat(error.message).contains("500")
    }

    @Test
    fun `air gap blocks stt with zero requests`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(initialAirGapEnabled = true)
        val env = TestEnv(server, store = store)
        store.setSttConfig(env.sttConfig(baseUrl = "https://api.openai.com/v1"))
        val settings = SttSettings(engine = SttEngine.OPENAI_CLOUD, chunkMs = 100, diarization = false)

        val fileEvents = provider(env).transcribeFile(audioFile.absolutePath, settings).toList()
        val streamEvents = provider(env, source(loudFrame(3200))).startStreaming(settings, recordingId = "rec").toList()

        assertThat(fileEvents.filterIsInstance<SttEvent.Error>().single().message).contains("Air-Gap")
        assertThat(streamEvents.filterIsInstance<SttEvent.Error>().single().message).contains("Air-Gap")
        assertThat(server.requestCount).isEqualTo(0)
    }
}
