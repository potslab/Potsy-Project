package com.potslab.potsy.feature.vault

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.contracts.VaultRepository
import com.potslab.potsy.core.model.IndexStatus
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.SearchMode
import com.potslab.potsy.core.model.VaultDocument
import com.potslab.potsy.core.model.VaultEdge
import com.potslab.potsy.core.model.VaultNode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние пространства Vault: SAF-подключение, дерево, заметка/редактор, поиск, граф. */
data class VaultUiState(
    val folderUri: String = DEFAULT_SAF_URI,
    val connected: Boolean = false,
    val tree: List<VaultNode> = emptyList(),
    val expanded: Set<String> = emptySet(),
    val openDoc: VaultDocument? = null,
    val editorContent: String = "",
    val editing: Boolean = false,
    val searchQuery: String = "",
    val searchMode: SearchMode = SearchMode.HYBRID,
    val hits: List<RagHit> = emptyList(),
    val searchPerformed: Boolean = false,
    val indexing: Boolean = false,
    val indexStatus: IndexStatus = IndexStatus(),
    val edges: List<VaultEdge> = emptyList(),
    val documents: List<VaultDocument> = emptyList(),
    val newNotePath: String = "",
    val renaming: Boolean = false,
    val renameDraft: String = "",
    val graphScale: Float = 1f,
    val graphPanX: Float = 0f,
    val graphPanY: Float = 0f,
    val message: String? = null,
) {
    companion object {
        const val DEFAULT_SAF_URI = "content://com.android.externalstorage.documents/tree/primary%3APotsyVault"
        const val FOLDER_ORDER = "Daily,Transcripts,Meetings,Ideas,Promises,Tasks,Audio"
    }
}

/**
 * ViewModel Vault: SAF-подключение папки, дерево Obsidian-совместимого хранилища,
 * чтение/редактирование Markdown с frontmatter и [[wikilinks]], гибридный поиск,
 * переиндексация (FTS5 + векторы), состояние графа связей.
 */
