package com.potslab.potsy.feature.coreagent

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.MarkdownLite
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyGlyph
import com.potslab.potsy.core.designsystem.components.PotsyGlyphIcon
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.ToolTrace

/**
 * Пространство Core: чат персонального агента на стеклянных баблах, сворачиваемый
 * трейс инструментов, артефакты (таблица/план), карточка предпросмотра звонка,
 * переключатель профиля маршрутизации, чипы контекста и ввод/PTT.
 */
@Composable
fun CoreAgentScreen(
    state: CoreAgentUiState,
    onInputChange: (String) -> Unit,
    onSend: () -> Unit,
    onToggleChip: (String) -> Unit,
    onSelectProfile: (RoutingProfile) -> Unit,
    onToggleTracePanel: (String) -> Unit,
    onToggleTraceRow: (String) -> Unit,
    onConfirmCall: () -> Unit,
    onCancelCall: () -> Unit,
    onAcceptProposal: (Sticker) -> Unit,
    onDismissProposal: (String) -> Unit,
    onWikiLink: (String) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.coreContentTop, bottom = DefaultPotsyDimens.screenBottomInset),
) {
    val dimens = LocalPotsyDimens.current
    val scroll = rememberScrollState()
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.space14),
    ) {
        // Место под hero-аватар SpatialDeck (центр 0.30·H, бокс 280dp).
        Spacer(Modifier.height(dimens.heroSpacerHeight))

        val profileIndex = CoreAgentUiState.PROFILE_OPTIONS.indexOf(state.profile).coerceAtLeast(0)
        PotsyOptionRow(
            options = CoreAgentUiState.PROFILE_OPTIONS.map { CoreAgentUiState.profileLabel(it) },
            selectedIndex = profileIndex,
            onSelect = { onSelectProfile(CoreAgentUiState.PROFILE_OPTIONS[it]) },
            accent = LocalPotsyColors.current.neonAmber,
        )

        if (state.pttActive || state.sending || state.avatarState != AvatarState.IDLE) {
            AgentActivityRow(state)
        }

        if (state.messages.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    text = "Спросите агента о записях, Vault или звонках — или удерживайте кнопку микрофона в доке.",
                    style = LocalPotsyTypography.current.bodyMedium,
                    color = LocalPotsyColors.current.textSecondary,
                )
            }
        }

        state.messages.forEach { message ->
            ChatBubble(message)
            if (message.role == ChatRole.ASSISTANT) {
                val turnTraces = state.traces.filter { it.turnId == message.turnId }
                if (turnTraces.isNotEmpty()) {
                    val turnId = message.turnId.orEmpty()
                    TracePanel(
                        turnId = turnId,
                        traces = turnTraces,
                        collapsed = turnId in state.collapsedTracePanels,
                        expandedRows = state.expandedTraceRows,
                        onTogglePanel = { onToggleTracePanel(turnId) },
                        onToggleRow = onToggleTraceRow,
                    )
                }
            }
        }

        state.pendingCall?.let { pending ->
            CallPreviewCard(pending, onConfirmCall, onCancelCall)
        }

        if (state.proposals.isNotEmpty()) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColors = listOf(LocalPotsyColors.current.neonAmber, LocalPotsyColors.current.neonMint),
            ) {
                Text(
                    text = "ПРЕДЛОЖЕННЫЕ СТИКЕРЫ",
                    style = LocalPotsyTypography.current.monoMicro,
                    color = LocalPotsyColors.current.neonAmber,
                )
                state.proposals.forEach { sticker ->
                    Spacer(Modifier.height(dimens.sm))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "${sticker.type.name} · ${sticker.title}",
                                style = LocalPotsyTypography.current.bodyMedium,
                                color = LocalPotsyColors.current.textPrimary,
                            )
                            if (sticker.subtitle.isNotBlank()) {
                                Text(
                                    text = sticker.subtitle,
                                    style = LocalPotsyTypography.current.monoMicro,
                                    color = LocalPotsyColors.current.textSecondary,
                                )
                            }
                        }
                        PotsyButton(
                            text = "В стикеры",
                            onClick = { onAcceptProposal(sticker) },
                            accent = LocalPotsyColors.current.neonMint,
                            filled = true,
                        )
                        PotsyButton(
                            text = "Скрыть",
                            onClick = { onDismissProposal(sticker.id) },
                            accent = LocalPotsyColors.current.textSecondary,
                        )
                    }
                }
            }
        }

        if (state.artifacts.isNotEmpty()) {
            PotsySectionHeader(
                title = "Артефакты",
                subtitle = "Таблицы, планы и документы от агента",
                accent = LocalPotsyColors.current.neonViolet,
            )
            state.artifacts.forEach { card -> ArtifactView(card, onWikiLink) }
        }

        if (state.error != null) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColors = listOf(LocalPotsyColors.current.danger, LocalPotsyColors.current.neonAmber),
            ) {
                Text(
                    text = state.error,
                    style = LocalPotsyTypography.current.monoSmall,
                    color = LocalPotsyColors.current.danger,
                )
            }
        }

        state.statusNote?.let { note ->
            Text(
                text = note,
                style = LocalPotsyTypography.current.monoMicro,
                color = LocalPotsyColors.current.textSecondary,
            )
        }

        PotsySectionHeader(
            title = "Контекст",
            subtitle = "Чипы подмешиваются в запрос агенту",
            accent = LocalPotsyColors.current.neonCyan,
        )
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(dimens.sm),
        ) {
            state.availableChips.forEach { chip ->
                PotsyChip(
                    text = chip.label,
                    selected = chip.id in state.selectedChipIds,
                    onClick = { onToggleChip(chip.id) },
                    accent = LocalPotsyColors.current.neonCyan,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dimens.sm),
        ) {
            PotsyTextField(
                value = state.input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                placeholder = "Спросите агента…",
                accent = LocalPotsyColors.current.neonCyan,
            )
            PotsyButton(
                text = "Отправить",
                onClick = onSend,
                accent = LocalPotsyColors.current.neonCyan,
                filled = true,
                enabled = state.input.isNotBlank() && !state.sending,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.End,
        ) {
            PotsyButton(
                text = "Очистить историю",
                onClick = onClearHistory,
                accent = LocalPotsyColors.current.textSecondary,
            )
        }
    }
}

