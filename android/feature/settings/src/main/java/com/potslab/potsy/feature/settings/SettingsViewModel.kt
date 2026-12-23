package com.potslab.potsy.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.ToolCategory
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Черновик MCP-сервера в редакторе настроек. */
data class McpServerDraft(
    val id: String = "mcp_" + UUID.randomUUID().toString().take(6),
    val name: String = "",
    val url: String = "",
    val transportIndex: Int = 0,
    val headersText: String = "",
    val enabled: Boolean = true,
    val isNew: Boolean = true,
)

/** Состояние пространства LINK → Система: разрешения, MCP, приватность, сетевой лог. */
data class SettingsUiState(
    val permissions: Map<ToolCategory, PermissionLevel> = emptyMap(),
    val privacy: PrivacySettings = PrivacySettings(),
    val mcpServers: List<McpServerConfig> = emptyList(),
    val mcpStatus: Map<String, McpServerStatus> = emptyMap(),
    val networkLog: List<NetworkLogEntry> = emptyList(),
    val routingPolicy: RoutingPolicy = RoutingPolicy(),
    val mcpDraft: McpServerDraft? = null,
    val message: String? = null,
) {
    companion object {
        val AUTO_DELETE_OPTIONS = listOf(7, 30, 90, 0)
        val LEVELS = PermissionLevel.entries

        /** Человеческое имя облачного провайдера для карточки политики (вместо сырого id). */
        fun cloudProviderLabel(id: String?): String =
            when (id?.lowercase()) {
                null, "" -> "не выбран"
                "openai" -> "OpenAI"
                "openrouter" -> "OpenRouter"
                "lmstudio" -> "LM Studio"
                "ollama" -> "Ollama"
                else -> id
            }
    }
}

/**
 * ViewModel настроек: матрица разрешений 9 категорий × 4 уровня, MCP-серверы
 * (Streamable HTTP / SSE / локальный stdio), приватность и Air-Gap, шифрование БД,
 * автоудаление аудио, сетевой лог, оптимизация батареи.
 */
