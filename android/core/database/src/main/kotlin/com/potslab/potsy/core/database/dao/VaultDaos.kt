package com.potslab.potsy.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.potslab.potsy.core.database.entity.EmbeddingEntity
import com.potslab.potsy.core.database.entity.VaultEdgeEntity
import com.potslab.potsy.core.database.entity.VaultNodeEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface VaultDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNode(node: VaultNodeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertNodes(nodes: List<VaultNodeEntity>)

    @Query("SELECT * FROM vault_nodes ORDER BY folder ASC, name ASC")
    fun observeNodes(): Flow<List<VaultNodeEntity>>

    @Query("SELECT * FROM vault_nodes WHERE path = :path")
    suspend fun getNode(path: String): VaultNodeEntity?

    @Query("DELETE FROM vault_nodes WHERE path = :path")
    suspend fun deleteNode(path: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEdge(edge: VaultEdgeEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertEdges(edges: List<VaultEdgeEntity>)

    @Query("SELECT * FROM vault_edges")
    fun observeEdges(): Flow<List<VaultEdgeEntity>>

    @Query("SELECT COUNT(*) FROM vault_nodes")
    suspend fun countNodes(): Int

    @Query("SELECT COUNT(*) FROM vault_edges")
    suspend fun countEdges(): Int
}

@Dao
interface EmbeddingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(embedding: EmbeddingEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(embeddings: List<EmbeddingEntity>)

    @Query("SELECT * FROM embeddings WHERE ownerId = :ownerId")
    suspend fun getByOwner(ownerId: String): EmbeddingEntity?

    @Query("SELECT * FROM embeddings WHERE ownerType = :ownerType")
    suspend fun getByType(ownerType: String): List<EmbeddingEntity>

    @Query("SELECT COUNT(*) FROM embeddings")
    suspend fun count(): Int

    @Query("DELETE FROM embeddings")
    suspend fun clear()
}
