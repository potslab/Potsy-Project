package com.potslab.potsy.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "recording_sessions",
    indices = [Index("startedAt"), Index("source")],
)
data class RecordingSessionEntity(
    @PrimaryKey val id: String,
    val title: String,
    val source: String,
    val route: String,
    val startedAt: Long,
    val durationMs: Long,
    val summary: String,
    val tagsJson: String = "[]",
    val waveformJson: String = "[]",
    val speakersJson: String = "[]",
    val vaultPath: String? = null,
    val stickerCount: Int = 0,
    val createdAt: Long = startedAt,
)

@Entity(
    tableName = "transcript_segments",
    foreignKeys = [
        ForeignKey(
            entity = RecordingSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [Index("recordingId"), Index("startMs")],
)
data class TranscriptSegmentEntity(
    @PrimaryKey val id: String,
    val recordingId: String,
    val speakerName: String,
    val speakerRole: String,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float = 1f,
)