@Composable
private fun AgentActivityRow(state: CoreAgentUiState) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val accent = colors.semanticAccent(state.avatarState)
    val label =
        when {
            state.pttActive -> "Слушаю…"
            state.avatarState == AvatarState.SPEAKING -> "Отвечаю…"
            state.avatarState == AvatarState.THINKING -> "Думаю…"
            state.avatarState == AvatarState.OFFLINE_ERROR -> "Офлайн"
            else -> "Готов"
        }
    Row(
        modifier =
            Modifier
                .clip(shapes.pill)
                .background(accent.copy(alpha = 0.12f))
                .border(dimens.borderThin, accent.copy(alpha = 0.45f), shapes.pill)
                .padding(horizontal = dimens.md, vertical = dimens.space6),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(dimens.sm),
    ) {
        Box(Modifier.size(dimens.sm).clip(shapes.circle).background(accent))
        Text(text = label, style = typography.monoMicro, color = accent)
        if (state.sending) {
            Text(text = "·", style = typography.monoMicro, color = colors.textSecondary)
        }
    }
}

@Composable
private fun ChatBubble(message: ChatMessage) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current

    if (message.role == ChatRole.USER) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            GlassCard(
                modifier = Modifier.widthIn(max = dimens.bubbleMaxWidth),
                borderColors = listOf(colors.neonCyan, colors.neonCyan.copy(alpha = 0.35f)),
                contentPadding = PaddingValues(horizontal = dimens.space14, vertical = dimens.md),
            ) {
                Text(text = message.text, style = typography.bodyMedium, color = colors.textPrimary)
            }
        }
    } else {
        val isCloud = message.source == AgentSource.CLOUD
        val sourceColor = if (isCloud) colors.neonAmber else colors.neonMint
        val sourceLabel = if (isCloud) "CLOUD • OpenAI" else "LOCAL • LiteRT"
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Start) {
            GlassCard(
                modifier = Modifier.widthIn(max = dimens.artifactMaxWidth),
                borderColors = listOf(sourceColor.copy(alpha = 0.65f), colors.neonViolet.copy(alpha = 0.35f)),
                contentPadding = PaddingValues(horizontal = dimens.space14, vertical = dimens.md),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    PotsyBadge(text = sourceLabel, color = sourceColor)
                    Text(
                        text = Formatters.formatClock(message.timestamp / 1000),
                        style = typography.monoMicro,
                        color = colors.textMuted,
                    )
                }
                Spacer(Modifier.height(dimens.sm))
                Text(
                    text = message.text.ifBlank { "…" },
                    style = typography.bodyMedium,
                    color = colors.textPrimary,
                )
                if (message.isStreaming) {
                    Spacer(Modifier.height(dimens.space6))
                    Text(text = "▍ поток токенов", style = typography.monoMicro, color = sourceColor)
                }
            }
        }
    }
}

