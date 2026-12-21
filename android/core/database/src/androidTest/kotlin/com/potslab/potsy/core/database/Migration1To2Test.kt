package com.potslab.potsy.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Тест-шаблон миграции 1→2 (docs/01 §3.4) на драйвере bundled SQLite (модуль FTS5).
 * Запускается на устройстве/эмуляторе: `./gradlew :core:database:connectedDebugAndroidTest`.
 */
@RunWith(AndroidJUnit4::class)
class Migration1To2Test {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(
            instrumentation = instrumentation,
            file = File(instrumentation.targetContext.cacheDir, TEST_DB),
            driver = BundledSQLiteDriver(),
            databaseClass = PotsyDatabase::class,
        )

    @Test
    fun migrate1To2_addsPinnedColumnAndKeepsFts5Tables() {
        val connection = helper.createDatabase(1)
        connection.execSql(
            "INSERT INTO recording_sessions(" +
                "id, title, source, route, startedAt, durationMs, summary, tagsJson, waveformJson, " +
                "speakersJson, vaultPath, stickerCount, createdAt) " +
                "VALUES('rec_1', 'Тест', 'PHONE', 'PHONE_MIC', 1, 1000, 'Саммари', '[]', '[]', '[]', NULL, 0, 1)"
        )
        PotsyMigrations.MIGRATION_1_2.migrate(connection)

        assertThat(connection.columnNames("recording_sessions")).contains("pinned")
        assertThat(connection.tableNames("transcript_fts", "vault_fts"))
            .containsExactly("transcript_fts", "vault_fts")

        // Данные пережили миграцию: у существующей строки pinned = 0
        connection.query("SELECT pinned FROM recording_sessions WHERE id = 'rec_1'") { stmt ->
            assertThat(stmt.step()).isTrue()
            assertThat(stmt.getInt(0)).isEqualTo(0)
        }
        connection.close()
    }

    private fun SQLiteConnection.execSql(sql: String) {
        query(sql) { stmt -> stmt.step() }
    }

    private fun SQLiteConnection.query(sql: String, block: (SQLiteStatement) -> Unit) {
        val stmt = prepare(sql)
        try {
            block(stmt)
        } finally {
            stmt.close()
        }
    }

    private fun SQLiteConnection.columnNames(table: String): List<String> {
        val result = mutableListOf<String>()
        query("PRAGMA table_info($table)") { stmt ->
            val nameIndex = stmt.columnIndexOrThrow("name")
            while (stmt.step()) result += stmt.getText(nameIndex)
        }
        return result
    }

    private fun SQLiteConnection.tableNames(vararg names: String): List<String> {
        val placeholders = names.joinToString(",") { "'$it'" }
        val result = mutableListOf<String>()
        query("SELECT name FROM sqlite_master WHERE type='table' AND name IN ($placeholders) ORDER BY name") { stmt ->
            while (stmt.step()) result += stmt.getText(0)
        }
        return result
    }

    private fun SQLiteStatement.columnIndexOrThrow(name: String): Int {
        for (index in 0 until getColumnCount()) {
            if (getColumnName(index).equals(name, ignoreCase = true)) return index
        }
        error("Колонка '$name' отсутствует: ${getColumnNames()}")
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
