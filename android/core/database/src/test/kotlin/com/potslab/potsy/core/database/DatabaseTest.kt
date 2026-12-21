package com.potslab.potsy.core.database

import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.database.entity.CallSessionEntity
import com.potslab.potsy.core.database.entity.CallTranscriptSegmentEntity
import com.potslab.potsy.core.database.entity.ChatMessageEntity
import com.potslab.potsy.core.database.entity.CompanionEntity
import com.potslab.potsy.core.database.entity.DailyDigestEntity
import com.potslab.potsy.core.database.entity.EmbeddingEntity
import com.potslab.potsy.core.database.entity.McpServerEntity
import com.potslab.potsy.core.database.entity.ModelConfigEntity
import com.potslab.potsy.core.database.entity.NetworkLogEntity
import com.potslab.potsy.core.database.entity.PromiseEntity
import com.potslab.potsy.core.database.entity.RecordingSessionEntity
import com.potslab.potsy.core.database.entity.StickerEntity
import com.potslab.potsy.core.database.entity.ToolCallEntity
import com.potslab.potsy.core.database.entity.TranscriptSegmentEntity
import com.potslab.potsy.core.database.entity.VaultEdgeEntity
import com.potslab.potsy.core.database.entity.VaultNodeEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DatabaseTest {

    private lateinit var db: PotsyDatabase
    private lateinit var fts: FtsIndex

    @Before
    fun setUp() {
        db = PotsyDatabase.inMemory(ApplicationProvider.getApplicationContext())
        fts = FtsIndex(db)
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun recording(id: String, title: String = "Встреча") =
        RecordingSessionEntity(
            id = id,
            title = title,
            source = "PHONE",
            route = "PHONE_MIC",
            startedAt = 1_766_314_800_000,
            durationMs = 600_000,
            summary = "Саммари встречи",
            tagsJson = """["работа","план"]""",
            waveformJson = "[0.1,0.5,0.9]",
            vaultPath = "Meetings/2026-12-21.md",
        )

    @Test
    fun `recording and transcript round trip with converters`() = runBlocking {
        db.recordingDao().upsert(recording("rec_1", "Заказ столика"))
        db.transcriptDao().insertAll(
            listOf(
                TranscriptSegmentEntity("seg_1", "rec_1", "Алексей", "USER", "Закажи столик на вечер", 0, 2_000, 0.95f),
                TranscriptSegmentEntity("seg_2", "rec_1", "Спикер 2", "CONTACT", "Столик на 20:00 подтверждён", 2_100, 4_500, 0.91f),
            )
        )
        val stored = db.recordingDao().getById("rec_1")!!
        assertThat(stored.title).isEqualTo("Заказ столика")
        assertThat(stored.tagsJson).contains("работа")
        assertThat(db.recordingDao().observeAll().first()).hasSize(1)
        val segments = db.transcriptDao().getForRecording("rec_1")
        assertThat(segments).hasSize(2)
        assertThat(segments.first().text).isEqualTo("Закажи столик на вечер")

        db.transcriptDao().renameSpeaker("rec_1", "Спикер 2", "Пряный")
        assertThat(db.transcriptDao().getForRecording("rec_1").last().speakerName).isEqualTo("Пряный")

        // Каскадное удаление транскрипта при удалении записи
        db.recordingDao().deleteById("rec_1")
        assertThat(db.transcriptDao().count()).isEqualTo(0)
    }

    @Test
    fun `stickers promises and pending count`() = runBlocking {
        db.recordingDao().upsert(recording("rec_1"))
        db.stickerDao().insertAll(
            listOf(
                StickerEntity(
                    id = "stk_1",
                    type = "TASK",
                    status = "PENDING",
                    title = "Купить молоко",
                    subtitle = "Домашние дела",
                    confidence = 0.88f,
                    recordingId = "rec_1",
                    createdAt = 1_000,
                    updatedAt = 1_000,
                    taskTitle = "Купить молоко",
                    taskPriority = "high",
                    taskDone = false,
                ),
                StickerEntity(
                    id = "stk_2",
                    type = "PROMISE",
                    status = "ACCEPTED",
                    title = "Перезвонить курьеру",
                    subtitle = "Доставка",
                    confidence = 0.81f,
                    createdAt = 2_000,
                    updatedAt = 2_000,
                    promiseText = "Перезвонить курьеру",
                    promiseFulfilled = false,
                ),
            )
        )
        assertThat(db.stickerDao().observeAll().first()).hasSize(2)
        assertThat(db.stickerDao().observePendingCount().first()).isEqualTo(1)
        assertThat(db.stickerDao().observeByRecording("rec_1").first().single().id).isEqualTo("stk_1")

        db.stickerDao().updateStatus("stk_1", "ACCEPTED", 3_000)
        assertThat(db.stickerDao().getById("stk_1")!!.status).isEqualTo("ACCEPTED")
        assertThat(db.stickerDao().observePendingCount().first()).isEqualTo(0)

        db.promiseDao().insertAll(
            listOf(
                PromiseEntity("pr_1", "stk_2", "Перезвонить курьеру", contact = "Курьер", createdAt = 2_000),
                PromiseEntity("pr_2", null, "Отправить отчёт", fulfilled = true, createdAt = 1_500),
            )
        )
        assertThat(db.promiseDao().observeAll().first()).hasSize(2)
        db.promiseDao().setFulfilled("pr_1", true)
        assertThat(db.promiseDao().getById("pr_1")!!.fulfilled).isTrue()
    }

    @Test
    fun `agent chat and tool calls are stored`() = runBlocking {
        db.chatMessageDao().insertAll(
            listOf(
                ChatMessageEntity("m_1", "USER", "Закажи столик", 100, turnId = "turn_1"),
                ChatMessageEntity("m_2", "ASSISTANT", "Столик на 20:00", 200, source = "LOCAL", turnId = "turn_1"),
            )
        )
        db.toolCallDao().insertAll(
            listOf(
                ToolCallEntity("tc_1", "turn_1", "search_transcripts", """{"query":"столик"}""", "RUNNING", startedAt = 110),
                ToolCallEntity("tc_2", "turn_1", "phone_prepare_call", "{}", "AWAITING_CONFIRMATION", startedAt = 150, requiresConfirmation = true),
            )
        )
        assertThat(db.chatMessageDao().observeAll().first()).hasSize(2)
        assertThat(db.chatMessageDao().getForTurn("turn_1")).hasSize(2)
        db.toolCallDao().updateResult("tc_1", "SUCCEEDED", """{"hits":1}""", 420)
        val updated = db.toolCallDao().observeByTurn("turn_1").first().first()
        assertThat(updated.status).isEqualTo("SUCCEEDED")
        assertThat(updated.durationMs).isEqualTo(420)
        db.chatMessageDao().clear()
        assertThat(db.chatMessageDao().count()).isEqualTo(0)
    }

    @Test
    fun `call sessions and transcript cascade`() = runBlocking {
        db.callDao().insertSessions(
            listOf(
                CallSessionEntity(
                    id = "call_1",
                    partyName = "Ресторан «Пряный»",
                    partyNumber = "+7 495 000-00-00",
                    direction = "OUTGOING",
                    mode = "SIP_VOIP",
                    state = "ACTIVE_AGENT",
                    startedAt = 10_000,
                    goal = "Забронировать столик на 20:00",
                    handsfree = true,
                    audioRoute = "ESP32_HANDSFREE",
                )
            )
        )
        db.callDao().insertTranscriptAll(
            listOf(
                CallTranscriptSegmentEntity("ct_1", "call_1", "Агент", "OTHER", "Здравствуйте, хочу забронировать столик", 0, 3_000),
                CallTranscriptSegmentEntity("ct_2", "call_1", "Администратор", "CONTACT", "На 20:00 есть стол на двоих", 3_200, 6_000),
            )
        )
        assertThat(db.callDao().observeSessions().first()).hasSize(1)
        assertThat(db.callDao().observeTranscript("call_1").first()).hasSize(2)
        db.callDao().finishSession("call_1", "ENDED", 22_000, 12_000)
        val session = db.callDao().getSession("call_1")!!
        assertThat(session.state).isEqualTo("ENDED")
        assertThat(session.durationMs).isEqualTo(12_000)
    }

    @Test
    fun `vault nodes edges and embeddings round trip`() = runBlocking {
        db.vaultDao().insertNodes(
            listOf(
                VaultNodeEntity(
                    path = "Ideas/Заметка.md",
                    name = "Заметка",
                    folder = "Ideas",
                    title = "Идея баннера",
                    content = "Проект Potsy и баннер",
                    frontmatterJson = """{"tags":"ideas"}""",
                    linksJson = """["Meetings/2026-12-21"]""",
                    tagsJson = """["ideas"]""",
                    updatedAt = 1_766_314_800_000,
                    wordCount = 12,
                ),
                VaultNodeEntity(
                    path = "Goals/Цель.md",
                    name = "Цель",
                    folder = "Goals",
                    title = "Цели года",
                    content = "Успеть на конференцию и собрать прототип",
                    updatedAt = 1_766_314_900_000,
                    wordCount = 8,
                ),
            )
        )
        db.vaultDao().insertEdges(listOf(VaultEdgeEntity("Ideas/Заметка.md", "Goals/Цель.md")))
        assertThat(db.vaultDao().observeNodes().first()).hasSize(2)
        assertThat(db.vaultDao().observeEdges().first()).hasSize(1)

        val embedding =
            EmbeddingEntity(
                id = "emb_1",
                ownerType = "vault",
                ownerId = "Ideas/Заметка.md",
                model = "minilm-ru",
                dim = 4,
                vector = floatArrayOf(0.1f, -0.2f, 0.3f, 0.4f),
                updatedAt = 1_000,
            )
        db.embeddingDao().upsert(embedding)
        val loaded = db.embeddingDao().getByOwner("Ideas/Заметка.md")!!
        assertThat(loaded.vector).hasLength(4)
        assertThat(loaded.vector[1]).isWithin(1e-5f).of(-0.2f)
        assertThat(db.embeddingDao().count()).isEqualTo(1)
    }

    @Test
    fun `companions models mcp network log and digest persist`() = runBlocking {
        db.companionDao().upsert(
            CompanionEntity(
                id = "esp32_1",
                name = "Potsy Cube",
                address = "AA:BB:CC:DD:EE:FF",
                firmwareVersion = "0.1.0",
                batteryPct = 74,
                bufferBytes = 12 * 1024,
                lastSeenAt = 1_000,
            )
        )
        assertThat(db.companionDao().getFirst()!!.batteryPct).isEqualTo(74)
        assertThat(db.companionDao().observeAll().first()).hasSize(1)

        db.modelConfigDao().insertAll(
            listOf(
                ModelConfigEntity("qwen3-1.7b", "LLM", "Qwen3 1.7B", "qwen3-1.7b", installed = true, active = true, sizeMb = 1100),
                ModelConfigEntity("gigaam-ctc", "STT", "GigaAM-v4 CTC int8", "gigaam-v4-ctc-int8", installed = true, sizeMb = 210),
            )
        )
        assertThat(db.modelConfigDao().observeAll().first()).hasSize(2)
        db.modelConfigDao().delete("qwen3-1.7b")
        assertThat(db.modelConfigDao().count()).isEqualTo(1)

        db.mcpServerDao().insertAll(
            listOf(
                McpServerEntity("fs", "filesystem", "http://127.0.0.1:4001/mcp", "STREAMABLE_HTTP", enabled = true),
                McpServerEntity("web", "web-search", "https://mcp.example/mcp", "SSE"),
            )
        )
        assertThat(db.mcpServerDao().observeAll().first()).hasSize(2)
        db.mcpServerDao().setEnabled("web", true)
        assertThat(db.mcpServerDao().observeAll().first().first { it.id == "web" }.enabled).isTrue()

        db.networkLogDao().insertAll(
            listOf(
                NetworkLogEntity("nl_1", 2_000, "api.openai.com", "POST", "/v1/chat/completions", "OpenAI", 512, 2048, false, "agent"),
                NetworkLogEntity("nl_2", 1_000, "huggingface.co", "GET", "/model.onnx", "HF", 0, 0, true, "blocked by air-gap"),
            )
        )
        assertThat(db.networkLogDao().observeRecent().first()).hasSize(2)
        assertThat(db.networkLogDao().observeRecent().first().first().host).isEqualTo("api.openai.com")

        db.dailyDigestDao().upsert(
            DailyDigestEntity(
                date = "2026-12-21",
                recordingMinutes = 148,
                conversations = 7,
                streakDays = 12,
                keyPointsJson = """[{"id":"k1","text":"План на неделю утверждён","rating":1}]""",
                focusTomorrow = "Забронировать переговорку",
                newStickersCount = 4,
                recordingsCount = 7,
            )
        )
        val digest = db.dailyDigestDao().observeLatest().first()!!
        assertThat(digest.recordingMinutes).isEqualTo(148)
        assertThat(digest.streakDays).isEqualTo(12)
    }

    @Test
    fun `fts query sanitizes input`() {
        assertThat(FtsIndex.toFtsMatchQuery("Закажи столик!")).isEqualTo("\"закажи\"* AND \"столик\"*")
        assertThat(FtsIndex.toFtsMatchQuery("   ")).isNull()
        assertThat(FtsIndex.toFtsMatchQuery("\" OR DELETE")).isEqualTo("\"or\"* AND \"delete\"*")
    }
}
