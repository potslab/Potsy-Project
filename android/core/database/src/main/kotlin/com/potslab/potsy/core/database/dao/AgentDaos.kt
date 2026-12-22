package com.potslab.potsy.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.potslab.potsy.core.database.entity.ChatMessageEntity
import com.potslab.potsy.core.database.entity.ToolCallEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(message: ChatMessageEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(messages: List<ChatMessageEntity>)

    @Query("SELECT * FROM chat_messages ORDER BY timestamp ASC")
    fun observeAll(): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE turnId = :turnId ORDER BY timestamp ASC")
    suspend fun getForTurn(turnId: String): List<ChatMessageEntity>

    @Query("SELECT * FROM chat_messages WHERE role = 'USER' ORDER BY timestamp DESC LIMIT 1")
    suspend fun latestUserMessage(): ChatMessageEntity?

    @Query("DELETE FROM chat_messages")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM chat_messages")
    suspend fun count(): Int
}

@Dao
interface ToolCallDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(call: ToolCallEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(calls: List<ToolCallEntity>)

    @Query("SELECT * FROM tool_calls ORDER BY startedAt ASC")
    fun observeAll(): Flow<List<ToolCallEntity>>

    @Query("SELECT * FROM tool_calls WHERE turnId = :turnId ORDER BY startedAt ASC")
    fun observeByTurn(turnId: String): Flow<List<ToolCallEntity>>

    @Query("UPDATE tool_calls SET status = :status, resultJson = :resultJson, durationMs = :durationMs WHERE id = :id")
    suspend fun updateResult(id: String, status: String, resultJson: String?, durationMs: Long?)

    @Query("DELETE FROM tool_calls")
    suspend fun clear()

    @Query("SELECT COUNT(*) FROM tool_calls")
    suspend fun count(): Int
}
