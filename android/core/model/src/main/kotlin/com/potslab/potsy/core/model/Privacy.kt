package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class McpTransport(val label: String) {
    STREAMABLE_HTTP("Streamable HTTP"),
    SSE("SSE"),
    LOCAL_STDIO("Локальный stdio"),
}

@Serializable
enum class ToolCategory(val label: String) {
    MEMORY("Память/Транскрипты"),
    VAULT("Obsidian Vault"),
    CALENDAR("Календарь"),
    CONTACTS("Контакты"),
    TASKS("Задачи/Стикеры"),
    TELEPHONY("Телефония"),
    WEB("Веб-поиск"),
    COMPANION("ESP32-S3"),
    ARTIFACTS("Артефакты"),
}

@Serializable
enum class PermissionLevel(val label: String) {
    OFF("Выкл"),
    AUTO_READ("Авто (чтение)"),
    ASK("Спрашивать перед действием"),
    AUTO("Авто"),
}

@Serializable
enum class AirGapState { OFF, ON }

@Serializable
data class McpTool(
    val name: String,
    val description: String,
    val inputSchemaJson: String = "{}",
)

@Serializable
data class McpServerConfig(
    val id: String,
    val name: String,
    val url: String,
    val transport: McpTransport,
    val enabled: Boolean = false,
    val headers: Map<String, String> = emptyMap(),
    val tools: List<McpTool> = emptyList(),
    val lastConnectedAt: Long? = null,
)

@Serializable
data class McpServerStatus(
    val serverId: String,
    val connected: Boolean = false,
    val toolCount: Int = 0,
    val message: String = "",
)

@Serializable
data class PrivacySettings(
    val airGap: Boolean = false,
    val encryptDatabase: Boolean = true,
    val autoDeleteAudioDays: Int = 30,
    val shareDiagnostics: Boolean = false,
    val allowCloudFallback: Boolean = false,
    val batteryOptimizationExempt: Boolean = false,
    val localMcpServerEnabled: Boolean = true,
    val localMcpPort: Int = 8765,
)

@Serializable
data class NetworkLogEntry(
    val id: String,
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

@Serializable
data class ToolDefinition(
    val name: String,
    val description: String,
    val category: ToolCategory,
    val permission: PermissionLevel,
    val parametersJsonSchema: String = "{}",
)

@Serializable
data class ToolExecutionResult(
    val ok: Boolean,
    val outputJson: String,
    val summary: String = "",
    val pendingConfirmation: Boolean = false,
)