@Composable
private fun TracePanel(
    turnId: String,
    traces: List<ToolTrace>,
    collapsed: Boolean,
    expandedRows: Set<String>,
    onTogglePanel: () -> Unit,
    onToggleRow: (String) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val totalMs = traces.sumOf { it.durationMs }
    val running = traces.any { it.status == ToolCallStatus.RUNNING || it.status == ToolCallStatus.PENDING }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors =
            if (running) listOf(colors.neonAmber, colors.neonViolet)
            else listOf(colors.neonViolet.copy(alpha = 0.65f), colors.neonCyan.copy(alpha = 0.35f)),
        active = running,
    ) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = "Свернуть трейс", onClick = onTogglePanel),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dimens.sm),
        ) {
            PotsyGlyphIcon(
                glyph = if (collapsed) PotsyGlyph.CHEVRON_DOWN else PotsyGlyph.CHEVRON_UP,
                color = colors.neonViolet,
                modifier = Modifier.size(dimens.space14),
            )
            Text(
                text = "ТРЕЙС ИНСТРУМЕНТОВ · ${traces.size}",
                style = typography.monoMicro,
                color = colors.neonViolet,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = if (running) "выполняется" else "${totalMs} мс",
                style = typography.monoMicro,
                color = if (running) colors.neonAmber else colors.textMuted,
            )
        }
        if (!collapsed) {
            Spacer(Modifier.height(dimens.sm))
            traces.forEach { trace ->
                TraceRow(
                    trace = trace,
                    expanded = trace.id in expandedRows,
                    onClick = { onToggleRow(trace.id) },
                )
            }
        }
    }
}

@Composable
private fun TraceRow(trace: ToolTrace, expanded: Boolean, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val statusColor =
        when (trace.status) {
            ToolCallStatus.SUCCEEDED -> colors.neonMint
            ToolCallStatus.RUNNING, ToolCallStatus.PENDING -> colors.neonAmber
            ToolCallStatus.FAILED, ToolCallStatus.DENIED -> colors.danger
            ToolCallStatus.AWAITING_CONFIRMATION -> colors.neonAmber
        }
    val pulse: Float =
        if (trace.status == ToolCallStatus.RUNNING || trace.status == ToolCallStatus.PENDING) {
            val transition = rememberInfiniteTransition(label = "tracePulse")
            val value by
                transition.animateFloat(
                    initialValue = 0.3f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(650, easing = LinearEasing), RepeatMode.Reverse),
                    label = "tracePulseValue",
                )
            value
        } else {
            1f
        }
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(vertical = dimens.xs)
                .clip(shapes.sm)
                .clickable(role = Role.Button, onClickLabel = "JSON инструмента ${trace.name}", onClick = onClick)
                .padding(vertical = dimens.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Box(Modifier.size(dimens.sm).clip(shapes.circle).background(statusColor.copy(alpha = pulse)))
            Text(
                text = trace.name,
                style = typography.monoSmall.copy(fontWeight = FontWeight.Medium),
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            Text(text = "${trace.durationMs} мс", style = typography.monoMicro, color = colors.textSecondary)
            PotsyGlyphIcon(
                glyph = if (expanded) PotsyGlyph.CHEVRON_UP else PotsyGlyph.CHEVRON_DOWN,
                color = colors.textMuted,
                modifier = Modifier.size(dimens.md),
            )
        }
        if (trace.summary.isNotBlank()) {
            Text(
                text = trace.summary,
                style = typography.bodyMedium,
                color = colors.textSecondary,
                modifier = Modifier.padding(start = dimens.lg),
            )
        }
        if (expanded) {
            Spacer(Modifier.height(dimens.xs))
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(start = dimens.lg)
                        .clip(shapes.sm)
                        .background(colors.voidBlack.copy(alpha = 0.55f))
                        .border(dimens.borderThin, colors.glassStroke, shapes.sm)
                        .padding(dimens.sm),
                verticalArrangement = Arrangement.spacedBy(dimens.xs),
            ) {
                Text(text = "args: ${trace.argumentsJson}", style = typography.monoMicro, color = colors.neonCyan)
                if (trace.resultPreview.isNotBlank()) {
                    Text(
                        text = "result: ${trace.resultPreview}",
                        style = typography.monoMicro,
                        color = colors.neonMint,
                    )
                }
            }
        }
    }
}

