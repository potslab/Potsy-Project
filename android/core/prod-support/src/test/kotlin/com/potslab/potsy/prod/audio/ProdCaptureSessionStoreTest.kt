package com.potslab.potsy.prod.audio

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.database.PotsyDatabase
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TranscriptSegment
import com.potslab.potsy.prod.ProdStickerRepository
import java.io.File
import kotlinx.coroutines.runBlocking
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
class ProdCaptureSessionStoreTest {

    @get:Rule val temp = TemporaryFolder()

    private lateinit var db: PotsyDatabase
    private val clock = FixedClockProvider(1_700_000_000_000L)

    @Before
    fun setUp() {
        db = PotsyDatabase.inMemory(ApplicationProvider.getApplicationContext())
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun session(sessionId: String = "rec_1", text: String = "Привет, мир"): CapturedSession =
        CapturedSession(
            sessionId = sessionId,
            source = RecordingSource.PHONE,
            route = AudioRoute.PHONE_MIC,
            startedAt = 1_699_999_000_000L,
            durationMs = 12_000L,
            segments =
                listOf(
                    TranscriptSegment(
                        id = "${sessionId}_seg_1",
                        recordingId = sessionId,
                        speaker = SpeakerLabel("Вы", SpeakerRole.USER),
                        text = text,
                        startMs = 0,
                        endMs = 1000,
                        confidence = 0.9f,
                    )
                ),
            audioPath = "/tmp/audio/$sessionId.wav",
            waveform = listOf(0.1f, 0.4f),
        )

    private fun newStore(summarizer: SessionSummarizer): Pair<ProdCaptureSessionStore, ProdStickerRepository> {
        val stickers = ProdStickerRepository(clock)
        val store =
            ProdCaptureSessionStore(
                recordingDao = db.recordingDao(),
                transcriptDao = db.transcriptDao(),
                stickerRepository = stickers,
                summarizer = summarizer,
                transcriptsDir = File(temp.root, "transcripts"),
                clock = clock,
            )
        return store to stickers
    }

    @Test
    fun `save persists room rows and markdown transcript`() = runBlocking {
        val (store, _) = newStore(SessionSummarizer { _, _ -> SummaryResult.Unavailable("модель недоступна") })

        val path = store.save(session())

        assertThat(path).startsWith("Transcripts/")
        assertThat(path).endsWith("-rec_1.md")
        val row = db.recordingDao().getById("rec_1")
        assertThat(row).isNotNull()
        assertThat(row!!.summary).isEqualTo(ProdCaptureSessionStore.SUMMARY_PROCESSING)
        assertThat(row.vaultPath).isEqualTo(path)
        val segments = db.transcriptDao().getForRecording("rec_1")
        assertThat(segments).hasSize(1)
        assertThat(segments.single().text).isEqualTo("Привет, мир")

        val file = File(File(temp.root, "transcripts"), path.substringAfterLast('/'))
        assertThat(file.exists()).isTrue()
        val markdown = file.readText()
        assertThat(markdown).contains("title:")
        assertThat(markdown).contains("## Стенограмма")
        assertThat(markdown).contains("Привет, мир")
        assertThat(markdown).contains("recording_id: rec_1")
    }

    @Test
    fun `postProcess success stores summary and created stickers`() = runBlocking {
        val sticker =
            Sticker(
                id = "stk_rec_1_1",
                type = StickerType.TASK,
                status = StickerStatus.PENDING,
                title = "Подготовить релиз",
                subtitle = "до пятницы",
                confidence = 0.9f,
                recordingId = "rec_1",
                createdAt = clock.nowMillis(),
                updatedAt = clock.nowMillis(),
            )
        val successSummarizer =
            SessionSummarizer { sessionId, transcript ->
                assertThat(sessionId).isEqualTo("rec_1")
                assertThat(transcript).contains("Привет, мир")
                SummaryResult.Success(
                    summary =
                        MeetingSummary(
                            title = "Встреча по релизу",
                            summary = "Обсудили запуск.",
                            bullets = listOf("Релиз в пятницу"),
                            actionItems = listOf("Подготовить релиз"),
                            generatedAt = clock.nowMillis(),
                        ),
                    stickers = listOf(sticker),
                )
            }
        val (store, stickers) = newStore(successSummarizer)
        val captured = session()

        val path = store.save(captured)
        store.postProcess(captured)

        val row = db.recordingDao().getById("rec_1")!!
        assertThat(row.title).isEqualTo("Встреча по релизу")
        assertThat(row.summary).isEqualTo("Обсудили запуск.")
        assertThat(row.stickerCount).isEqualTo(1)
        assertThat(stickers.stickers.value.any { it.id == sticker.id }).isTrue()
        val markdown = File(File(temp.root, "transcripts"), path.substringAfterLast('/')).readText()
        assertThat(markdown).contains("## Саммари")
        assertThat(markdown).contains("Обсудили запуск.")
        assertThat(markdown).contains("- [ ] Подготовить релиз")
    }

    @Test
    fun `postProcess without model marks session as not transcribed`() = runBlocking {
        val (store, stickers) = newStore(SessionSummarizer { _, _ -> SummaryResult.Unavailable("модель недоступна") })
        val captured = session(sessionId = "rec_e4_nomodel")

        store.save(captured)
        store.postProcess(captured)

        val row = db.recordingDao().getById("rec_e4_nomodel")!!
        assertThat(row.summary).isEqualTo("не расшифровано")
        assertThat(row.stickerCount).isEqualTo(0)
        assertThat(stickers.stickers.value.none { it.recordingId == "rec_e4_nomodel" }).isTrue()
    }

    @Test
    fun `postProcess throws from summarizer are swallowed and marked not transcribed`() = runBlocking {
        val (store, _) = newStore(SessionSummarizer { _, _ -> throw IllegalStateException("boom") })
        val captured = session()

        store.save(captured)
        store.postProcess(captured)

        val row = db.recordingDao().getById("rec_1")!!
        assertThat(row.summary).isEqualTo("не расшифровано")
    }
}
