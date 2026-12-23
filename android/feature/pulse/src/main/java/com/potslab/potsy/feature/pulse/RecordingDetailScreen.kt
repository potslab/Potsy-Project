package com.potslab.potsy.feature.pulse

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.AudioWaveform
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.NeonTabRow
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.WaveformSpeakerSegment
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.PotsyColors
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.RecordingDetail
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip

/**
 * Детальный экран записи (Pulse → карточка записи): waveform-плеер с маркерами спикеров,
 * вкладки «Саммари | Транскрипт | Стикеры», диаризация с таймкодами, переименованием
 * и привязкой к контакту, кнопки «Спросить агента», «Экспорт в Obsidian»,
 * «Перетранскрибировать (RNN-T)».
 */
@Composable
fun RecordingDetailScreen(
    state: RecordingDetailUiState,
    onBack: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
    onSelectTab: (Int) -> Unit,
    onStartRename: (String) -> Unit,
    onRenameDraftChange: (String) -> Unit,
    onSaveRename: () -> Unit,
    onCancelRename: () -> Unit,
    onStartLink: (String) -> Unit,
    onCancelLink: () -> Unit,
    onLinkContact: (String, Contact) -> Unit,
    onAskAgent: () -> Unit,
    onExport: () -> Unit,
    onRetranscribe: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.xl, bottom = DefaultPotsyDimens.xl),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val scroll = rememberScrollState()
    val detail = state.detail

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.space14),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyButton(text = "← Назад", onClick = onBack, accent = colors.textSecondary)
            Column(Modifier.weight(1f)) {
                Text(
                    text = detail?.session?.title ?: "Запись",
                    style = typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                )
                if (detail != null) {
                    Text(
                        text =
                            "${Formatters.formatDate(detail.session.startedAt)} · " +
                                "${Formatters.formatDuration(detail.session.durationMs)} · " +
                                detail.session.source.name,
                        style = typography.monoMicro,
                        color = colors.neonCyan,
                    )
                }
            }
        }

        if (state.loading) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(text = "Загрузка записи…", style = typography.bodyMedium, color = colors.textSecondary)
            }
        }
        if (state.error != null) {
            GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.danger, colors.danger.copy(alpha = 0.4f))) {
                Text(text = "Ошибка: ${state.error}", style = typography.bodyMedium, color = colors.danger)
            }
        }

        if (detail != null) {
            PlayerCard(
                detail = detail,
                state = state,
                onTogglePlay = onTogglePlay,
                onSeek = onSeek,
            )

            NeonTabRow(
                tabs = RecordingDetailUiState.TABS,
                selectedIndex = state.selectedTab,
                onSelect = onSelectTab,
                modifier = Modifier.fillMaxWidth(),
            )

            when (state.selectedTab) {
                0 ->
                    SummaryTab(
                        detail = detail,
                        state = state,
                    )
                1 ->
                    TranscriptTab(
                        detail = detail,
                        state = state,
                        onSeek = onSeek,
                        onStartRename = onStartRename,
                        onRenameDraftChange = onRenameDraftChange,
                        onSaveRename = onSaveRename,
                        onCancelRename = onCancelRename,
                        onStartLink = onStartLink,
                        onCancelLink = onCancelLink,
                        onLinkContact = onLinkContact,
                    )
                else ->
                    StickersTab(
                        detail = detail,
                        state = state,
                    )
            }

            ActionCard(
                state = state,
                detail = detail,
                onAskAgent = onAskAgent,
                onExport = onExport,
                onRetranscribe = onRetranscribe,
            )
        }
    }
}