class VaultViewModel(
    private val vaultRepository: VaultRepository,
    private val ragEngine: RagEngine,
) : ViewModel() {

    private val _ui = MutableStateFlow(VaultUiState())
    val uiState: StateFlow<VaultUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            ragEngine.indexStatus.collect { status ->
                _ui.update { it.copy(indexStatus = status, indexing = status.indexing) }
            }
        }
        viewModelScope.launch {
            vaultRepository.tree().collect { nodes ->
                if (_ui.value.connected) _ui.update { it.copy(tree = nodes) }
            }
        }
        viewModelScope.launch {
            vaultRepository.links().collect { edges -> _ui.update { it.copy(edges = edges) } }
        }
        viewModelScope.launch {
            vaultRepository.documents().collect { docs ->
                _ui.update { state ->
                    // Связи нужны графу до подключения SAF — держим документы, если они есть.
                    if (docs.isNotEmpty()) state.copy(documents = docs) else state
                }
            }
        }
    }

    fun updateFolderUri(value: String) {
        _ui.update { it.copy(folderUri = value) }
    }

    fun connect() {
        val uri = _ui.value.folderUri.trim()
        if (uri.isEmpty()) {
            _ui.update { it.copy(message = "Укажите URI папки SAF") }
            return
        }
        viewModelScope.launch {
            when (val result = vaultRepository.connectTree(uri)) {
                is AppResult.Success -> {
                    val docs = vaultRepository.documents().first()
                    val folders = vaultRepository.tree().first()
                    _ui.update {
                        it.copy(
                            connected = true,
                            tree = folders,
                            documents = docs.ifEmpty { it.documents },
                            expanded = setOf(result.value.path),
                            message = "Папка подключена: ${result.value.name}",
                        )
                    }
                }
                is AppResult.Error -> _ui.update { it.copy(connected = false, message = result.message) }
            }
        }
    }

    fun toggleFolder(path: String) {
        _ui.update { state ->
            val expanded = if (path in state.expanded) state.expanded - path else state.expanded + path
            state.copy(expanded = expanded)
        }
    }

    fun open(path: String) {
        viewModelScope.launch {
            when (val result = vaultRepository.read(path)) {
                is AppResult.Success -> {
                    _ui.update {
                        it.copy(
                            openDoc = result.value,
                            editorContent = result.value.content,
                            editing = false,
                            renaming = false,
                            message = null,
                        )
                    }
                }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun openWikiLink(target: String) {
        val docs = _ui.value.documents
        val match =
            docs.firstOrNull { it.title.equals(target, ignoreCase = true) }
                ?: docs.firstOrNull { it.path.endsWith("/$target.md", ignoreCase = true) || it.path.equals("$target.md", ignoreCase = true) }
        if (match != null) {
            open(match.path)
        } else {
            _ui.update { it.copy(message = "Заметка «$target» не найдена в Vault") }
        }
    }

    fun startEdit() {
        val doc = _ui.value.openDoc ?: return
        _ui.update { it.copy(editing = true, editorContent = doc.content) }
    }

    fun updateEditor(value: String) {
        _ui.update { it.copy(editorContent = value) }
    }

    fun cancelEdit() {
        _ui.update { it.copy(editing = false, editorContent = it.openDoc?.content.orEmpty()) }
    }

    fun save() {
        val doc = _ui.value.openDoc ?: return
        viewModelScope.launch {
            when (val result = vaultRepository.write(doc.path, _ui.value.editorContent)) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            openDoc = result.value,
                            editing = false,
                            editorContent = result.value.content,
                            message = "Сохранено: ${result.value.path}",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun updateNewNotePath(value: String) {
        _ui.update { it.copy(newNotePath = value) }
    }

    fun createNote() {
        val raw = _ui.value.newNotePath.trim()
        if (raw.isEmpty()) {
            _ui.update { it.copy(message = "Укажите имя заметки, например Ideas/Новая идея") }
            return
        }
        val path = if (raw.endsWith(".md")) raw else "$raw.md"
        val title = path.substringAfterLast('/').removeSuffix(".md")
        val content = "---\ntitle: $title\ntags: [inbox]\n---\n\n# $title\n\n"
        viewModelScope.launch {
            when (val result = vaultRepository.create(path, content)) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(newNotePath = "", message = "Создано: ${result.value.path}")
                    }.also { open(result.value.path) }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun startRename() {
        val doc = _ui.value.openDoc ?: return
        _ui.update { it.copy(renaming = true, renameDraft = doc.title) }
    }

    fun updateRenameDraft(value: String) {
        _ui.update { it.copy(renameDraft = value) }
    }

    fun cancelRename() {
        _ui.update { it.copy(renaming = false, renameDraft = "") }
    }

    fun confirmRename() {
        val doc = _ui.value.openDoc ?: return
        val name = _ui.value.renameDraft.trim()
        if (name.isEmpty()) {
            _ui.update { it.copy(message = "Имя заметки не может быть пустым") }
            return
        }
        viewModelScope.launch {
            when (val result = vaultRepository.rename(doc.path, name)) {
                is AppResult.Success -> {
                    _ui.update { it.copy(renaming = false, renameDraft = "", message = "Переименовано: ${result.value.path}") }
                    open(result.value.path)
                }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun deleteOpen() {
        val doc = _ui.value.openDoc ?: return
        viewModelScope.launch {
            when (val result = vaultRepository.delete(doc.path)) {
                is AppResult.Success -> _ui.update { it.copy(openDoc = null, editing = false, message = "Удалено: ${doc.path}") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun updateSearchQuery(value: String) {
        _ui.update { it.copy(searchQuery = value) }
    }

    fun setSearchMode(mode: SearchMode) {
        _ui.update { it.copy(searchMode = mode) }
        if (_ui.value.searchPerformed) runSearch()
    }

    fun setSearchModeByIndex(index: Int) {
        SearchMode.entries.getOrNull(index)?.let(::setSearchMode)
    }

    fun runSearch() {
        val query = _ui.value.searchQuery.trim()
        if (query.isEmpty()) {
            _ui.update { it.copy(hits = emptyList(), searchPerformed = false) }
            return
        }
        val mode = _ui.value.searchMode
        viewModelScope.launch {
            val hits = vaultRepository.search(query, mode)
            _ui.update { it.copy(hits = hits, searchPerformed = true) }
        }
    }

    fun reindex() {
        if (_ui.value.indexing) return
        viewModelScope.launch {
            val count = ragEngine.indexVault()
            _ui.update { it.copy(message = "Переиндексация завершена: заметок $count") }
        }
    }

    fun panGraph(dx: Float, dy: Float) {
        _ui.update { it.copy(graphPanX = (it.graphPanX + dx).coerceIn(-600f, 600f), graphPanY = (it.graphPanY + dy).coerceIn(-600f, 600f)) }
    }

    fun zoomGraph(factor: Float) {
        _ui.update { it.copy(graphScale = (it.graphScale * factor).coerceIn(0.5f, 2.5f)) }
    }

    fun resetGraph() {
        _ui.update { it.copy(graphScale = 1f, graphPanX = 0f, graphPanY = 0f) }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }
}
