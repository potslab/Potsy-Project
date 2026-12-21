package com.potslab.potsy.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySwitchRow
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.ToolCategory

/**
 * LINK → Система: матрица разрешений (9 категорий × Выкл / Авто(чтение) / Спрашивать / Авто),
 * MCP-серверы (Streamable HTTP / SSE / локальный stdio, CRUD, подключение, инструменты),
 * приватность (Air-Gap, шифрование БД, автоудаление аудио, сетевой лог, батарея).
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    vm: SettingsViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 148.dp),
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val scroll = rememberScrollState()

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(text = "Система", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Разрешения · MCP · Приватность · ${state.routingPolicy.profile.label}",
                    style = typography.monoMicro,
                    color = colors.neonAmber,
                )
            }
            PotsyBadge(text = "SETTINGS", color = colors.neonAmber)
        }
        if (state.message != null) PotsyBadge(text = state.message, color = colors.neonMint)

        PotsySectionHeader(
            title = "Приватность и Air-Gap",
            subtitle = "Исходящие облачные действия проходят через профиль маршрутизации",
            accent = colors.neonMint,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan), active = state.privacy.airGap) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "AIR-GAP И ШИФРОВАНИЕ", style = typography.monoMicro, color = colors.neonMint, modifier = Modifier.weight(1f))
                PotsyBadge(
                    text = if (state.privacy.airGap) "AIR-GAP ON" else "AIR-GAP OFF",
                    color = if (state.privacy.airGap) colors.neonMint else colors.neonAmber,
                )
            }
            PotsySwitchRow(
                title = "Air-Gap (только локально)",
                subtitle = "Блокировать все исходящие сетевые запросы",
                checked = state.privacy.airGap,
                onCheckedChange = vm::setAirGap,
                accent = colors.neonMint,
            )
            PotsySwitchRow(
                title = "Шифрование БД",
                subtitle = "SQLCipher + ключ в Android Keystore",
                checked = state.privacy.encryptDatabase,
                onCheckedChange = vm::setEncryptDatabase,
                accent = colors.neonCyan,
            )
            Text(text = "Автоудаление аудио", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = SettingsUiState.AUTO_DELETE_OPTIONS.map { if (it == 0) "Никогда" else "$it дн." },
                selectedIndex = SettingsUiState.AUTO_DELETE_OPTIONS.indexOf(state.privacy.autoDeleteAudioDays).coerceAtLeast(1),
                onSelect = vm::setAutoDeleteByIndex,
                accent = colors.neonMint,
            )
            PotsySwitchRow(
                title = "Оптимизация батареи",
                subtitle = "Исключить из оптимизации для фоновой записи и BLE",
                checked = state.privacy.batteryOptimizationExempt,
                onCheckedChange = vm::setBatteryOptimizationExempt,
                accent = colors.neonAmber,
            )
            PotsySwitchRow(
                title = "Разрешить облачный fallback",
                subtitle = "Если задан профиль с облаком",
                checked = state.privacy.allowCloudFallback,
                onCheckedChange = vm::setAllowCloudFallback,
                accent = colors.neonCyan,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text =
                    "Политика: ${state.routingPolicy.profile.label} · allowCloud=${state.routingPolicy.allowCloud} · " +
                        "fallback=${state.routingPolicy.fallbackToCloud} · провайдер=${state.routingPolicy.cloudProviderId ?: "—"}",
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
        }

        PotsySectionHeader(
            title = "Матрица разрешений инструментов",
            subtitle = "9 категорий × Выкл / Авто (чтение) / Спрашивать / Авто",
            accent = colors.neonCyan,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
            ToolCategory.entries.forEach { category ->
                val level = state.permissions[category] ?: PermissionLevel.ASK
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = category.label, style = typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                        PotsyBadge(
                            text = level.label,
                            color = levelColor(level, colors),
                        )
                    }
                    PotsyOptionRow(
                        options = SettingsUiState.LEVELS.map { it.label },
                        selectedIndex = SettingsUiState.LEVELS.indexOf(level),
                        onSelect = { vm.setPermissionByIndex(category, it) },
                        accent = levelColor(level, colors),
                    )
                }
            }
        }

        PotsySectionHeader(
            title = "MCP-серверы",
            subtitle = "Streamable HTTP · SSE · локальный stdio · подключение и инструменты",
            accent = colors.neonViolet,
        )
        PotsyButton(text = "+ Добавить MCP-сервер", onClick = vm::startAddMcp, accent = colors.neonViolet, filled = true)

        state.mcpDraft?.let { draft -> McpDraftCard(draft = draft, vm = vm) }

        if (state.mcpServers.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(text = "MCP-серверы не настроены. Добавьте сервер, чтобы расширить инструменты агента.", style = typography.bodyMedium, color = colors.textSecondary)
            }
        }
        state.mcpServers.forEach { server ->
            McpServerCard(server = server, status = state.mcpStatus[server.id], vm = vm)
        }

        PotsySectionHeader(
            title = "Сетевой лог",
            subtitle = "${state.networkLog.size} записей · что и куда уходило",
            accent = colors.neonAmber,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.glassStroke)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "ИСХОДЯЩИЕ ЗАПРОСЫ", style = typography.monoMicro, color = colors.neonAmber, modifier = Modifier.weight(1f))
                PotsyButton(text = "Очистить", onClick = vm::clearNetworkLog, accent = colors.danger, enabled = state.networkLog.isNotEmpty())
            }
            if (state.networkLog.isEmpty()) {
                Text(text = "Сетевой лог пуст.", style = typography.bodyMedium, color = colors.textSecondary)
            }
            state.networkLog.take(12).forEach { entry ->
                Column(Modifier.padding(vertical = 4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(text = entry.host, style = typography.monoSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                        if (entry.blockedByAirGap) PotsyBadge(text = "ЗАБЛОКИРОВАН AIR-GAP", color = colors.danger)
                        Text(text = Formatters.formatDate(entry.timestamp), style = typography.monoMicro, color = colors.textMuted)
                    }
                    Text(
                        text = "${entry.method} ${entry.path} · ${entry.provider} · ${entry.purpose}",
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                    )
                }
            }
        }
    }
}

@Composable
private fun McpDraftCard(draft: McpServerDraft, vm: SettingsViewModel) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan), active = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (draft.isNew) "НОВЫЙ MCP-СЕРВЕР" else "РЕДАКТИРОВАНИЕ MCP",
                style = typography.monoMicro,
                color = colors.neonViolet,
                modifier = Modifier.weight(1f),
            )
            PotsyButton(text = "Отмена", onClick = vm::cancelMcpDraft, accent = colors.textSecondary)
        }
        Spacer(Modifier.height(6.dp))
        PotsyTextField(
            value = draft.name,
            onValueChange = { value -> vm.updateMcpDraft { it.copy(name = value) } },
            label = "Название",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(6.dp))
        PotsyTextField(
            value = draft.url,
            onValueChange = { value -> vm.updateMcpDraft { it.copy(url = value) } },
            label = "URL (https://mcp.example.com/mcp или http://127.0.0.1:4100/mcp)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(6.dp))
        Text(text = "Транспорт", style = typography.monoSmall, color = colors.textSecondary)
        PotsyOptionRow(
            options = McpTransport.entries.map { it.label },
            selectedIndex = draft.transportIndex,
            onSelect = { index -> vm.updateMcpDraft { it.copy(transportIndex = index) } },
            accent = colors.neonViolet,
        )
        Spacer(Modifier.height(4.dp))
        PotsyTextField(
            value = draft.headersText,
            onValueChange = { value -> vm.updateMcpDraft { it.copy(headersText = value) } },
            label = "Заголовки (Key: Value, по одному в строке)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonAmber,
            singleLine = false,
            minLines = 2,
        )
        PotsySwitchRow(
            title = "Подключить сразу",
            checked = draft.enabled,
            onCheckedChange = { value -> vm.updateMcpDraft { it.copy(enabled = value) } },
            accent = colors.neonMint,
        )
        Spacer(Modifier.height(6.dp))
        PotsyButton(text = "Сохранить MCP-сервер", onClick = vm::saveMcpDraft, accent = colors.neonMint, filled = true)
    }
}

@Composable
private fun McpServerCard(server: McpServerConfig, status: McpServerStatus?, vm: SettingsViewModel) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val connected = status?.connected ?: server.enabled
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(if (connected) colors.neonMint else colors.glassStroke, colors.neonViolet),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                Text(text = server.name, style = typography.titleMedium, color = colors.textPrimary)
                Text(text = server.url, style = typography.monoMicro, color = colors.neonViolet)
                Text(
                    text = "${server.transport.label} · инструментов: ${server.tools.size} · ${status?.message ?: if (server.enabled) "включён" else "выключен"}",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
            PotsyBadge(text = if (connected) "ПОДКЛЮЧЁН" else "ОТКЛЮЧЁН", color = if (connected) colors.neonMint else colors.textMuted)
        }
        PotsySwitchRow(
            title = "Подключение",
            subtitle = if (server.headers.isNotEmpty()) "заголовков: ${server.headers.size}" else "без дополнительных заголовков",
            checked = connected,
            onCheckedChange = { value -> vm.toggleMcp(server.id, value) },
            accent = colors.neonMint,
        )
        if (server.tools.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            server.tools.forEach { tool ->
                Column(Modifier.padding(vertical = 2.dp)) {
                    Text(text = "· ${tool.name}", style = typography.monoSmall, color = colors.neonCyan)
                    Text(text = tool.description, style = typography.monoMicro, color = colors.textSecondary)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PotsyButton(text = "Изменить", onClick = { vm.editMcp(server.id) }, accent = colors.neonViolet)
            PotsyButton(text = "Удалить", onClick = { vm.removeMcp(server.id) }, accent = colors.danger)
        }
    }
}

private fun levelColor(
    level: PermissionLevel,
    colors: com.potslab.potsy.core.designsystem.theme.PotsyColors,
) = when (level) {
    PermissionLevel.OFF -> colors.textMuted
    PermissionLevel.AUTO_READ -> colors.neonCyan
    PermissionLevel.ASK -> colors.neonAmber
    PermissionLevel.AUTO -> colors.neonMint
}
