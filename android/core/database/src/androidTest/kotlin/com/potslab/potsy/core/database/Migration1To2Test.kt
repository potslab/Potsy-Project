package com.potslab.potsy.core.database

import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Before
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

    @Before
    fun cleanDatabaseFile() {
        val dir = instrumentation.targetContext.cacheDir
        File(dir, TEST_DB).delete()
        File(dir, "$TEST_DB-wal").delete()
        File(dir, "$TEST_DB-shm").delete()
    }

    @Test
    fun migrate1To2_validatesAgainstRoomSchemaAndKeepsData() {
        val v1 = helper.createDatabase(1)
        v1.execSql(
            "INSERT INTO recording_sessions(" +
                "id, title, source, route, startedAt, durationMs, summary, tagsJson, waveformJson, " +
                "speakersJson, vaultPath, stickerCount, createdAt) " +
                "VALUES('rec_1', 'Тест', 'PHONE', 'PHONE_MIC', 1, 1000, 'Саммари', '[]', '[]', '[]', NULL, 0, 1)"
        )
        v1.close()

        // runMigrationsAndValidate открывает БД через Room и сверяет фактическую схему с 2.json:
        // любая фантомная колонка (как прежний `pinned`) роняла бы тест IllegalStateException.
        val migrated = helper.runMigrationsAndValidate(2, listOf(PotsyMigrations.MIGRATION_1_2))

        assertThat(migrated.columnNames("recording_sessions")).doesNotContain("pinned")
        assertThat(migrated.tableNames("transcript_fts", "vault_fts"))
            .containsExactly("transcript_fts", "vault_fts")

        // Данные пережили миграцию без искажений.
        migrated.query("SELECT title, summary FROM recording_sessions WHERE id = 'rec_1'") { stmt ->
            assertThat(stmt.step()).isTrue()
            assertThat(stmt.getText(0)).isEqualTo("Тест")
            assertThat(stmt.getText(1)).isEqualTo("Саммари")
        }
        migrated.close()
    }

    @Test
    fun migrate1To2_createsScheduledCallsTable() {
        val connection = helper.createDatabase(1)
        PotsyMigrations.MIGRATION_1_2.migrate(connection)

        val columns = connection.columnNames("scheduled_calls")
        assertThat(columns)
            .containsAtLeast(
                "id",
                "contactName",
                "phoneNumber",
                "goal",
                "scheduledAt",
                "repeatRule",
                "enabled",
                "mode",
                "status",
                "maxDurationSec",
                "createdAt",
                "updatedAt",
            )
        connection.execSql(
            "INSERT INTO scheduled_calls(" +
                "id, contactName, phoneNumber, goal, scheduledAt, repeatRule, enabled, mode, status, " +
                "maxDurationSec, createdAt, updatedAt) " +
                "VALUES('sch_1', 'Мария', '+74951202020', 'Столик', 1797847200000, NULL, 1, 'SIP_VOIP', " +
                "'scheduled', 120, 1, 1)"
        )
        connection.query("SELECT contactName, goal FROM scheduled_calls WHERE id = 'sch_1'") { stmt ->
            assertThat(stmt.step()).isTrue()
            assertThat(stmt.getText(0)).isEqualTo("Мария")
            assertThat(stmt.getText(1)).isEqualTo("Столик")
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