@Composable
private fun CallPreviewCard(
    pending: AgentCallPreview,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonAmber, colors.neonPulseMagenta),
        active = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyGlyphIcon(glyph = PotsyGlyph.PHONE, color = colors.neonAmber, modifier = Modifier.size(dimens.space18))
            Text(
                text = "ПРЕДПРОСМОТР ЗВОНКА",
                style = typography.monoMicro,
                color = colors.neonAmber,
                modifier = Modifier.weight(1f),
            )
            PotsyBadge(text = "ТРЕБУЕТ ПОДТВЕРЖДЕНИЯ", color = colors.neonAmber)
        }
        Spacer(Modifier.height(dimens.sm))
        Text(text = pending.draft.contactName, style = typography.titleMedium, color = colors.textPrimary)
        Text(
            text = pending.draft.phoneNumber ?: "номер из контактов",
            style = typography.monoSmall,
            color = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.xs))
        Text(text = pending.draft.goal, style = typography.bodyMedium, color = colors.textSecondary)
        pending.draft.scheduledAt?.let { at ->
            Spacer(Modifier.height(dimens.xs))
            Text(
                text = "Время: ${Formatters.formatDateTime(at)}",
                style = typography.monoMicro,
                color = colors.textMuted,
            )
        }
        Spacer(Modifier.height(dimens.md))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyButton(
                text = "Подтвердить",
                onClick = onConfirm,
                accent = colors.neonMint,
                filled = true,
                glyph = PotsyGlyph.CHECK,
            )
            PotsyButton(text = "Отмена", onClick = onCancel, accent = colors.neonPulseMagenta)
        }
    }
}

@Composable
private fun ArtifactView(card: ArtifactCard, onWikiLink: (String) -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val typeLabel =
        when (card.type) {
            com.potslab.potsy.core.model.ArtifactType.COMPARISON_TABLE -> "ТАБЛИЦА"
            com.potslab.potsy.core.model.ArtifactType.PLAN -> "ПЛАН"
            com.potslab.potsy.core.model.ArtifactType.DOCUMENT -> "ДОКУМЕНТ"
            com.potslab.potsy.core.model.ArtifactType.HTML -> "HTML"
            com.potslab.potsy.core.model.ArtifactType.MARKDOWN -> "MARKDOWN"
            com.potslab.potsy.core.model.ArtifactType.QUOTE_CARD -> "ЦИТАТА"
        }
    val table = parseMarkdownTable(card.markdown)
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonViolet, colors.neonCyan.copy(alpha = 0.4f)),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyBadge(text = typeLabel, color = colors.neonViolet)
            Text(
                text = card.title,
                style = typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
        }
        if (card.subtitle.isNotBlank()) {
            Text(text = card.subtitle, style = typography.monoMicro, color = colors.textSecondary)
        }
        Spacer(Modifier.height(dimens.sm))
        if (table.isNotEmpty()) {
            MarkdownTable(table)
            Spacer(Modifier.height(dimens.sm))
        }
        val prose = if (table.isNotEmpty()) card.markdown.lines().filterNot { it.trim().startsWith("|") }.joinToString("\n").trim() else card.markdown
        if (prose.isNotBlank()) {
            MarkdownLite(markdown = prose, onWikiLinkClick = onWikiLink)
        }
    }
}

@Composable
private fun MarkdownTable(rows: List<List<String>>) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(shapes.sm)
                .border(dimens.borderThin, colors.glassStroke, shapes.sm)
                .padding(dimens.sm),
        verticalArrangement = Arrangement.spacedBy(dimens.xs),
    ) {
        rows.forEachIndexed { index, cells ->
            val header = index == 0
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                cells.forEach { cell ->
                    Text(
                        text = cell,
                        style = typography.monoMicro,
                        color = if (header) colors.neonCyan else colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (header) {
                Box(Modifier.fillMaxWidth().height(dimens.borderThin).background(colors.glassStroke))
            }
        }
    }
}

private fun parseMarkdownTable(markdown: String): List<List<String>> {
    val lines = markdown.lines().map { it.trim() }.filter { it.startsWith("|") && it.endsWith("|") }
    if (lines.size < 2) return emptyList()
    return lines
        .map { line -> line.trim('|').split("|").map { it.trim() } }
        .filterNot { cells -> cells.isNotEmpty() && cells.all { cell -> cell.isNotEmpty() && cell.all { it == '-' || it == ':' || it == ' ' } } }
        .filter { it.isNotEmpty() }
}

/** Короткая подпись источника ответа для баблов (используется в тестах и UI). */
internal fun agentSourceLabel(source: AgentSource?): String =
    if (source == AgentSource.CLOUD) "CLOUD • OpenAI" else "LOCAL • LiteRT"