@Composable
private fun PlayerCard(
    detail: RecordingDetail,
    state: RecordingDetailUiState,
    onTogglePlay: () -> Unit,
    onSeek: (Float) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val durationMs = detail.session.durationMs.coerceAtLeast(1L)
    val segments =
        detail.segments.map { segment ->
            WaveformSpeakerSegment(
                start = (segment.startMs.toFloat() / durationMs).coerceIn(0f, 1f),
                end = (segment.endMs.toFloat() / durationMs).coerceIn(0f, 1f),
                color = speakerColor(segment.speaker.role, colors),
            )
        }
    val activeSpeaker =
        detail.segments
            .firstOrNull { state.progress * durationMs >= it.startMs && state.progress * durationMs < it.endMs }
            ?.speaker
            ?: detail.segments.lastOrNull()?.speaker

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonCyan, colors.neonViolet),
        active = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space10)) {
            PotsyButton(
                text = if (state.playing) "Пауза" else "Слушать",
                onClick = onTogglePlay,
                accent = colors.neonCyan,
                filled = true,
                glyph =
                    if (state.playing) com.potslab.potsy.core.designsystem.components.PotsyGlyph.STOP
                    else com.potslab.potsy.core.designsystem.components.PotsyGlyph.MIC,
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = activeSpeaker?.let { "Говорит: ${it.name}" } ?: "Без спикера",
                    style = typography.monoSmall,
                    color = activeSpeaker?.let { speakerColor(it.role, colors) } ?: colors.textSecondary,
                )
                Text(
                    text = "${Formatters.formatDuration((state.progress * durationMs).toLong())} / ${Formatters.formatDuration(durationMs)}",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
        }
        Spacer(Modifier.height(dimens.space10))
        AudioWaveform(
            amplitudes = detail.session.waveform,
            modifier = Modifier.fillMaxWidth(),
            progress = state.progress,
            height = dimens.detailTabHeight,
            playedColor = colors.neonCyan,
            speakerSegments = segments,
            onSeek = onSeek,
        )
        Spacer(Modifier.height(dimens.sm))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(0.0f, 0.25f, 0.5f, 0.75f, 1.0f).forEach { fraction ->
                Text(
                    text = Formatters.formatDuration((fraction * durationMs).toLong()),
                    style = typography.monoMicro,
                    color = colors.textMuted,
                    modifier = Modifier.clickable { onSeek(fraction.toFloat()) },
                )
            }
        }
    }
}

@Composable
private fun SummaryTab(detail: RecordingDetail, state: RecordingDetailUiState) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "САММАРИ", style = typography.monoMicro, color = colors.neonViolet, modifier = Modifier.weight(1f))
            PotsyBadge(text = detail.session.source.name, color = colors.neonCyan)
        }
        Spacer(Modifier.height(dimens.sm))
        Text(
            text = detail.summary.summary,
            style = typography.bodyMedium,
            color = colors.textPrimary,
        )
        if (state.summaryOverride != null) {
            Spacer(Modifier.height(dimens.space6))
            Text(text = state.summaryOverride, style = typography.monoMicro, color = colors.neonMint)
        }
        Spacer(Modifier.height(dimens.space10))
        detail.summary.bullets.forEach { bullet ->
            Row(horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                Text(text = "◆", style = typography.monoMicro, color = colors.neonCyan)
                Text(text = bullet, style = typography.bodyMedium, color = colors.textSecondary, modifier = Modifier.weight(1f))
            }
            Spacer(Modifier.height(dimens.xs))
        }
        if (detail.summary.actionItems.isNotEmpty()) {
            Spacer(Modifier.height(dimens.sm))
            Text(text = "ДЕЙСТВИЯ", style = typography.monoMicro, color = colors.neonAmber)
            Spacer(Modifier.height(dimens.xs))
            detail.summary.actionItems.forEach { item ->
                Row(horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                    Text(text = "→", style = typography.monoSmall, color = colors.neonAmber)
                    Text(text = item, style = typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(dimens.xs))
            }
        }
    }
}

