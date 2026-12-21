package com.potslab.potsy.core.database

import androidx.room.withTransaction
import com.potslab.potsy.core.database.entity.VaultNodeEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class FtsHit(
    val id: String,
    val parentId: String,
    val title: String,
    val snippet: String,
    val score: Float,
)

/**
 * Индексатор и поиск по FTS5-таблицам `transcript_fts` и `vault_fts` (BM25).
 * SQL выполняется напрямую через SupportSQLiteDatabase: виртуальные FTS5-таблицы
 * не описываются Room-сущностями (см. [Fts5Callback]).
 */
class FtsIndex(
    private val db: PotsyDatabase,
) {
    suspend fun indexTranscriptSegment(
        segmentId: String,
        recordingId: String,
        speaker: String,
        text: String,
    ) {
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL(
                INSERT_TRANSCRIPT_SQL,
                arrayOf(segmentId, recordingId, speaker, text),
            )
        }
    }

    suspend fun indexVaultNode(node: VaultNodeEntity) {
        withContext(Dispatchers.IO) {
            db.withTransaction {
                db.openHelper.writableDatabase.execSQL(DELETE_VAULT_SQL, arrayOf(node.path))
                db.openHelper.writableDatabase.execSQL(
                    INSERT_VAULT_SQL,
                    arrayOf(node.path, node.title, node.content),
                )
            }
        }
    }

    suspend fun deleteVaultNode(path: String) {
        withContext(Dispatchers.IO) {
            db.openHelper.writableDatabase.execSQL(DELETE_VAULT_SQL, arrayOf(path))
        }
    }

    /** Пересобирает FTS5-индексы из обычных таблиц. */
    suspend fun rebuild() {
        withContext(Dispatchers.IO) {
            db.withTransaction {
                val sql = db.openHelper.writableDatabase
                sql.execSQL("DELETE FROM ${Fts5Callback.TRANSCRIPT_FTS}")
                sql.execSQL(
                    """
                    INSERT INTO ${Fts5Callback.TRANSCRIPT_FTS}(segment_id, recording_id, speaker, text)
                    SELECT id, recordingId, speakerName, text FROM transcript_segments
                    """.trimIndent()
                )
                sql.execSQL("DELETE FROM ${Fts5Callback.VAULT_FTS}")
                sql.execSQL(
                    """
                    INSERT INTO ${Fts5Callback.VAULT_FTS}(path, title, content)
                    SELECT path, title, content FROM vault_nodes WHERE isFolder = 0
                    """.trimIndent()
                )
            }
        }
    }

    suspend fun searchTranscripts(query: String, limit: Int = 10): List<FtsHit> =
        withContext(Dispatchers.IO) {
            val match = toFtsMatchQuery(query) ?: return@withContext emptyList()
            val hits = mutableListOf<FtsHit>()
            db.openHelper.readableDatabase
                .query(TRANSCRIPT_SEARCH_SQL, arrayOf(match, limit))
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        hits +=
                            FtsHit(
                                id = cursor.getString(0),
                                parentId = cursor.getString(1),
                                title = cursor.getString(2),
                                snippet = cursor.getString(4),
                                score = cursor.getFloat(5),
                            )
                    }
                }
            hits
        }

    suspend fun searchVault(query: String, limit: Int = 10): List<FtsHit> =
        withContext(Dispatchers.IO) {
            val match = toFtsMatchQuery(query) ?: return@withContext emptyList()
            val hits = mutableListOf<FtsHit>()
            db.openHelper.readableDatabase
                .query(VAULT_SEARCH_SQL, arrayOf(match, limit))
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        hits +=
                            FtsHit(
                                id = cursor.getString(0),
                                parentId = cursor.getString(1),
                                title = cursor.getString(2),
                                snippet = cursor.getString(4),
                                score = cursor.getFloat(5),
                            )
                    }
                }
            hits
        }

    companion object {
        const val INSERT_TRANSCRIPT_SQL =
            "INSERT INTO transcript_fts(segment_id, recording_id, speaker, text) VALUES (?, ?, ?, ?)"
        const val INSERT_VAULT_SQL = "INSERT INTO vault_fts(path, title, content) VALUES (?, ?, ?)"
        const val DELETE_VAULT_SQL = "DELETE FROM vault_fts WHERE path = ?"

        const val TRANSCRIPT_SEARCH_SQL =
            "SELECT segment_id, recording_id, speaker, " +
                "snippet(transcript_fts, 3, '[', ']', '…', 12) AS snippet, " +
                "bm25(transcript_fts) AS rank " +
                "FROM transcript_fts WHERE transcript_fts MATCH ? ORDER BY rank LIMIT ?"

        const val VAULT_SEARCH_SQL =
            "SELECT path, path, title, " +
                "snippet(vault_fts, 2, '[', ']', '…', 16) AS snippet, " +
                "bm25(vault_fts) AS rank " +
                "FROM vault_fts WHERE vault_fts MATCH ? ORDER BY rank LIMIT ?"

        /** Безопасный FTS5 MATCH: токены в кавычках с префиксным поиском. */
        internal fun toFtsMatchQuery(query: String): String? {
            val tokens =
                Regex("[\\p{L}\\p{N}_-]+")
                    .findAll(query.lowercase())
                    .map { it.value }
                    .filter { it.isNotBlank() }
                    .take(8)
                    .toList()
            if (tokens.isEmpty()) return null
            return tokens.joinToString(" AND ") { "\"$it\"*" }
        }
    }
}
