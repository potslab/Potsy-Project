package com.potslab.potsy.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.potslab.potsy.core.database.entity.CompanionEntity
import com.potslab.potsy.core.database.entity.DailyDigestEntity
import com.potslab.potsy.core.database.entity.McpServerEntity
import com.potslab.potsy.core.database.entity.ModelConfigEntity
import com.potslab.potsy.core.database.entity.NetworkLogEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CompanionDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(companion: CompanionEntity)

    @Query("SELECT * FROM companions ORDER BY lastSeenAt DESC")
    fun observeAll(): Flow<List<CompanionEntity>>

    @Query("SELECT * FROM companions ORDER BY lastSeenAt DESC LIMIT 1")
    suspend fun getFirst(): CompanionEntity?

    @Query("DELETE FROM companions WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM companions")
    suspend fun count(): Int
}

@Dao
interface ModelConfigDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(config: ModelConfigEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(configs: List<ModelConfigEntity>)

    @Query("SELECT * FROM model_configs ORDER BY layer ASC, name ASC")
    fun observeAll(): Flow<List<ModelConfigEntity>>

    @Query("SELECT * FROM model_configs WHERE id = :id")
    suspend fun getById(id: String): ModelConfigEntity?

    @Query("DELETE FROM model_configs WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM model_configs")
    suspend fun count(): Int
}

@Dao
interface McpServerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(server: McpServerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(servers: List<McpServerEntity>)

    @Query("SELECT * FROM mcp_servers ORDER BY name ASC")
    fun observeAll(): Flow<List<McpServerEntity>>

    @Query("UPDATE mcp_servers SET enabled = :enabled WHERE id = :id")
    suspend fun setEnabled(id: String, enabled: Boolean)

    @Query("DELETE FROM mcp_servers WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT COUNT(*) FROM mcp_servers")
    suspend fun count(): Int
}

@Dao
interface NetworkLogDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entry: NetworkLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(entries: List<NetworkLogEntity>)

    @Query("SELECT * FROM network_log ORDER BY timestamp DESC LIMIT :limit")
    fun observeRecent(limit: Int = 100): Flow<List<NetworkLogEntity>>

    @Query("DELETE FROM network_log")
    suspend fun clear()

    /** Ротация журнала: оставляет только [limit] самых свежих записей. */
    @Query(
        "DELETE FROM network_log WHERE id NOT IN " +
            "(SELECT id FROM network_log ORDER BY timestamp DESC, id DESC LIMIT :limit)"
    )
    suspend fun pruneTo(limit: Int)

    @Query("SELECT COUNT(*) FROM network_log")
    suspend fun count(): Int
}

@Dao
interface DailyDigestDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(digest: DailyDigestEntity)

    @Query("SELECT * FROM daily_digests ORDER BY date DESC LIMIT 1")
    fun observeLatest(): Flow<DailyDigestEntity?>

    @Query("SELECT * FROM daily_digests WHERE date = :date")
    suspend fun getByDate(date: String): DailyDigestEntity?

    @Query("SELECT COUNT(*) FROM daily_digests")
    suspend fun count(): Int
}
