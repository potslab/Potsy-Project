package com.potslab.potsy.prod.audio

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.engine.openai.WavCodec
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.SttEvent
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TranscriptSegment
import com.potslab.potsy.core.model.VadSettings
import java.io.File
import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class AudioPipelineServiceTest {

    @get:Rule val temp = TemporaryFolder()

    private class TestDispatchers(private val dispatcher: CoroutineDispatcher) : DispatcherProvider {
        override val main: CoroutineDispatcher = dispatcher
        override val io: CoroutineDispatcher = dispatcher
        override val default: CoroutineDispatcher = dispatcher
    }

    private class FakePcmSource : PcmSource {
        var onFrame: ((ByteArray) -> Unit)? = null
        var onError: ((String) -> Unit)? = null
        var startError: String? = null
        var startCount = 0
        var stopCount = 0
        var closed = false

        override fun start(onFrame: (ByteArray) -> Unit, onError: (String) -> Unit): String? {
            startCount++
            startError?.let { return it }
            this.onFrame = onFrame
            this.onError = onError
            return null
        }

        override fun stop() {
            stopCount++
        }

        override fun close() {
            closed = true
        }

        fun emit(frame: ByteArray) {
            onFrame?.invoke(frame)
        }

        fun fail(message: String) {
            onError?.invoke(message)
        }
    }

    private class FakeTranscriber(
        private var result: CaptureTranscription,
    ) : CaptureTranscriber {
        var lastWav: File? = null
        var fileExistedDuringCall = false
        var calls = 0

        override suspend fun transcribe(wavFile: File, sessionId: String): CaptureTranscription {
            calls++
            lastWav = wavFile
            fileExistedDuringCall = wavFile.exists()
            return result
        }
    }

    private class FakeStore : CaptureSessionStore {
        val saved = mutableListOf<CapturedSession>()
        val postProcessed = mutableListOf<String>()

        override suspend fun save(session: CapturedSession): String {
            saved += session
            return "Transcripts/test-${session.sessionId}.md"
        }

        override suspend fun postProcess(session: CapturedSession) {
            postProcessed += session.sessionId
        }
    }

    private fun toneFrame(amplitude: Double, phaseSamples: Int = 0, freqHz: Double = 440.0): ByteArray {
        val samples = 320
        val out = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val t = (i + phaseSamples).toDouble() / 16_000.0
            val value = (sin(2 * PI * freqHz * t) * amplitude * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun silenceFrame(): ByteArray = ByteArray(640)

    private fun TestScope.newService(
        source: FakePcmSource,
        transcriber: CaptureTranscriber,
        store: FakeStore,
        launcher: AudioServiceLauncher = AudioServiceLauncher.NO_OP,
        vad: VadSettings = VadSettings(threshold = 0.5f, minSpeechMs = 200, silencePauseMs = 200, mergeGapMs = 200, sensitivity = 0.5f),
    ): DefaultAudioPipelineService {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return DefaultAudioPipelineService(
            sourceFactory = PcmSourceFactory { source },
            transcriber = transcriber,
            sessionStore = store,
            audioLevelBus = AudioLevelBus(),
            clock = FixedClockProvider(1_000_000L),
            audioDir = File(temp.root, "audio"),
            serviceLauncher = launcher,
            vadSettingsProvider = { vad },
            dispatchers = TestDispatchers(dispatcher),
        )
    }

    @Test
    fun `capture emits events in contract order and saves session`() = runTest {
        val source = FakePcmSource()
        val transcriber =
            FakeTranscriber(
                CaptureTranscription(
                    segments =
                        listOf(
                            TranscriptSegment(
                                id = "s1",
                                recordingId = "rec",
                                speaker = com.potslab.potsy.core.model.SpeakerLabel(
                                    "Вы",
                                    com.potslab.potsy.core.model.SpeakerRole.USER,
                                ),
                                text = "Привет",
                                startMs = 0,
                                endMs = 500,
                            )
                        ),
                    recognized = true,
                )
            )
        val store = FakeStore()
        val service = newService(source, transcriber, store)
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        assertThat(service.state.value.running).isTrue()
        val sessionId = service.state.value.sessionId!!
        val wavFile = File(temp.root, "audio/$sessionId.wav")

        repeat(15) { source.emit(toneFrame(0.6, it * 320)) } // 300 мс речи
        repeat(12) { source.emit(silenceFrame()) } // 240 мс тишины — закрывает сегмент VAD
        runCurrent()
        assertThat(wavFile.exists()).isTrue()
        assertThat(service.recentLevels.value.rms).isGreaterThan(0f)

        service.stopCapture()
        advanceUntilIdle()
        collector.cancel()

        val started = events.filterIsInstance<CaptureEvent.Started>()
        val levels = events.filterIsInstance<CaptureEvent.Level>()
        val segments = events.filterIsInstance<CaptureEvent.Segment>()
        val saved = events.filterIsInstance<CaptureEvent.VaultSaved>()
        val stopped = events.filterIsInstance<CaptureEvent.Stopped>()

        assertThat(started).hasSize(1)
        assertThat(started.single().sessionId).isEqualTo(sessionId)
        assertThat(levels).isNotEmpty()
        // ≤30 Гц: 540 мс записи → не больше 18 уровней.
        assertThat(levels.size).isAtMost(18)
        assertThat(segments).hasSize(1)
        assertThat(segments.single().segment.text).isEqualTo("Привет")
        assertThat(saved).hasSize(1)
        assertThat(saved.single().path).startsWith("Transcripts/")
        assertThat(stopped).hasSize(1)
        assertThat(stopped.single().sessionId).isEqualTo(sessionId)

        val order =
            listOf(
                events.indexOfFirst { it is CaptureEvent.Started },
                events.indexOfFirst { it is CaptureEvent.Level },
                events.indexOfLast { it is CaptureEvent.Level },
                events.indexOfFirst { it is CaptureEvent.Segment },
                events.indexOfFirst { it is CaptureEvent.VaultSaved },
                events.indexOfFirst { it is CaptureEvent.Stopped },
            )
        assertThat(order).isInStrictOrder()

        assertThat(service.state.value.running).isFalse()
        assertThat(source.stopCount).isAtLeast(1)
        assertThat(transcriber.calls).isEqualTo(1)
        assertThat(transcriber.fileExistedDuringCall).isTrue()
        assertThat(store.saved).hasSize(1)
        assertThat(store.saved.single().audioPath).isEqualTo(wavFile.absolutePath)
        assertThat(store.saved.single().segments.map { it.text }).containsExactly("Привет")
        assertThat(store.postProcessed).containsExactly(sessionId)

        val decoded = WavCodec.decode(wavFile.readBytes())
        assertThat(decoded.sampleRate).isEqualTo(16_000)
        assertThat(decoded.pcm.size).isEqualTo(27 * 640)
        // Сегмент VAD закрылся по тишине и попал в сохранённую сессию.
        assertThat(store.saved.single().waveform).isNotEmpty()
    }

    @Test
    fun `unrecognized capture marks segments as not transcribed`() = runTest {
        val source = FakePcmSource()
        val transcriber = FakeTranscriber(CaptureTranscription(emptyList(), recognized = false))
        val store = FakeStore()
        val service = newService(source, transcriber, store)
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        repeat(15) { source.emit(toneFrame(0.6, it * 320)) }
        service.stopCapture()
        advanceUntilIdle()
        collector.cancel()

        val segments = events.filterIsInstance<CaptureEvent.Segment>()
        assertThat(segments).isNotEmpty()
        assertThat(segments.all { it.segment.text == DefaultAudioPipelineService.UNRECOGNIZED_TEXT }).isTrue()
        assertThat(segments.first().segment.text).isEqualTo("не расшифровано")
        assertThat(events.filterIsInstance<CaptureEvent.VaultSaved>()).hasSize(1)
        assertThat(events.filterIsInstance<CaptureEvent.Stopped>()).hasSize(1)
        assertThat(events.filterIsInstance<CaptureEvent.Error>()).isEmpty()
        assertThat(store.saved.single().segments.first().text).isEqualTo("не расшифровано")
    }

    @Test
    fun `missing microphone permission surfaces a clear error and does not start`() = runTest {
        val source = FakePcmSource().apply { startError = AndroidPcmSource.ERROR_NO_PERMISSION }
        val store = FakeStore()
        val service = newService(source, FakeTranscriber(CaptureTranscription(emptyList(), true)), store)
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        advanceUntilIdle()
        collector.cancel()

        val error = events.filterIsInstance<CaptureEvent.Error>().single()
        assertThat(error.message).isEqualTo(AndroidPcmSource.ERROR_NO_PERMISSION)
        assertThat(error.message).contains("разрешите доступ")
        assertThat(service.state.value.running).isFalse()
        assertThat(service.state.value.sessionId).isNull()
        assertThat(source.startCount).isEqualTo(1)
        assertThat(store.saved).isEmpty()
        assertThat(File(temp.root, "audio").listFiles().orEmpty()).isEmpty()
    }

    @Test
    fun `unknown source start failure maps to user-facing recording error`() = runTest {
        val source = FakePcmSource().apply { startError = "SECURITY_EXCEPTION_STACKTRACE" }
        val service = newService(source, FakeTranscriber(CaptureTranscription(emptyList(), true)), FakeStore())
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        advanceUntilIdle()
        collector.cancel()

        val error = events.filterIsInstance<CaptureEvent.Error>().single()
        assertThat(error.message).isEqualTo(AndroidPcmSource.ERROR_READ)
        assertThat(error.message).doesNotContain("SECURITY_EXCEPTION")
    }

    @Test
    fun `foreground service launch failure stops capture and reports user error`() = runTest {
        val source = FakePcmSource()
        val failingLauncher =
            object : AudioServiceLauncher {
                override fun start(sessionId: String): Boolean = false

                override fun stop() = Unit
            }
        val store = FakeStore()
        val service = newService(source, FakeTranscriber(CaptureTranscription(emptyList(), true)), store, failingLauncher)
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        advanceUntilIdle()
        collector.cancel()

        val error = events.filterIsInstance<CaptureEvent.Error>().single()
        assertThat(error.message).contains("фоновую запись")
        assertThat(service.state.value.running).isFalse()
        assertThat(source.stopCount).isAtLeast(1)
        assertThat(store.saved).isEmpty()
    }

    @Test
    fun `source read error mid-capture fails capture cleanly`() = runTest {
        val source = FakePcmSource()
        val store = FakeStore()
        val service = newService(source, FakeTranscriber(CaptureTranscription(emptyList(), true)), store)
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        val sessionId = service.state.value.sessionId!!
        source.emit(toneFrame(0.6, 0))
        source.fail(AndroidPcmSource.ERROR_READ)
        advanceUntilIdle()
        collector.cancel()

        assertThat(service.state.value.running).isFalse()
        val error = events.filterIsInstance<CaptureEvent.Error>().single()
        assertThat(error.message).isEqualTo(AndroidPcmSource.ERROR_READ)
        assertThat(File(temp.root, "audio/$sessionId.wav").exists()).isFalse()
        assertThat(store.saved).isEmpty()
    }

    @Test
    fun `stop button in notification stops active capture`() = runTest {
        val source = FakePcmSource()
        val store = FakeStore()
        val service = newService(source, FakeTranscriber(CaptureTranscription(emptyList(), recognized = false)), store)
        val events = mutableListOf<CaptureEvent>()
        val collector = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { service.events.collect { events += it } }
        runCurrent()

        service.startCapture(RecordingSource.PHONE)
        repeat(5) { source.emit(toneFrame(0.6, it * 320)) }
        PotsyAudioRuntime.requestStop()
        advanceUntilIdle()
        collector.cancel()

        assertThat(service.state.value.running).isFalse()
        assertThat(events.filterIsInstance<CaptureEvent.Stopped>()).hasSize(1)
        assertThat(events.filterIsInstance<CaptureEvent.VaultSaved>()).hasSize(1)
        assertThat(store.saved).hasSize(1)
    }

    @Test
    fun `prod transcriber maps stt finals and errors`() = runTest {
        val configStore = com.potslab.potsy.prod.FakeConfigStore()
        configStore.backgroundConfig =
            com.potslab.potsy.core.model.LlmProviderConfig(baseUrl = "https://api.example.com/v1", model = "gpt-4o-mini")
        val cloud = SttSettings(engine = com.potslab.potsy.core.model.SttEngine.OPENAI_CLOUD)

        val okStt =
            object : com.potslab.potsy.core.contracts.SttProvider {
                override fun startStreaming(settings: SttSettings, recordingId: String) =
                    kotlinx.coroutines.flow.emptyFlow<SttEvent>()

                override fun transcribeFile(uri: String, settings: SttSettings) =
                    kotlinx.coroutines.flow.flowOf(
                        SttEvent.Partial("При"),
                        SttEvent.Final("Привет", startMs = 100, endMs = 600, confidence = 0.9f),
                    )
            }
        val file = File(temp.root, "a.wav").apply { writeBytes(ByteArray(44)) }
        val ok =
            ProdCaptureTranscriber(okStt, configStore, sttSettings = { cloud }).transcribe(file, "rec_1")
        assertThat(ok.recognized).isTrue()
        assertThat(ok.segments).hasSize(1)
        assertThat(ok.segments.single().text).isEqualTo("Привет")
        assertThat(ok.segments.single().id).isEqualTo("rec_1_seg_1")

        val errorStt =
            object : com.potslab.potsy.core.contracts.SttProvider {
                override fun startStreaming(settings: SttSettings, recordingId: String) =
                    kotlinx.coroutines.flow.emptyFlow<SttEvent>()

                override fun transcribeFile(uri: String, settings: SttSettings) =
                    kotlinx.coroutines.flow.flowOf(SttEvent.Error("timeout"))
            }
        val failed =
            ProdCaptureTranscriber(errorStt, configStore, sttSettings = { cloud }).transcribe(file, "rec_2")
        assertThat(failed.recognized).isFalse()
        assertThat(failed.segments).isEmpty()

        // Локальный enginе / пустой background → распознавание не идёт, сессия «не расшифровано».
        val notConfigured =
            ProdCaptureTranscriber(okStt, configStore, sttSettings = { SttSettings(engine = com.potslab.potsy.core.model.SttEngine.GIGAAM_LOCAL) })
                .transcribe(file, "rec_3")
        assertThat(notConfigured.recognized).isFalse()
        assertThat(notConfigured.segments).isEmpty()
    }
}
