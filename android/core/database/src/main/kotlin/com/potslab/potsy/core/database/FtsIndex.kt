package com.potslab.potsy.core.database

import androidx.room.PooledConnection
import androidx.room.execSQL
import androidx.room.immediateTransaction
import androidx.room.useReaderConnection
import androidx.room.useWriterConnection
import com.potslab.potsy.core.database.entity.VaultNodeEntity

data class FtsHit(
    val id: String,
    val parentId: String,
    val title: String,
    val snippet: String,
    val score: Float,
)

/**
 * Индексатор и поиск по FTS5-таблицам `transcript_fts` и `vault_fts` (BM25).
 * SQL выполняется напрямую через соединение Room (`useReaderConnection`/`useWriterConnection`):
 * виртуальные FTS5-таблицы не описываются Room-сущностями (см. [Fts5Callback]).
 * Колонки результата читаются по именам, а не по позициям.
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
        db.useWriterConnection { connection ->
            connection.usePrepared(INSERT_TRANSCRIPT_SQL) { stmt ->
                stmt.bindText(1, segmentId)
                stmt.bindText(2, recordingId)
                stmt.bindText(3, speaker)
                stmt.bindText(4, text)
                stmt.step()
            }
        }
    }

    suspend fun indexVaultNode(node: VaultNodeEntity) {
        db.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                usePrepared(DELETE_VAULT_SQL) { stmt ->
                    stmt.bindText(1, node.path)
                    stmt.step()
                }
                usePrepared(INSERT_VAULT_SQL) { stmt ->
                    stmt.bindText(1, node.path)
                    stmt.bindText(2, node.title)
                    stmt.bindText(3, node.content)
                    stmt.step()
                }
            }
        }
    }

    suspend fun deleteVaultNode(path: String) {
        db.useWriterConnection { connection ->
            connection.usePrepared(DELETE_VAULT_SQL) { stmt ->
                stmt.bindText(1, path)
                stmt.step()
            }
        }
    }

    /** Пересобирает FTS5-индексы из обычных таблиц. */
    suspend fun rebuild() {
        db.useWriterConnection { transactor ->
            transactor.immediateTransaction {
                execSQL("DELETE FROM ${Fts5Callback.TRANSCRIPT_FTS}")
                execSQL(
                    """
                    INSERT INTO ${Fts5Callback.TRANSCRIPT_FTS}(segment_id, recording_id, speaker, text)
                    SELECT id, recordingId, speakerName, text FROM transcript_segments
                    """.trimIndent()
                )
                execSQL("DELETE FROM ${Fts5Callback.VAULT_FTS}")
                execSQL(
                    """
                    INSERT INTO ${Fts5Callback.VAULT_FTS}(path, title, content)
                    SELECT path, title, content FROM vault_nodes WHERE isFolder = 0
                    """.trimIndent()
                )
            }
        }
    }

    suspend fun searchTranscripts(query: String, limit: Int = 10): List<FtsHit> {
        val match = toFtsMatchQuery(query) ?: return emptyList()
        return db.useReaderConnection { connection ->
            connection.queryHits(TRANSCRIPT_SEARCH_SQL, match, limit)
        }
    }

    suspend fun searchVault(query: String, limit: Int = 10): List<FtsHit> {
        val match = toFtsMatchQuery(query) ?: return emptyList()
        return db.useReaderConnection { connection ->
            connection.queryHits(VAULT_SEARCH_SQL, match, limit)
        }
    }

    private suspend fun PooledConnection.queryHits(
        sql: String,
        match: String,
        limit: Int,
    ): List<FtsHit> =
        usePrepared(sql) { stmt ->
            stmt.bindText(1, match)
            stmt.bindLong(2, limit.toLong())
            val idIndex = stmt.columnIndexOrThrow("id")
            val parentIndex = stmt.columnIndexOrThrow("parent_id")
            val titleIndex = stmt.columnIndexOrThrow("title")
            val snippetIndex = stmt.columnIndexOrThrow("snippet")
            val rankIndex = stmt.columnIndexOrThrow("rank")
            val hits = mutableListOf<FtsHit>()
            while (stmt.step()) {
                hits +=
                    FtsHit(
                        id = stmt.getText(idIndex),
                        parentId = stmt.getText(parentIndex),
                        title = stmt.getText(titleIndex),
                        snippet = stmt.getText(snippetIndex),
                        score = stmt.getFloat(rankIndex),
                    )
            }
            hits
        }

    companion object {
        const val INSERT_TRANSCRIPT_SQL =
            "INSERT INTO transcript_fts(segment_id, recording_id, speaker, text) VALUES (?, ?, ?, ?)"
        const val INSERT_VAULT_SQL = "INSERT INTO vault_fts(path, title, content) VALUES (?, ?, ?)"
        const val DELETE_VAULT_SQL = "DELETE FROM vault_fts WHERE path = ?"

        const val TRANSCRIPT_SEARCH_SQL =
            "SELECT segment_id AS id, recording_id AS parent_id, speaker AS title, " +
                "snippet(transcript_fts, 3, '[', ']', '…', 12) AS snippet, " +
                "bm25(transcript_fts) AS rank " +
                "FROM transcript_fts WHERE transcript_fts MATCH ? ORDER BY rank LIMIT ?"

        const val VAULT_SEARCH_SQL =
            "SELECT path AS id, path AS parent_id, title, " +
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
