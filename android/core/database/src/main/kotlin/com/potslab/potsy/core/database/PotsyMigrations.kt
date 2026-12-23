package com.potslab.potsy.core.database

import androidx.room.migration.Migration
import androidx.sqlite.SQLiteConnection

/**
 * Шаблон миграции 1→2 (docs/01 §3.4): добавляет таблицу `scheduled_calls`
 * с индексами и гарантирует наличие FTS5-таблиц. Схема `recording_sessions`
 * не меняется (колонки `pinned` в сущности/2.json нет — D-1 закрыт удалением DDL).
 * Тест — `androidTest/.../Migration1To2Test.kt`
 * (`./gradlew :core:database:connectedDebugAndroidTest`).
 */
object PotsyMigrations {
    val MIGRATION_1_2: Migration =
        object : Migration(1, 2) {
            override fun migrate(connection: SQLiteConnection) {
                connection.execSql(
                    "CREATE TABLE IF NOT EXISTS `scheduled_calls` (" +
                        "`id` TEXT NOT NULL, `contactName` TEXT NOT NULL, `phoneNumber` TEXT, " +
                        "`goal` TEXT NOT NULL, `scheduledAt` INTEGER NOT NULL, `repeatRule` TEXT, " +
                        "`enabled` INTEGER NOT NULL, `mode` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                        "`maxDurationSec` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
                )
                connection.execSql(
                    "CREATE INDEX IF NOT EXISTS `index_scheduled_calls_scheduledAt` ON `scheduled_calls` (`scheduledAt`)"
                )
                connection.execSql(
                    "CREATE INDEX IF NOT EXISTS `index_scheduled_calls_status` ON `scheduled_calls` (`status`)"
                )
                Fts5Callback.createFtsTables(connection)
            }
        }
}
