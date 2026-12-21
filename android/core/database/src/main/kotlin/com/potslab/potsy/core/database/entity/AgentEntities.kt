package com.potslab.potsy.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "chat_messages",
    indices = [Index("timestamp"), Index("turnId"), Index("role")],
)
data class ChatMessageEntity(
    @PrimaryKey val id: String,
    val role: String,
    val text: String,
    val timestamp: Long,
    val source: String? = null,
    val turnId: String? = null,
    val isStreaming: Boolean = false,
)

@Entity(
    tableName = "tool_calls",
    indices = [Index("turnId"), Index("status")],
)
data class ToolCallEntity(
    @PrimaryKey val id: String,
    val turnId: String,
    val name: String,
    val argumentsJson: String = "{}",
    val status: String = "PENDING",
    val resultJson: String? = null,
    val startedAt: Long = 0,
    val durationMs: Long? = null,
    val requiresConfirmation: Boolean = false,
)
