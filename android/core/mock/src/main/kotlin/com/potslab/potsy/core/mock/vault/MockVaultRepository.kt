package com.potslab.potsy.core.mock.vault

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.VaultRepository
import com.potslab.potsy.core.mock.fixtures.VaultFixtures
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.SearchMode
import com.potslab.potsy.core.model.VaultDocument
import com.potslab.potsy.core.model.VaultEdge
import com.potslab.potsy.core.model.VaultFolder
import com.potslab.potsy.core.model.VaultNode
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map

/** Демо-Vault: 20 заметок в памяти, запись/переименование/удаление, поиск и граф. */
class MockVaultRepository @Inject constructor(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider,
) : VaultRepository {

    private val _documents = MutableStateFlow(VaultFixtures.documents)
    private val _edges = MutableStateFlow(VaultFixtures.explicitEdges)
    private var connectedTreeUri: String? = null

    val connectedUri: String?
        get() = connectedTreeUri

    override suspend fun connectTree(uri: String): AppResult<VaultFolder> {
        connectedTreeUri = uri
        return AppResult.Success(
            VaultFolder(path = uri, name = "Vault", children = buildFolders(_documents.value).map { it.toFolder() })
        )
    }

    override fun tree(): Flow<List<VaultNode>> = _documents.map { buildFolders(it) }

    override suspend fun read(path: String): AppResult<VaultDocument> {
        val doc = findDoc(path)
        return if (doc != null) AppResult.Success(doc) else AppResult.Error("Заметка не найдена: $path")
    }

    override suspend fun write(path: String, content: String): AppResult<VaultDocument> {
        val normalized = normalizePath(path)
        val doc = parseDocument(normalized, content, clock.nowMillis())
        _documents.value = _documents.value.filterNot { it.path == normalized } + doc
        recomputeEdges()
        return AppResult.Success(doc)
    }

    override suspend fun create(path: String, content: String): AppResult<VaultNode> {
        val normalized = normalizePath(path)
        if (_documents.value.any { it.path == normalized }) {
            return AppResult.Error("Заметка уже существует: $normalized")
        }
        val doc = parseDocument(normalized, content, clock.nowMillis())
        _documents.value = _documents.value + doc
        recomputeEdges()
        return AppResult.Success(doc.toNode())
    }

    override suspend fun rename(path: String, newName: String): AppResult<VaultNode> {
        val doc = findDoc(path) ?: return AppResult.Error("Заметка не найдена: $path")
        val clean = newName.trim().let { if (it.endsWith(".md")) it else "$it.md" }
        require(clean.isNotEmpty()) { "Пустое имя" }
        val folder = doc.path.substringBeforeLast('/', missingDelimiterValue = "")
        val newPath = if (folder.isEmpty()) clean else "$folder/$clean"
        if (_documents.value.any { it.path == newPath && it.path != doc.path }) {
            return AppResult.Error("Заметка уже существует: $newPath")
        }
        val updated = doc.copy(path = newPath, title = clean.removeSuffix(".md"))
        _documents.value = _documents.value.map { if (it.path == doc.path) updated else it }
        recomputeEdges()
        return AppResult.Success(updated.toNode())
    }

    override suspend fun delete(path: String): AppResult<Unit> {
        val doc = findDoc(path) ?: return AppResult.Error("Заметка не найдена: $path")
        _documents.value = _documents.value.filterNot { it.path == doc.path }
        recomputeEdges()
        return AppResult.Success(Unit)
    }

    override fun links(): Flow<List<VaultEdge>> = _edges.asStateFlow()

    override suspend fun search(query: String, mode: SearchMode): List<RagHit> {
        val tokens = tokenize(query)
        if (tokens.isEmpty()) return emptyList()
        val docs = _documents.value
        return docs
            .mapNotNull { doc ->
                val haystackTitle = doc.title.lowercase()
                val haystackContent = doc.content.lowercase()
                val haystackPath = doc.path.lowercase()
                if (mode == SearchMode.TITLE) {
                    if (tokens.all { haystackTitle.contains(it) || haystackPath.contains(it) }) {
                        RagHit(doc.path, doc.title, doc.title, 1f, source = "title")
                    } else {
                        null
                    }
                } else {
                    if (mode == SearchMode.VECTOR && tokens.none { haystackContent.contains(it) }) return@mapNotNull null
                    if (!tokens.all { haystackContent.contains(it) || haystackTitle.contains(it) || haystackPath.contains(it) }) {
                        return@mapNotNull null
                    }
                    var score = 0.4f
                    if (tokens.all { haystackTitle.contains(it) }) score += 0.4f
                    if (tokens.all { haystackPath.contains(it) }) score += 0.2f
                    score += 0.1f * tokens.count { haystackContent.contains(it) }
                    val first = tokens.first { haystackContent.contains(it) || haystackTitle.contains(it) }
                    val snippet = buildSnippet(doc.content, first)
                    RagHit(
                        path = doc.path,
                        title = doc.title,
                        snippet = snippet,
                        score = score.coerceAtMost(1f),
                        source = if (mode == SearchMode.HYBRID) "hybrid:fts+vector" else mode.name.lowercase(),
                    )
                }
            }
            .sortedByDescending { it.score }
            .take(20)
    }

    override fun documents(): Flow<List<VaultDocument>> = _documents.asStateFlow()

    val documentsState: StateFlow<List<VaultDocument>> = _documents.asStateFlow()

    private fun recomputeEdges() {
        val docs = _documents.value
        _edges.value =
            docs
                .flatMap { doc ->
                    doc.links.mapNotNull { link ->
                        VaultFixtures.resolveLink(link, docs, doc.path)
                            ?.takeIf { it != doc.path }
                            ?.let { target -> VaultEdge(doc.path, target) }
                    }
                }
                .distinctBy { it.sourcePath to it.targetPath }
    }

    private fun findDoc(path: String): VaultDocument? {
        val normalized = normalizePath(path)
        return _documents.value.firstOrNull { it.path == normalized || it.path == path }
    }

    private fun buildFolders(docs: List<VaultDocument>): List<VaultNode> {
        val order = listOf("Daily", "Transcripts", "Meetings", "Ideas", "Promises", "Tasks", "Audio")
        return docs
            .groupBy { it.path.substringBeforeLast('/', missingDelimiterValue = "") }
            .entries
            .sortedBy { entry -> order.indexOf(entry.key).let { if (it == -1) Int.MAX_VALUE else it } }
            .map { (folder, notes) ->
                VaultNode(
                    path = folder,
                    name = folder.ifBlank { "Vault" },
                    isFolder = true,
                    title = folder.ifBlank { "Vault" },
                    updatedAt = notes.maxOf { it.updatedAt },
                    children = notes.sortedBy { it.path }.map { it.toNode() },
                )
            }
    }

    private fun VaultNode.toFolder(): VaultFolder =
        VaultFolder(path = path, name = name, children = children.filter { it.isFolder }.map { it.toFolder() })

    private fun VaultDocument.toNode(): VaultNode =
        VaultNode(
            path = path,
            name = path.substringAfterLast('/').removeSuffix(".md"),
            isFolder = false,
            title = title,
            updatedAt = updatedAt,
            wordCount = content.split(Regex("\\s+")).count { it.isNotBlank() },
            tags = tags,
        )

    companion object {
        private val LINK_REGEX = Regex("""\[\[([^\]|#]+)(?:[#|][^\]]*)?]]""")
        private val TOKEN_REGEX = Regex("[\\p{L}\\p{N}_-]+")

        fun normalizePath(path: String): String {
            val trimmed = path.trim().trimStart('/')
            return if (trimmed.endsWith(".md")) trimmed else "$trimmed.md"
        }

        fun parseDocument(path: String, content: String, updatedAt: Long): VaultDocument {
            val frontmatter = linkedMapOf<String, String>()
            val lines = content.lines()
            var bodyStart = 0
            if (lines.firstOrNull()?.trim() == "---") {
                var end = -1
                for (i in 1 until lines.size) {
                    if (lines[i].trim() == "---") {
                        end = i
                        break
                    }
                }
                if (end > 0) {
                    for (i in 1 until end) {
                        val line = lines[i]
                        val idx = line.indexOf(':')
                        if (idx > 0) {
                            frontmatter[line.substring(0, idx).trim()] = line.substring(idx + 1).trim()
                        }
                    }
                    bodyStart = end + 1
                }
            }
            val body = lines.drop(bodyStart).joinToString("\n")
            val title =
                frontmatter["title"]
                    ?: body.lineSequence().firstOrNull { it.trimStart().startsWith("# ") }?.trimStart()?.removePrefix("# ")?.trim()
                    ?: path.substringAfterLast('/').removeSuffix(".md")
            val tags =
                frontmatter["tags"]
                    ?.split(",")
                    ?.map { it.trim() }
                    ?.filter { it.isNotEmpty() }
                    ?: emptyList()
            val links = LINK_REGEX.findAll(body).map { it.groupValues[1].trim() }.distinct().toList()
            return VaultDocument(
                path = normalizePath(path),
                title = title,
                content = content,
                frontmatter = frontmatter,
                links = links,
                updatedAt = updatedAt,
                tags = tags,
            )
        }

        fun tokenize(query: String): List<String> =
            TOKEN_REGEX.findAll(query.lowercase()).map { it.value }.filter { it.isNotBlank() }.distinct().take(8).toList()

        fun buildSnippet(content: String, token: String, radius: Int = 48): String {
            val plain = content.replace(Regex("^---[\\s\\S]*?---"), "").replace(Regex("[#*`\\[\\]]"), "").trim()
            val idx = plain.lowercase().indexOf(token.lowercase())
            if (idx < 0) return plain.take(radius * 2).trim()
            val start = (idx - radius).coerceAtLeast(0)
            val end = (idx + token.length + radius).coerceAtMost(plain.length)
            val prefix = if (start > 0) "…" else ""
            val suffix = if (end < plain.length) "…" else ""
            val slice = plain.substring(start, end)
            val localIdx = idx - start
            val highlighted = slice.substring(0, localIdx) + "[" + slice.substring(localIdx, localIdx + token.length) + "]" + slice.substring(localIdx + token.length)
            return (prefix + highlighted.replace(Regex("\\s+"), " ") + suffix).trim()
        }
    }
}
