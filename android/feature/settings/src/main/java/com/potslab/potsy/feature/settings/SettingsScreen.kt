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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySwitchRow
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.ToolCategory

/**
 * LINK → Система: матрица разрешений (9 категорий × Выкл / Авто (чтение) / Спрашивать / Авто),
 * MCP-серверы (Streamable HTTP / SSE / локальный stdio, CRUD, подключение, инструменты),
 * приватность (Air-Gap, шифрование БД, автоудаление аудио, сетевой лог, батарея).
 *
 * Содержимое вынесено в [LazyColumn]: экран длинный (9 категорий + MCP-карточки + сетевой
 * лог), и в один кадр рисуются только видимые элементы — иначе первый кадр содержит
 * сотни узлов и валит программный рендерер эмулятора.
 */
@Composable
fun SettingsScreen(
    state: SettingsUiState,
    vm: SettingsViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.lg, bottom = DefaultPotsyDimens.screenBottomInset),
) {
    val dimens = LocalPotsyDimens.current
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(dimens.md),
    ) {
        item(key = "header") { SettingsHeader(state) }

        item(key = "privacy_header") {
            PotsySectionHeader(
                title = "Приватность",
                subtitle = "Локальные настройки: Air-Gap, шифрование, автоудаление, батарея",
                accent = LocalPotsyColors.current.neonMint,
            )
        }
        item(key = "privacy") { PrivacyCard(state, vm) }

        item(key = "policy_header") {
            PotsySectionHeader(
                title = "Активная политика (только чтение)",
                subtitle = "Применяется движком маршрутизации; меняется профилем и Air-Gap",
                accent = LocalPotsyColors.current.neonAmber,
            )
        }
        item(key = "policy") { ActivePolicyCard(state.routingPolicy) }

        item(key = "permissions_header") {
            PotsySectionHeader(
                title = "Матрица разрешений инструментов",
                subtitle = "9 категорий × Выкл / Авто (чтение) / Спрашивать / Авто",
                accent = LocalPotsyColors.current.neonCyan,
            )
        }
        items(ToolCategory.entries, key = { "perm_${it.name}" }) { category ->
            PermissionCard(
                category = category,
                level = state.permissions[category] ?: PermissionLevel.ASK,
                onSelect = { index -> vm.setPermissionByIndex(category, index) },
            )
        }

        item(key = "mcp_header") {
            PotsySectionHeader(
                title = "MCP-серверы",
                subtitle = "Streamable HTTP · SSE · локальный stdio · подключение и инструменты",
                accent = LocalPotsyColors.current.neonViolet,
            )
        }
        item(key = "mcp_add") {
            PotsyButton(
                text = "+ Добавить MCP-сервер",
                onClick = vm::startAddMcp,
                accent = LocalPotsyColors.current.neonViolet,
                filled = true,
            )
        }
        state.mcpDraft?.let { draft ->
            item(key = "mcp_draft") { McpDraftCard(draft = draft, vm = vm) }
        }
        if (state.mcpServers.isEmpty()) {
            item(key = "mcp_empty") {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text(
                        text = "MCP-серверы не настроены. Добавьте сервер, чтобы расширить инструменты агента.",
                        style = LocalPotsyTypography.current.bodyMedium,
                        color = LocalPotsyColors.current.textSecondary,
                    )
                }
            }
        }
        items(state.mcpServers, key = { "mcp_${it.id}" }) { server ->
            McpServerCard(server = server, status = state.mcpStatus[server.id], vm = vm)
        }

        item(key = "net_header") {
            PotsySectionHeader(
                title = "Сетевой лог",
                subtitle = "Записей: ${state.networkLog.size} · что и куда уходило",
                accent = LocalPotsyColors.current.neonAmber,
            )
        }
        item(key = "net_toolbar") { NetworkLogToolbar(state, vm) }
        items(state.networkLog.take(12), key = { "net_${it.id}" }) { entry ->
            NetworkLogCard(entry)
        }
    }
}

@Composable
private fun SettingsHeader(state: SettingsUiState) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    Column(verticalArrangement = Arrangement.spacedBy(dimens.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = "Система", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Разрешения · MCP · Приватность",
                    style = typography.monoMicro,
                    color = colors.neonAmber,
                )
            }
            PotsyBadge(text = "SETTINGS", color = colors.neonAmber)
        }
        if (state.message != null) PotsyBadge(text = state.message, color = colors.neonMint)
    }
}

@Composable
private fun PrivacyCard(state: SettingsUiState, vm: SettingsViewModel) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan), active = state.privacy.airGap) {
        Text(text = "ПРИВАТНОСТЬ", style = typography.monoMicro, color = colors.neonMint)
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
            title = "Резервное облако",
            subtitle = "Разрешить облако при недоступности локальной модели",
            checked = state.routingPolicy.fallbackToCloud,
            onCheckedChange = vm::setAllowCloudFallback,
            accent = colors.neonCyan,
        )
    }
}

