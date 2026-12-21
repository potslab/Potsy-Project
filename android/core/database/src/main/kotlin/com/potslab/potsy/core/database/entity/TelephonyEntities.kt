package com.potslab.potsy.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "call_sessions",
    indices = [Index("startedAt"), Index("state"), Index("direction")],
)
data class CallSessionEntity(
    @PrimaryKey val id: String,
    val partyName: String,
    val partyNumber: String? = null,
    val partyContactId: String? = null,
    val direction: String,
    val mode: String,
    val state: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val goal: String? = null,
    val summary: String = "",
    val handsfree: Boolean = false,
    val audioRoute: String = "PHONE_MIC",
    val speakerOn: Boolean = false,
    val agentGreeting: String? = null,
    val isSecretary: Boolean = false,
    val durationMs: Long = 0,
    val draftId: String? = null,
    val recorded: Boolean = true,
)

@Entity(
    tableName = "call_transcript_segments",
    foreignKeys = [
        ForeignKey(
            entity = CallSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["callId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("callId"), Index("startMs")],
)
data class CallTranscriptSegmentEntity(
    @PrimaryKey val id: String,
    val callId: String,
    val speaker: String,
    val role: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val timestamp: Long = 0,
)