@Composable
private fun TranscriptTab(
    detail: RecordingDetail,
    state: RecordingDetailUiState,
    onSeek: (Float) -> Unit,
    onStartRename: (String) -> Unit,
    onRenameDraftChange: (String) -> Unit,
    onSaveRename: () -> Unit,
    onCancelRename: () -> Unit,
    onStartLink: (String) -> Unit,
    onCancelLink: () -> Unit,
    onLinkContact: (String, Contact) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val durationMs = detail.session.durationMs.coerceAtLeast(1L)

    PotsySectionHeader(
        title = "Диаризация",
        subtitle = "Спикеры · переименование и привязка к контакту",
        accent = colors.neonMint,
    )
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan)) {
        detail.distinctSpeakers().forEach { speaker ->
            SpeakerRow(
                speaker = speaker,
                state = state,
                onStartRename = onStartRename,
                onRenameDraftChange = onRenameDraftChange,
                onSaveRename = onSaveRename,
                onCancelRename = onCancelRename,
                onStartLink = onStartLink,
                onCancelLink = onCancelLink,
                onLinkContact = onLinkContact,
            )
        }
    }

    PotsySectionHeader(
        title = "Транскрипт",
        subtitle = "Тап по таймкоду — переход по записи",
        accent = colors.neonCyan,
    )
    GlassCard(Modifier.fillMaxWidth()) {
        detail.segments.forEach { segment ->
            val accent = speakerColor(segment.speaker.role, colors)
            val active =
                state.progress * durationMs >= segment.startMs && state.progress * durationMs < segment.endMs
            Column(verticalArrangement = Arrangement.spacedBy(dimens.xs)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { onSeek((segment.startMs.toFloat() / durationMs).coerceIn(0f, 1f)) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(dimens.sm),
                ) {
                    Text(
                        text = Formatters.formatDuration(segment.startMs),
                        style = typography.monoMicro,
                        color = colors.neonCyan,
                    )
                    Text(
                        text = segment.speaker.name,
                        style = typography.monoSmall,
                        color = accent,
                        modifier = Modifier.weight(1f),
                    )
                    PotsyBadge(text = "${(segment.confidence * 100).toInt()}%", color = colors.textSecondary)
                    if (active) PotsyBadge(text = "●", color = accent)
                }
                Text(
                    text = segment.text,
                    style = typography.bodyMedium,
                    color = colors.textPrimary,
                )
            }
            Spacer(Modifier.height(dimens.space10))
        }
    }
}

@Composable
private fun SpeakerRow(
    speaker: SpeakerLabel,
    state: RecordingDetailUiState,
    onStartRename: (String) -> Unit,
    onRenameDraftChange: (String) -> Unit,
    onSaveRename: () -> Unit,
    onCancelRename: () -> Unit,
    onStartLink: (String) -> Unit,
    onCancelLink: () -> Unit,
    onLinkContact: (String, Contact) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val accent = speakerColor(speaker.role, colors)
    val linkedContactId = state.linkedContacts[speaker.name]
    Column(verticalArrangement = Arrangement.spacedBy(dimens.space6), modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyBadge(text = speaker.role.label, color = accent)
            Text(
                text = speaker.name,
                style = typography.bodyMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (linkedContactId != null) {
                PotsyBadge(text = "контакт ✓", color = colors.neonMint)
            }
        }
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyChip(
                text = "✎ Имя",
                selected = state.renamingSpeaker == speaker.name,
                onClick = { if (state.renamingSpeaker == speaker.name) onCancelRename() else onStartRename(speaker.name) },
                accent = accent,
            )
            PotsyChip(
                text = "⇄ Контакт",
                selected = state.linkingSpeaker == speaker.name,
                onClick = { if (state.linkingSpeaker == speaker.name) onCancelLink() else onStartLink(speaker.name) },
                accent = colors.neonMint,
            )
        }
        if (state.renamingSpeaker == speaker.name) {
            PotsyTextField(
                value = state.renameDraft,
                onValueChange = onRenameDraftChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = "Имя спикера",
            )
            PotsyWrapRow {
                PotsyButton(text = "Сохранить", onClick = onSaveRename, accent = colors.neonMint, filled = true)
                PotsyButton(text = "Отмена", onClick = onCancelRename, accent = colors.textSecondary)
            }
        }
        if (state.linkingSpeaker == speaker.name) {
            if (state.contacts.isEmpty()) {
                Text(
                    text = "Нет контактов для привязки — добавьте контакт в приложении",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            } else {
                PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    state.contacts.take(5).forEach { contact ->
                        PotsyChip(
                            text = contact.name,
                            selected = false,
                            onClick = { onLinkContact(speaker.name, contact) },
                            accent = colors.neonMint,
                        )
                    }
                }
            }
        }
    }
    Spacer(Modifier.height(dimens.space6))
}

