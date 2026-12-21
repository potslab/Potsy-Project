package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class SearchMode(val label: String) {
    HYBRID("Гибридный"),
    FULL_TEXT("Полнотекстовый"),
    VECTOR("Векторный"),
    TITLE("По заголовку"),
}

@Serializable
data class VaultNode(
    val path: String,
    val name: String,
    val isFolder: Boolean,
    val title: String = name,
    val updatedAt: Long = 0,
    val wordCount: Int = 0,
    val tags: List<String> = emptyList(),
    val children: List<VaultNode> = emptyList(),
)

@Serializable
data class VaultFolder(
    val path: String,
    val name: String,
    val children: List<VaultFolder> = emptyList(),
)

@Serializable
data class VaultDocument(
    val path: String,
    val title: String,
    val content: String,
    val frontmatter: Map<String, String> = emptyMap(),
    val links: List<String> = emptyList(),
    val updatedAt: Long = 0,
    val tags: List<String> = emptyList(),
)

@Serializable
data class VaultEdge(
    val sourcePath: String,
    val targetPath: String,
    val weight: Float = 1f,
)

@Serializable
data class RagHit(
    val path: String,
    val title: String,
    val snippet: String,
    val score: Float,
    val source: String = "fts",
    val lineNumber: Int? = null,
    val timecodeMs: Long? = null,
)

@Serializable
data class IndexStatus(
    val indexing: Boolean = false,
    val indexedNotes: Int = 0,
    val totalNotes: Int = 0,
    val embeddings: Int = 0,
    val lastIndexedAt: Long = 0,
    val progress: Float = 0f,
    val message: String = "",
)
