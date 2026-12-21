package com.potslab.potsy.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "vault_nodes",
    indices = [Index("folder"), Index("updatedAt"), Index("title")],
)
data class VaultNodeEntity(
    @PrimaryKey val path: String,
    val name: String,
    val folder: String,
    val title: String,
    val content: String,
    val frontmatterJson: String = "{}",
    val linksJson: String = "[]",
    val tagsJson: String = "[]",
    val updatedAt: Long = 0,
    val wordCount: Int = 0,
    val isFolder: Boolean = false,
)

@Entity(
    tableName = "vault_edges",
    primaryKeys = ["sourcePath", "targetPath"],
    indices = [Index("sourcePath"), Index("targetPath")],
)
data class VaultEdgeEntity(
    val sourcePath: String,
    val targetPath: String,
    val weight: Float = 1f,
)

@Entity(
    tableName = "embeddings",
    indices = [Index("ownerId"), Index("ownerType")],
)
data class EmbeddingEntity(
    @PrimaryKey val id: String,
    val ownerType: String,
    val ownerId: String,
    val model: String,
    val dim: Int,
    val vector: FloatArray,
    val updatedAt: Long = 0,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EmbeddingEntity) return false
        return id == other.id &&
            ownerType == other.ownerType &&
            ownerId == other.ownerId &&
            model == other.model &&
            dim == other.dim &&
            vector.contentEquals(other.vector) &&
            updatedAt == other.updatedAt
    }

    override fun hashCode(): Int {
        var result = id.hashCode()
        result = 31 * result + ownerType.hashCode()
        result = 31 * result + ownerId.hashCode()
        result = 31 * result + model.hashCode()
        result = 31 * result + dim
        result = 31 * result + vector.contentHashCode()
        result = 31 * result + updatedAt.hashCode()
        return result
    }
}
