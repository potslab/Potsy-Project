package com.potslab.potsy.core.database

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Шаблон миграции 1→2 (docs/01 §3.4): добавляет `pinned` в записи, индекс по нему
 * и гарантирует наличие FTS5-таблиц. Тест — `androidTest/.../Migration1To2Test.kt`.
 */
object PotsyMigrations {
    val MIGRATION_1_2: Migration =
        object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE recording_sessions ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_recording_sessions_pinned ON recording_sessions(pinned)"
                )
                Fts5Callback.createFtsTables(db)
            }
        }
}
