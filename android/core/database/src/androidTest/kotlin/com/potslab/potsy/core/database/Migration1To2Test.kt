package com.potslab.potsy.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Тест-шаблон миграции 1→2 (docs/01 §3.4). Запускается на устройстве/эмуляторе:
 * `./gradlew :core:database:connectedDemoDebugAndroidTest` (или debug androidTest).
 */
@RunWith(AndroidJUnit4::class)
class Migration1To2Test {

    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            InstrumentationRegistry.getInstrumentation(),
            PotsyDatabase::class.java,
        )

    @Test
    fun migrate1To2_addsPinnedColumnAndKeepsFts5Tables() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.targetContext.deleteDatabase(TEST_DB)

        val db: SupportSQLiteDatabase = helper.createDatabase(TEST_DB, 1)
        db.execSQL(
            "INSERT INTO recording_sessions(id, title, source, route, startedAt, durationMs, summary, createdAt) " +
                "VALUES('rec_1', 'Тест', 'PHONE', 'PHONE_MIC', 1, 1000, 'Саммари', 1)"
        )
        PotsyMigrations.MIGRATION_1_2.migrate(db)

        val columns = mutableListOf<String>()
        db.query("PRAGMA table_info(recording_sessions)").use { cursor ->
            val nameIndex = cursor.getColumnIndex("name")
            while (cursor.moveToNext()) columns += cursor.getString(nameIndex)
        }
        assertThat(columns).contains("pinned")

        val tables = mutableListOf<String>()
        db.query("SELECT name FROM sqlite_master WHERE type='table' AND name IN ('transcript_fts','vault_fts')")
            .use { cursor -> while (cursor.moveToNext()) tables += cursor.getString(0) }
        assertThat(tables).containsExactly("transcript_fts", "vault_fts")

        // Данные пережили миграцию: у существующей строки pinned = 0
        db.query("SELECT pinned FROM recording_sessions WHERE id = 'rec_1'").use { cursor ->
            assertThat(cursor.moveToFirst()).isTrue()
            assertThat(cursor.getInt(0)).isEqualTo(0)
        }
        db.close()
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
