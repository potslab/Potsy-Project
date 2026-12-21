package com.potslab.potsy.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.sqlite.db.SupportSQLiteDatabase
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
import com.potslab.potsy.core.database.entity.StickerEntity
import com.potslab.potsy.core.database.entity.ToolCallEntity
import com.potslab.potsy.core.database.entity.TranscriptSegmentEntity
import com.potslab.potsy.core.database.entity.VaultEdgeEntity
import com.potslab.potsy.core.database.entity.VaultNodeEntity

/**
 * Единственная Room-БД приложения. Версия 1, схема экспортируется в
 * `core/database/schemas/com.potslab.potsy.core.database.PotsyDatabase/1.json`.
 * FTS5-таблицы (`transcript_fts`, `vault_fts`) создаются в [Fts5Callback]:
 * в Room нет аннотации `@Fts5`, поэтому виртуальные таблицы заводятся SQL'ом.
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

    abstract fun vaultDao(): VaultDao

    abstract fun embeddingDao(): EmbeddingDao

    abstract fun companionDao(): CompanionDao

    abstract fun modelConfigDao(): ModelConfigDao

    abstract fun mcpServerDao(): McpServerDao

    abstract fun networkLogDao(): NetworkLogDao

    abstract fun dailyDigestDao(): DailyDigestDao

    companion object {
        const val VERSION = 1
        const val DB_NAME = "potsy.db"

        fun build(
            context: Context,
            name: String = DB_NAME,
        ): PotsyDatabase =
            Room.databaseBuilder(context, PotsyDatabase::class.java, name)
                .addCallback(Fts5Callback())
                .addMigrations(PotsyMigrations.MIGRATION_1_2)
                .build()

        fun inMemory(context: Context): PotsyDatabase =
            Room.inMemoryDatabaseBuilder(context, PotsyDatabase::class.java)
                .allowMainThreadQueries()
                .addCallback(Fts5Callback())
                .build()
    }
}

/** Создаёт FTS5-виртуальные таблицы при onCreate/onOpen (idempotent). */
open class Fts5Callback : RoomDatabase.Callback() {
    override fun onCreate(db: SupportSQLiteDatabase) {
        super.onCreate(db)
        createFtsTables(db)
    }

    override fun onOpen(db: SupportSQLiteDatabase) {
        super.onOpen(db)
        createFtsTables(db)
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

        fun createFtsTables(db: SupportSQLiteDatabase): Boolean =
            try {
                db.execSQL(CREATE_TRANSCRIPT_FTS)
                db.execSQL(CREATE_VAULT_FTS)
                true
            } catch (error: android.database.sqlite.SQLiteException) {
                // Сборка SQLite без модуля FTS5 (например, Robolectric/старые API):
                // не валим открытие БД, FTS-поиск в такой среде недоступен.
                if (error.message.orEmpty().contains("fts5", ignoreCase = true)) false else throw error
            }
    }
}
