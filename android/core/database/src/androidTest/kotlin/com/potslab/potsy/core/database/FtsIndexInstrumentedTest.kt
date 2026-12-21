package com.potslab.potsy.core.database

import android.content.Context
import androidx.room.useReaderConnection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.database.entity.RecordingSessionEntity
import com.potslab.potsy.core.database.entity.TranscriptSegmentEntity
import com.potslab.potsy.core.database.entity.VaultNodeEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Сквозная проверка FTS5 на устройстве/эмуляторе через production-путь
 * `PotsyDatabase.build` (bundled SQLite с модулем fts5): таблицы создаются,
 * `FtsIndex.searchTranscripts`/`searchVault` читают snippet и BM25-ранг.
 */
@RunWith(AndroidJUnit4::class)
class FtsIndexInstrumentedTest {

    private lateinit var context: Context
    private lateinit var db: PotsyDatabase
    private lateinit var fts: FtsIndex

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        context.deleteDatabase(TEST_DB)
        db = PotsyDatabase.build(context, TEST_DB)
        fts = FtsIndex(db)
    }

    @After
    fun tearDown() {
        db.close()
        context.deleteDatabase(TEST_DB)
    }

    @Test
    fun productionDatabaseCreatesFts5TablesOnDevice(): Unit =
        runBlocking {
            val tables =
                db.useReaderConnection { transactor ->
                    transactor.usePrepared(
                        "SELECT name FROM sqlite_master WHERE type='table' " +
                            "AND name IN ('transcript_fts','vault_fts') ORDER BY name"
                    ) { stmt ->
                        val result = mutableListOf<String>()
                        while (stmt.step()) result += stmt.getText(0)
                        result
                    }
                }
            assertThat(tables).containsExactly("transcript_fts", "vault_fts")
        }

    @Test
    fun searchTranscriptsReturnsRussianSnippetAndNegativeBm25Score(): Unit =
        runBlocking {
            fts.indexTranscriptSegment("seg_1", "rec_1", "Алексей", "Закажи столик на вечер в Пряном")
            fts.indexTranscriptSegment("seg_2", "rec_1", "Агент", "Курьер уточняет время доставки")

            val hits = fts.searchTranscripts("СТОЛИК")
            assertThat(hits).hasSize(1)
            val hit = hits.single()
            assertThat(hit.id).isEqualTo("seg_1")
            assertThat(hit.parentId).isEqualTo("rec_1")
            assertThat(hit.title).isEqualTo("Алексей")
            assertThat(hit.snippet).contains("[столик]")
            assertThat(hit.score).isLessThan(0f)
        }

    @Test
    fun searchVaultCoversIndexUpdateDeleteAndRebuild(): Unit =
        runBlocking {
            val note =
                VaultNodeEntity(
                    path = "Meetings/2026-12-21.md",
                    name = "2026-12-21",
                    folder = "Meetings",
                    title = "Встреча по продукту",
                    content = "Обсудили баннер Potsy и график релизов",
                    updatedAt = 1_766_314_800_000,
                    wordCount = 7,
                )
            fts.indexVaultNode(note)
            val hits = fts.searchVault("баннер")
            assertThat(hits).hasSize(1)
            val hit = hits.single()
            assertThat(hit.id).isEqualTo(note.path)
            assertThat(hit.parentId).isEqualTo(note.path)
            assertThat(hit.title).isEqualTo("Встреча по продукту")
            assertThat(hit.snippet).contains("[баннер]")
            assertThat(hit.score).isLessThan(0f)

            // Обновление заметки переиндексирует запись
            fts.indexVaultNode(note.copy(title = "Встреча по релизу", content = "Обсудили график релизов"))
            assertThat(fts.searchVault("баннер")).isEmpty()
            assertThat(fts.searchVault("релизу").single().id).isEqualTo(note.path)

            fts.deleteVaultNode(note.path)
            assertThat(fts.searchVault("релизу")).isEmpty()

            // rebuild восстанавливает оба индекса из основных таблиц
            db.recordingDao().upsert(
                RecordingSessionEntity(
                    id = "rec_rb",
                    title = "Встреча",
                    source = "PHONE",
                    route = "PHONE_MIC",
                    startedAt = 1_766_314_800_000,
                    durationMs = 600_000,
                    summary = "Саммари",
                )
            )
            db.transcriptDao().insertAll(
                listOf(
                    TranscriptSegmentEntity(
                        "seg_rb",
                        "rec_rb",
                        "Алексей",
                        "USER",
                        "Забронируй столик на 20:00",
                        0,
                        2_000,
                        0.95f,
                    )
                )
            )
            db.vaultDao().insertNodes(listOf(note))
            fts.rebuild()

            assertThat(fts.searchTranscripts("столик").single().id).isEqualTo("seg_rb")
            assertThat(fts.searchVault("баннер").single().id).isEqualTo(note.path)
        }

    private companion object {
        const val TEST_DB = "fts-index-test.db"
    }
}