@Composable
private fun StickersTab(detail: RecordingDetail, state: RecordingDetailUiState) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    if (detail.stickers.isEmpty()) {
        GlassCard(Modifier.fillMaxWidth()) {
            Text(
                text = "В этой записи стикеры не извлечены. Нажмите «Перетранскрибировать», чтобы обновить извлечение.",
                style = typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
        return
    }
    detail.stickers.forEach { sticker ->
        val accent = pulseStickerAccent(sticker.type, colors)
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(accent, accent.copy(alpha = 0.4f)),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                PotsyBadge(text = sticker.type.name, color = accent)
                Text(
                    text = "уверенность ${(sticker.confidence * 100).toInt()}%",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                    modifier = Modifier.weight(1f),
                )
                PotsyBadge(
                    text = sticker.status.name,
                    color =
                        when (sticker.status.name) {
                            "ACCEPTED" -> colors.neonMint
                            "REJECTED" -> colors.danger
                            else -> colors.neonAmber
                        },
                )
            }
            Spacer(Modifier.height(dimens.xs))
            Text(text = sticker.title, style = typography.bodyMedium, color = colors.textPrimary)
            if (sticker.subtitle.isNotBlank()) {
                Text(text = sticker.subtitle, style = typography.monoMicro, color = colors.textSecondary)
            }
        }
    }
    if (state.message != null && state.retranscribed) {
        Text(text = state.message, style = typography.monoMicro, color = colors.neonMint)
    }
}

@Composable
private fun ActionCard(
    state: RecordingDetailUiState,
    detail: RecordingDetail,
    onAskAgent: () -> Unit,
    onExport: () -> Unit,
    onRetranscribe: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonPulseMagenta, colors.neonCyan),
    ) {
        Text(text = "ДЕЙСТВИЯ С ЗАПИСЬЮ", style = typography.monoMicro, color = colors.neonPulseMagenta)
        Spacer(Modifier.height(dimens.sm))
        PotsyButton(
            text = "Спросить агента об этой встрече",
            onClick = onAskAgent,
            accent = colors.neonPulseMagenta,
            filled = true,
        )
        Spacer(Modifier.height(dimens.sm))
        PotsyButton(
            text = "Экспорт в Obsidian",
            onClick = onExport,
            accent = colors.neonViolet,
            filled = state.exported,
            glyph = if (state.exported) com.potslab.potsy.core.designsystem.components.PotsyGlyph.CHECK else null,
        )
        Spacer(Modifier.height(dimens.sm))
        PotsyButton(
            text =
                when {
                    state.retranscribing -> state.retranscribeStage ?: "Перетранскрибация…"
                    state.retranscribed -> "Перетранскрибировано (RNN-T)"
                    else -> "Перетранскрибировать (RNN-T)"
                },
            onClick = onRetranscribe,
            accent = colors.neonAmber,
            enabled = !state.retranscribing,
            filled = !state.retranscribed,
        )
        if (state.retranscribing) {
            Spacer(Modifier.height(dimens.space6))
            Text(
                text = "GigaAM-v4 RNN-T (int8) · локально · ${detail.segments.size} сегментов",
                style = typography.monoMicro,
                color = colors.neonAmber,
            )
        }
        if (state.message != null && !state.retranscribed) {
            Spacer(Modifier.height(dimens.space6))
            Text(text = state.message, style = typography.monoMicro, color = colors.neonMint)
        }
    }
}

internal fun speakerColor(role: SpeakerRole, colors: PotsyColors): Color =
    when (role) {
        SpeakerRole.USER -> colors.neonCyan
        SpeakerRole.CONTACT -> colors.neonMint
        SpeakerRole.OTHER -> colors.neonViolet
    }
