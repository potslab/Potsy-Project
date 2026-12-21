package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AudioPipelineState
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.IndexStatus
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.SearchMode
import com.potslab.potsy.core.model.VaultDocument
import com.potslab.potsy.core.model.VaultEdge
import com.potslab.potsy.core.model.VaultFolder
import com.potslab.potsy.core.model.VaultNode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Obsidian-совместимое хранилище (Markdown + YAML frontmatter + [[wikilinks]]). */
interface VaultRepository {
    suspend fun connectTree(uri: String): AppResult<VaultFolder>

    fun tree(): Flow<List<VaultNode>>

    suspend fun read(path: String): AppResult<VaultDocument>

    suspend fun write(path: String, content: String): AppResult<VaultDocument>

    suspend fun create(path: String, content: String = ""): AppResult<VaultNode>

    suspend fun rename(path: String, newName: String): AppResult<VaultNode>

    suspend fun delete(path: String): AppResult<Unit>

    fun links(): Flow<List<VaultEdge>>

    suspend fun search(query: String, mode: SearchMode = SearchMode.HYBRID): List<RagHit>

    fun documents(): Flow<List<VaultDocument>> = kotlinx.coroutines.flow.flowOf(emptyList())
}

/** Гибридный RAG: FTS5 BM25 + локальные векторы + RRF. */
interface RagEngine {
    val indexStatus: StateFlow<IndexStatus>

    suspend fun indexVault(): Int

    suspend fun hybridSearch(query: String, k: Int = 5): List<RagHit>
}

/** Захват аудио (микрофон телефона / BT / ESP32) с VAD и транскрипцией. */
interface AudioPipelineService {
    val state: StateFlow<AudioPipelineState>

    val recentLevels: StateFlow<AudioLevel>

    val events: Flow<CaptureEvent>

    fun startCapture(source: RecordingSource)

    fun stopCapture()
}