class SettingsViewModel(
    private val repository: SettingsRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch { repository.permissions.collect { p -> _ui.update { it.copy(permissions = p) } } }
        viewModelScope.launch { repository.privacy.collect { p -> _ui.update { it.copy(privacy = p) } } }
        viewModelScope.launch { repository.mcpServers.collect { s -> _ui.update { it.copy(mcpServers = s) } } }
        viewModelScope.launch { repository.mcpStatus.collect { s -> _ui.update { it.copy(mcpStatus = s) } } }
        viewModelScope.launch { repository.networkLog.collect { l -> _ui.update { it.copy(networkLog = l) } } }
        viewModelScope.launch { repository.routingPolicy.collect { p -> _ui.update { it.copy(routingPolicy = p) } } }
    }

    fun setPermission(category: ToolCategory, level: PermissionLevel) {
        _ui.update { it.copy(message = "${category.label}: ${level.label}") }
        viewModelScope.launch { repository.setPermission(category, level) }
    }

    fun setPermissionByIndex(category: ToolCategory, index: Int) {
        PermissionLevel.entries.getOrNull(index)?.let { setPermission(category, it) }
    }

    fun setAirGap(enabled: Boolean) {
        _ui.update { it.copy(message = if (enabled) "Air-Gap включён: облачные маршруты заблокированы" else "Air-Gap выключен") }
        viewModelScope.launch { repository.setAirGap(enabled) }
    }

    fun updatePrivacy(transform: (PrivacySettings) -> PrivacySettings) {
        val next = transform(_ui.value.privacy)
        _ui.update { it.copy(privacy = next) }
        viewModelScope.launch { repository.updatePrivacy(next) }
    }

    fun setEncryptDatabase(enabled: Boolean) = updatePrivacy { it.copy(encryptDatabase = enabled) }

    fun setAutoDeleteAudioDays(days: Int) {
        updatePrivacy { it.copy(autoDeleteAudioDays = days) }
        _ui.update { it.copy(message = if (days == 0) "Автоудаление аудио отключено" else "Аудио старше $days дн. будет удаляться") }
    }

    fun setAutoDeleteByIndex(index: Int) {
        SettingsUiState.AUTO_DELETE_OPTIONS.getOrNull(index)?.let(::setAutoDeleteAudioDays)
    }

    fun setBatteryOptimizationExempt(exempt: Boolean) {
        _ui.update { it.copy(privacy = it.privacy.copy(batteryOptimizationExempt = exempt)) }
        viewModelScope.launch { repository.setBatteryOptimizationExempt(exempt) }
    }

    fun setAllowCloudFallback(enabled: Boolean) {
        // Активная политика маршрутизации — единственный источник резервного облака (P1-7);
        // репозиторий зеркалит privacy.allowCloudFallback для RoutingLlmProvider.
        val policy = _ui.value.routingPolicy.copy(fallbackToCloud = enabled)
        _ui.update { it.copy(routingPolicy = policy) }
        viewModelScope.launch { repository.setRoutingPolicy(policy) }
    }

    // ---------- MCP ----------

    fun startAddMcp() {
        _ui.update { it.copy(mcpDraft = McpServerDraft()) }
    }

    fun editMcp(id: String) {
        val server = _ui.value.mcpServers.firstOrNull { it.id == id } ?: return
        val headers = server.headers.entries.joinToString("\n") { "${it.key}: ${it.value}" }
        _ui.update {
            it.copy(
                mcpDraft =
                    McpServerDraft(
                        id = server.id,
                        name = server.name,
                        url = server.url,
                        transportIndex = McpTransport.entries.indexOf(server.transport).coerceAtLeast(0),
                        headersText = headers,
                        enabled = server.enabled,
                        isNew = false,
                    ),
            )
        }
    }

    fun updateMcpDraft(transform: (McpServerDraft) -> McpServerDraft) {
        _ui.update { state -> state.copy(mcpDraft = state.mcpDraft?.let(transform)) }
    }

    fun cancelMcpDraft() {
        _ui.update { it.copy(mcpDraft = null) }
    }

    fun saveMcpDraft() {
        val state = _ui.value
        val draft = state.mcpDraft ?: return
        val name = draft.name.trim()
        val url = draft.url.trim()
        if (name.isEmpty()) {
            _ui.update { it.copy(message = "Укажите название MCP-сервера") }
            return
        }
        if (!url.startsWith("http://") && !url.startsWith("https://")) {
            _ui.update { it.copy(message = "URL MCP-сервера должен начинаться с http:// или https://") }
            return
        }
        val headers =
            draft.headersText
                .lines()
                .mapNotNull { line ->
                    val idx = line.indexOf(':')
                    if (idx > 0) line.substring(0, idx).trim() to line.substring(idx + 1).trim() else null
                }
                .toMap()
        val existing = state.mcpServers.firstOrNull { it.id == draft.id }
        val server =
            McpServerConfig(
                id = draft.id,
                name = name,
                url = url,
                transport = McpTransport.entries.getOrElse(draft.transportIndex) { McpTransport.STREAMABLE_HTTP },
                enabled = draft.enabled,
                headers = headers,
                tools = existing?.tools.orEmpty(),
                lastConnectedAt = existing?.lastConnectedAt,
            )
        viewModelScope.launch {
            val result =
                if (draft.isNew || existing == null) {
                    repository.addMcpServer(server)
                } else {
                    repository.removeMcpServer(server.id)
                    repository.addMcpServer(server)
                }
            when (result) {
                is AppResult.Success ->
                    _ui.update { it.copy(mcpDraft = null, message = "MCP-сервер сохранён: $name") }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun toggleMcp(serverId: String, enabled: Boolean) {
        _ui.update { it.copy(message = "MCP ${if (enabled) "подключается" else "отключён"}: $serverId") }
        viewModelScope.launch { repository.setMcpEnabled(serverId, enabled) }
    }

    fun removeMcp(serverId: String) {
        _ui.update { it.copy(message = "MCP-сервер удалён: $serverId") }
        viewModelScope.launch { repository.removeMcpServer(serverId) }
    }

    fun clearNetworkLog() {
        _ui.update { it.copy(message = "Сетевой лог очищен") }
        viewModelScope.launch { repository.clearNetworkLog() }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }
}