@Composable
private fun ActivePolicyCard(policy: RoutingPolicy) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonCyan)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "ПРОФИЛЬ МАРШРУТИЗАЦИИ", style = typography.monoMicro, color = colors.neonAmber, modifier = Modifier.weight(1f))
            PotsyBadge(text = policy.profile.label, color = colors.routingAccent(policy.profile))
        }
        PolicyRow(label = "Облачные запросы", value = if (policy.allowCloud) "разрешены" else "запрещены")
        PolicyRow(label = "Резервное облако", value = if (policy.fallbackToCloud) "включено" else "выключено")
        PolicyRow(label = "Облачный провайдер", value = SettingsUiState.cloudProviderLabel(policy.cloudProviderId))
    }
}

@Composable
private fun PolicyRow(label: String, value: String) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = label, style = typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.weight(1f))
        Text(text = value, style = typography.monoSmall, color = colors.textPrimary)
    }
}

@Composable
private fun PermissionCard(
    category: ToolCategory,
    level: PermissionLevel,
    onSelect: (Int) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonCyan, colors.neonViolet),
        contentPadding = PaddingValues(horizontal = dimens.lg, vertical = dimens.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = category.label, style = typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
            PotsyBadge(text = level.shortLabel(), color = levelColor(level, colors))
        }
        // Все 4 уровня в переносимых чипах: «Авто (чтение)» + «Спрашивать» + «Авто»
        // не помещаются в одну строку 411dp и обрезались справа.
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            SettingsUiState.LEVELS.forEachIndexed { index, option ->
                PotsyChip(
                    text = option.shortLabel(),
                    selected = option == level,
                    onClick = { onSelect(index) },
                    accent = levelColor(option, colors),
                )
            }
        }
    }
}

@Composable
private fun NetworkLogToolbar(state: SettingsUiState, vm: SettingsViewModel) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.glassStroke)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "ИСХОДЯЩИЕ ЗАПРОСЫ", style = typography.monoMicro, color = colors.neonAmber, modifier = Modifier.weight(1f))
            PotsyButton(text = "Очистить", onClick = vm::clearNetworkLog, accent = colors.danger, enabled = state.networkLog.isNotEmpty())
        }
        if (state.networkLog.isEmpty()) {
            Text(text = "Сетевой лог пуст.", style = typography.bodyMedium, color = colors.textSecondary)
        }
    }
}

@Composable
private fun NetworkLogCard(entry: NetworkLogEntry) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonAmber.copy(alpha = 0.6f), colors.glassStroke),
        contentPadding = PaddingValues(horizontal = dimens.lg, vertical = dimens.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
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

@Composable
private fun McpDraftCard(draft: McpServerDraft, vm: SettingsViewModel) {
    val dimens = LocalPotsyDimens.current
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
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = draft.name,
            onValueChange = { value -> vm.updateMcpDraft { it.copy(name = value) } },
            label = "Название",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = draft.url,
            onValueChange = { value -> vm.updateMcpDraft { it.copy(url = value) } },
            label = "URL сервера (например, https://mcp.example.com/mcp)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        Text(text = "Транспорт", style = typography.monoSmall, color = colors.textSecondary)
        PotsyOptionRow(
            options = McpTransport.entries.map { it.label },
            selectedIndex = draft.transportIndex,
            onSelect = { index -> vm.updateMcpDraft { it.copy(transportIndex = index) } },
            accent = colors.neonViolet,
        )
        Spacer(Modifier.height(dimens.xs))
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
        Spacer(Modifier.height(dimens.space6))
        PotsyButton(text = "Сохранить MCP-сервер", onClick = vm::saveMcpDraft, accent = colors.neonMint, filled = true)
    }
}

@Composable
private fun McpServerCard(server: McpServerConfig, status: McpServerStatus?, vm: SettingsViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val connected = status?.connected ?: server.enabled
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(if (connected) colors.neonMint else colors.glassStroke, colors.neonViolet),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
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
            Spacer(Modifier.height(dimens.xs))
            server.tools.forEach { tool ->
                Column(Modifier.padding(vertical = dimens.space2)) {
                    Text(text = "· ${tool.name}", style = typography.monoSmall, color = colors.neonCyan)
                    Text(text = tool.description, style = typography.monoMicro, color = colors.textSecondary)
                }
            }
        }
        Spacer(Modifier.height(dimens.space6))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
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

/** Короткие подписи чипов: все 4 уровня помещаются в строку карточки без горизонтального скролла. */
private fun PermissionLevel.shortLabel(): String =
    when (this) {
        PermissionLevel.OFF -> "Выкл"
        PermissionLevel.AUTO_READ -> "Авто (чтение)"
        PermissionLevel.ASK -> "Спрашивать"
        PermissionLevel.AUTO -> "Авто"
    }
