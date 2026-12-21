package com.potslab.potsy.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.potslab.potsy.core.database.entity.PromiseEntity
import com.potslab.potsy.core.database.entity.StickerEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface StickerDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(sticker: StickerEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(stickers: List<StickerEntity>)

    @Query("SELECT * FROM stickers ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers WHERE status = :status ORDER BY createdAt DESC")
    fun observeByStatus(status: String): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers WHERE recordingId = :recordingId ORDER BY createdAt DESC")
    fun observeByRecording(recordingId: String): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers WHERE id = :id")
    suspend fun getById(id: String): StickerEntity?

    @Query("UPDATE stickers SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long)

    @Query("SELECT COUNT(*) FROM stickers WHERE status = 'PENDING'")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM stickers")
    suspend fun count(): Int
}

@Dao
interface PromiseDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(promise: PromiseEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(promises: List<PromiseEntity>)

    @Query("SELECT * FROM promises ORDER BY fulfilled ASC, dueAt ASC")
    fun observeAll(): Flow<List<PromiseEntity>>

    @Query("UPDATE promises SET fulfilled = :fulfilled WHERE id = :id")
    suspend fun setFulfilled(id: String, fulfilled: Boolean)

    @Query("SELECT * FROM promises WHERE id = :id")
    suspend fun getById(id: String): PromiseEntity?

    @Query("SELECT COUNT(*) FROM promises")
    suspend fun count(): Int
}
