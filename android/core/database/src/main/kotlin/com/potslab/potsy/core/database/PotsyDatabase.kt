package com.potslab.potsy.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.potslab.potsy.core.database.dao.CallDao
import com.potslab.potsy.core.database.dao.ChatMessageDao
import com.potslab.potsy.core.database.dao.CompanionDao
import com.potslab.potsy.core.database.dao.DailyDigestDao
import com.potslab.potsy.core.database.dao.EmbeddingDao
import com.potslab.potsy.core.database.dao.McpServerDao
import com.potslab.potsy.core.database.dao.ModelConfigDao
import com.potslab.potsy.core.database.dao.NetworkLogDao
import com.potslab.potsy.core.database.dao.PromiseDao
import com.potslab.potsy.core.database.dao.RecordingDao
import com.potslab.potsy.core.database.dao.ScheduledCallDao
import com.potslab.potsy.core.database.dao.StickerDao
import com.potslab.potsy.core.database.dao.ToolCallDao
import com.potslab.potsy.core.database.dao.TranscriptDao
import com.potslab.potsy.core.database.dao.VaultDao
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
import com.potslab.potsy.core.database.entity.ScheduledCallEntity
import com.potslab.potsy.core.database.entity.StickerEntity
import com.potslab.potsy.core.database.entity.ToolCallEntity
import com.potslab.potsy.core.database.entity.TranscriptSegmentEntity
import com.potslab.potsy.core.database.entity.VaultEdgeEntity
import com.potslab.potsy.core.database.entity.VaultNodeEntity

/**
 * Единственная Room-БД приложения. Версия 2, схемы экспортируются в
 * `core/database/schemas/com.potslab.potsy.core.database.PotsyDatabase/` (1.json, 2.json).
 * Миграция 1→2: таблица `scheduled_calls`; `recording_sessions` не меняется
 * (D-1: `pinned` удалён из DDL, схема 2.json совпадает с сущностью).
 *
 * Открывается на bundled SQLite ([BundledSQLiteDriver]): системный SQLite Android
 * (3.39 на API 34) собран без модуля fts5, поэтому FTS5-таблицы `transcript_fts`
 * и `vault_fts` создаются в [Fts5Callback] только на драйвере с FTS5.
 */
@Database(
    entities = [
        RecordingSessionEntity::class,
        TranscriptSegmentEntity::class,
        StickerEntity::class,
        PromiseEntity::class,
        ChatMessageEntity::class,
        ToolCallEntity::class,
        CallSessionEntity::class,
        CallTranscriptSegmentEntity::class,
        VaultNodeEntity::class,
        VaultEdgeEntity::class,
        EmbeddingEntity::class,
        CompanionEntity::class,
        ModelConfigEntity::class,
        McpServerEntity::class,
        NetworkLogEntity::class,
        DailyDigestEntity::class,
        ScheduledCallEntity::class,
    ],
    version = PotsyDatabase.VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class PotsyDatabase : RoomDatabase() {
    abstract fun recordingDao(): RecordingDao

    abstract fun transcriptDao(): TranscriptDao

    abstract fun stickerDao(): StickerDao

    abstract fun promiseDao(): PromiseDao

    abstract fun chatMessageDao(): ChatMessageDao

    abstract fun toolCallDao(): ToolCallDao

    abstract fun callDao(): CallDao

    abstract fun scheduledCallDao(): ScheduledCallDao

    abstract fun vaultDao(): VaultDao

    abstract fun embeddingDao(): EmbeddingDao

    abstract fun companionDao(): CompanionDao

    abstract fun modelConfigDao(): ModelConfigDao

    abstract fun mcpServerDao(): McpServerDao

    abstract fun networkLogDao(): NetworkLogDao

    abstract fun dailyDigestDao(): DailyDigestDao

    companion object {
        const val VERSION = 2
        const val DB_NAME = "potsy.db"

        fun build(
            context: Context,
            name: String = DB_NAME,
        ): PotsyDatabase =
            Room.databaseBuilder(context, PotsyDatabase::class.java, name)
                .setDriver(BundledSQLiteDriver())
                .addCallback(Fts5Callback())
                .addMigrations(PotsyMigrations.MIGRATION_1_2)
                .build()

        /**
         * In-memory БД для JVM-тестов (Robolectric, системный SQLite без fts5):
         * [Fts5Callback] не подключается; FTS-путь проверяется instrumented-тестами
         * на устройстве (`FtsIndexInstrumentedTest`, `Migration1To2Test`).
         */
        fun inMemory(context: Context): PotsyDatabase =
            Room.inMemoryDatabaseBuilder(context, PotsyDatabase::class.java)
                .allowMainThreadQueries()
                .build()
    }
}

/**
 * Создаёт FTS5-таблицы при onCreate/onOpen (idempotent).
 * Ошибки не глушит: без FTS5 поиск по транскриптам и Vault недоступен.
 */
open class Fts5Callback : RoomDatabase.Callback() {
    override fun onCreate(connection: SQLiteConnection) {
        super.onCreate(connection)
        createFtsTables(connection)
    }

    override fun onOpen(connection: SQLiteConnection) {
        super.onOpen(connection)
        createFtsTables(connection)
    }

    companion object {
        const val TRANSCRIPT_FTS = "transcript_fts"
        const val VAULT_FTS = "vault_fts"

        const val CREATE_TRANSCRIPT_FTS =
            "CREATE VIRTUAL TABLE IF NOT EXISTS transcript_fts USING fts5(" +
                "segment_id UNINDEXED, recording_id UNINDEXED, speaker UNINDEXED, text, " +
                "tokenize='unicode61 remove_diacritics 2')"

        const val CREATE_VAULT_FTS =
            "CREATE VIRTUAL TABLE IF NOT EXISTS vault_fts USING fts5(" +
                "path UNINDEXED, title, content, " +
                "tokenize='unicode61 remove_diacritics 2')"

        fun createFtsTables(db: SQLiteConnection) {
            db.execSql(CREATE_TRANSCRIPT_FTS)
            db.execSql(CREATE_VAULT_FTS)
        }
    }
}

/** Выполняет SQL-оператор без результата (DDL, переиндексация). */
internal fun SQLiteConnection.execSql(sql: String) {
    val statement = prepare(sql)
    try {
        statement.step()
    } finally {
        statement.close()
    }
}

/** Индекс колонки результата по имени; ошибка, если колонки нет. */
internal fun SQLiteStatement.columnIndexOrThrow(name: String): Int {
    for (index in 0 until getColumnCount()) {
        if (getColumnName(index).equals(name, ignoreCase = true)) return index
    }
    error("Колонка '$name' отсутствует в результате запроса: ${getColumnNames()}")
}
