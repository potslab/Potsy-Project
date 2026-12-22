package com.potslab.potsy.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.potslab.potsy.core.database.entity.CallSessionEntity
import com.potslab.potsy.core.database.entity.CallTranscriptSegmentEntity
import com.potslab.potsy.core.database.entity.ScheduledCallEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface CallDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: CallSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertSessions(sessions: List<CallSessionEntity>)

    @Query("SELECT * FROM call_sessions ORDER BY startedAt DESC")
    fun observeSessions(): Flow<List<CallSessionEntity>>

    @Query("SELECT * FROM call_sessions WHERE id = :id")
    suspend fun getSession(id: String): CallSessionEntity?

    @Query("UPDATE call_sessions SET state = :state, endedAt = :endedAt, durationMs = :durationMs WHERE id = :id")
    suspend fun finishSession(id: String, state: String, endedAt: Long, durationMs: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranscript(entry: CallTranscriptSegmentEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTranscriptAll(entries: List<CallTranscriptSegmentEntity>)

    @Query("SELECT * FROM call_transcript_segments WHERE callId = :callId ORDER BY startMs ASC")
    fun observeTranscript(callId: String): Flow<List<CallTranscriptSegmentEntity>>

    @Query("SELECT * FROM call_transcript_segments WHERE callId = :callId ORDER BY startMs ASC")
    suspend fun getTranscript(callId: String): List<CallTranscriptSegmentEntity>

    @Query("SELECT COUNT(*) FROM call_sessions")
    suspend fun count(): Int
}

@Dao
interface ScheduledCallDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: ScheduledCallEntity)

    @Query("SELECT * FROM scheduled_calls ORDER BY scheduledAt ASC")
    fun observeAll(): Flow<List<ScheduledCallEntity>>

    @Query("SELECT * FROM scheduled_calls WHERE id = :id")
    suspend fun getById(id: String): ScheduledCallEntity?

    @Query("DELETE FROM scheduled_calls WHERE id = :id")
    suspend fun deleteById(id: String): Int

    @Query("UPDATE scheduled_calls SET status = :status, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long)
}
