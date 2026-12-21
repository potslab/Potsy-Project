package com.potslab.potsy.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "stickers",
    foreignKeys = [
        ForeignKey(
            entity = RecordingSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["recordingId"],
            onDelete = ForeignKey.SET_NULL,
        )
    ],
    indices = [Index("recordingId"), Index("type"), Index("status"), Index("createdAt")],
)
data class StickerEntity(
    @PrimaryKey val id: String,
    val type: String,
    val status: String,
    val title: String,
    val subtitle: String,
    val confidence: Float,
    val recordingId: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val sourceQuote: String? = null,
    // TaskItem
    val taskTitle: String? = null,
    val taskDueAt: Long? = null,
    val taskPriority: String? = null,
    val taskDone: Boolean? = null,
    // CalendarEventDraft
    val calendarTitle: String? = null,
    val calendarStartAt: Long? = null,
    val calendarEndAt: Long? = null,
    val calendarLocation: String? = null,
    val calendarNotes: String? = null,
    // PromiseItem
    val promiseText: String? = null,
    val promiseDueAt: Long? = null,
    val promiseContact: String? = null,
    val promiseFulfilled: Boolean? = null,
    // CallDraft
    val callContactName: String? = null,
    val callPhoneNumber: String? = null,
    val callGoal: String? = null,
    val callScheduledAt: Long? = null,
    // QuoteCard
    val quoteText: String? = null,
    val quoteAuthor: String? = null,
    val quoteContext: String? = null,
    // прочее
    val contactName: String? = null,
    val contactPhone: String? = null,
    val notePath: String? = null,
    val draftDetailsJson: String = "{}",
)

@Entity(
    tableName = "promises",
    indices = [Index("fulfilled"), Index("dueAt")],
)
data class PromiseEntity(
    @PrimaryKey val id: String,
    val stickerId: String? = null,
    val text: String,
    val dueAt: Long? = null,
    val contact: String? = null,
    val fulfilled: Boolean = false,
    val createdAt: Long = 0,
)
