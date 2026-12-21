package com.potslab.potsy.core.database.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "companions")
data class CompanionEntity(
    @PrimaryKey val id: String,
    val name: String,
    val address: String,
    val firmwareVersion: String,
    val batteryPct: Int,
    val bufferBytes: Int,
    val lastSeenAt: Long,
    val buttonProfile: String = "THREE_BUTTONS",
    val brightness: Int = 3,
    val screenTimeoutSec: Int = 30,
    val theme: String = "cyan",
    val paired: Boolean = true,
    val rssi: Int = -54,
)

@Entity(
    tableName = "model_configs",
    indices = [Index("layer"), Index("installed")],
)
data class ModelConfigEntity(
    @PrimaryKey val id: String,
    val layer: String,
    val name: String,
    val modelId: String,
    val providerId: String? = null,
    val baseUrl: String? = null,
    val installed: Boolean = false,
    val active: Boolean = false,
    val sizeMb: Int = 0,
    val configJson: String = "{}",
    val updatedAt: Long = 0,
)

@Entity(
    tableName = "mcp_servers",
    indices = [Index("enabled")],
)
data class McpServerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val url: String,
    val transport: String,
    val enabled: Boolean = false,
    val headersJson: String = "{}",
    val toolsJson: String = "[]",
    val lastConnectedAt: Long? = null,
)

@Entity(
    tableName = "network_log",
    indices = [Index("timestamp"), Index("host")],
)
data class NetworkLogEntity(
    @PrimaryKey val id: String,
    val timestamp: Long,
    val host: String,
    val method: String,
    val path: String,
    val provider: String,
    val bytesOut: Long = 0,
    val bytesIn: Long = 0,
    val blockedByAirGap: Boolean = false,
    val purpose: String = "",
)

@Entity(tableName = "daily_digests")
data class DailyDigestEntity(
    @PrimaryKey val date: String,
    val recordingMinutes: Int,
    val conversations: Int,
    val streakDays: Int,
    val keyPointsJson: String = "[]",
    val focusTomorrow: String = "",
    val promisesJson: String = "[]",
    val phraseJson: String = "{}",
    val newStickersCount: Int = 0,
    val recordingsCount: Int = 0,
    val createdAt: Long = 0,
)
