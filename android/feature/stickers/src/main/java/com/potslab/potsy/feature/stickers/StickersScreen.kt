package com.potslab.potsy.feature.stickers

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.NeonTabRow
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.PotsyColors
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import kotlin.math.abs

/**
 * Пространство Stickers: 7 типов стикеров (`TASK, CALENDAR_EVENT, NOTE_IDEA, CONTACT,
 * PROMISE, CALL_DRAFT, QUOTE`) с цветом по типу, confidence, фильтрами и вкладками
 * статусов. Свайп вправо — принять, влево — отклонить, тап — изменить; в редакторе
 * доступны «Принять», «Изменить», «Отклонить» и архив.
 */
@Composable
fun StickersScreen(
    state: StickersUiState,
    onSelectStatusTab: (Int) -> Unit,
    onSelectType: (StickerType?) -> Unit,
    onAccept: (String) -> Unit,
    onDecline: (String) -> Unit,
    onArchive: (String) -> Unit,
    onRestore: (String) -> Unit,
    onOpenEdit: (String) -> Unit,
    onEditTitleChange: (String) -> Unit,
    onEditSubtitleChange: (String) -> Unit,
    onSaveEdit: () -> Unit,
    onCloseEdit: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.listContentTop, bottom = DefaultPotsyDimens.screenBottomInset),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val scroll = rememberScrollState()
    val tabIndex = StickersUiState.STATUS_ORDER.indexOf(state.statusFilter).coerceAtLeast(0)

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = "Стикеры", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Новые: ${state.counts[StickerStatus.PENDING] ?: 0} · принято: ${state.counts[StickerStatus.ACCEPTED] ?: 0} · архив: ${state.counts[StickerStatus.ARCHIVED] ?: 0}",
                    style = typography.monoMicro,
                    color = colors.neonMint,
                )
            }
            PotsyBadge(text = "STICKERS", color = colors.neonMint)
        }

        NeonTabRow(
            tabs = StickersUiState.STATUS_TABS.map { tab -> "$tab (${state.counts[StickersUiState.STATUS_ORDER[StickersUiState.STATUS_TABS.indexOf(tab)]] ?: 0})" },
            selectedIndex = tabIndex,
            onSelect = onSelectStatusTab,
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonMint,
        )

        PotsyOptionRow(
            options = listOf("Все типы") + StickerType.entries.map { "${it.label} (${state.typeCounts[it] ?: 0})" },
            selectedIndex = if (state.typeFilter == null) 0 else StickerType.entries.indexOf(state.typeFilter) + 1,
            onSelect = { index -> onSelectType(if (index == 0) null else StickerType.entries[index - 1]) },
            accent = colors.neonAmber,
        )

        if (state.typeFilter != null) {
            val type = state.typeFilter
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColors = listOf(stickerAccent(type, colors), colors.glassStroke),
                contentPadding = PaddingValues(dimens.md),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                    PotsyBadge(text = type.name, color = stickerAccent(type, colors))
                    Text(
                        text = type.label + " · " + stickerTypeHint(type),
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        val editing = state.editing
        if (editing != null) {
            StickerEditorCard(
                sticker = editing,
                title = state.editTitle,
                subtitle = state.editSubtitle,
                onTitleChange = onEditTitleChange,
                onSubtitleChange = onEditSubtitleChange,
                onSave = onSaveEdit,
                onClose = onCloseEdit,
                onAccept = { onAccept(editing.id) },
                onDecline = { onDecline(editing.id) },
                onArchive = { onArchive(editing.id) },
                onRestore = { onRestore(editing.id) },
            )
        }

        if (state.message != null) {
            PotsyBadge(text = state.message, color = colors.neonMint)
        }

        PotsySectionHeader(
            title = when (state.statusFilter) {
                StickerStatus.PENDING -> "Предложения к разбору"
                StickerStatus.ACCEPTED -> "Принятые"
                StickerStatus.DECLINED -> "Отклонённые"
                StickerStatus.ARCHIVED -> "Архив"
            },
            subtitle = "Свайп вправо — принять · влево — отклонить · тап — изменить",
            accent = stickersStatusAccent(state.statusFilter, colors),
        )

        val visible = state.visible
        if (visible.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    text = "В этой категории пока пусто. Переключите фильтр или разберите новые стикеры.",
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        } else {
            visible.forEach { sticker ->
                SwipeStickerCard(
                    sticker = sticker,
                    onAccept = { onAccept(sticker.id) },
                    onDecline = { onDecline(sticker.id) },
                    onTap = { onOpenEdit(sticker.id) },
                )
            }
        }
    }
}

@Composable
private fun SwipeStickerCard(
    sticker: Sticker,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onTap: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val density = LocalDensity.current
    val maxDrag = with(density) { dimens.swipeMaxDrag.toPx() }
    val threshold = with(density) { dimens.swipeThreshold.toPx() }
    var dragX by remember(sticker.id) { mutableFloatStateOf(0f) }
    val accent = stickerAccent(sticker.type, colors)
    val positive = dragX >= 0f

    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(dimens.stickerCardHeight)
                    .clip(shapes.lg)
                    .background(if (positive) colors.neonMint.copy(alpha = 0.12f) else colors.danger.copy(alpha = 0.12f))
                    .padding(horizontal = dimens.space18),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(text = if (positive) "→ Принять" else "", style = typography.monoSmall, color = colors.neonMint)
            Text(text = if (positive) "" else "Отклонить ←", style = typography.monoSmall, color = colors.danger)
        }
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationX = dragX }
                    .pointerInput(sticker.id) {
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            var totalX = 0f
                            var totalY = 0f
                            var dragged = false
                            val pointerId = down.id
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                if (!change.pressed) break
                                val delta = change.positionChange()
                                totalX += delta.x
                                totalY += delta.y
                                // Свайп по карточке — только горизонтальный (dx заметно больше dy),
                                // иначе вертикальный скролл списка открывал бы карточку как по тапу.
                                if (!dragged && abs(totalX) > 12f && abs(totalX) > abs(totalY)) dragged = true
                                if (dragged) {
                                    change.consume()
                                    dragX = totalX.coerceIn(-maxDrag, maxDrag)
                                }
                            }
                            if (dragged) {
                                if (totalX > threshold) onAccept() else if (totalX < -threshold) onDecline()
                            } else if (abs(totalX) <= 12f && abs(totalY) <= 12f) {
                                onTap()
                            }
                            dragX = 0f
                        }
                    },
        ) {
            StickerCard(sticker = sticker, accent = accent)
        }
    }
}

@Composable
private fun StickerCard(sticker: Sticker, accent: Color) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(accent, accent.copy(alpha = 0.4f)),
    ) {
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyBadge(text = sticker.type.name, color = accent)
            Text(
                text = sticker.type.label,
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            PotsyBadge(text = "уверенность ${(sticker.confidence * 100).toInt()}%", color = accent)
            PotsyBadge(text = sticker.status.label(), color = stickersStatusAccent(sticker.status, colors))
        }
        Spacer(Modifier.height(dimens.space6))
        Text(text = sticker.title, style = typography.titleMedium, color = colors.textPrimary)
        if (sticker.subtitle.isNotBlank()) {
            Text(text = sticker.subtitle, style = typography.bodyMedium, color = colors.textSecondary)
        }
        sticker.sourceQuote?.let { quote ->
            Spacer(Modifier.height(dimens.xs))
            Text(text = "«$quote»", style = typography.monoMicro, color = colors.textMuted)
        }
    }
}

@Composable
private fun StickerEditorCard(
    sticker: Sticker,
    title: String,
    subtitle: String,
    onTitleChange: (String) -> Unit,
    onSubtitleChange: (String) -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onArchive: () -> Unit,
    onRestore: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val accent = stickerAccent(sticker.type, colors)
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(accent, colors.neonCyan),
        active = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Text(
                text = "РЕДАКТИРОВАНИЕ · ${sticker.type.label.uppercase()}",
                style = typography.monoMicro,
                color = accent,
                modifier = Modifier.weight(1f),
            )
            PotsyButton(text = "Закрыть", onClick = onClose, accent = colors.textSecondary)
        }
        Spacer(Modifier.height(dimens.sm))
        PotsyTextField(
            value = title,
            onValueChange = onTitleChange,
            label = "Заголовок",
            modifier = Modifier.fillMaxWidth(),
            accent = accent,
        )
        Spacer(Modifier.height(dimens.sm))
        PotsyTextField(
            value = subtitle,
            onValueChange = onSubtitleChange,
            label = "Подробности",
            modifier = Modifier.fillMaxWidth(),
            accent = accent,
        )
        sticker.sourceQuote?.let { quote ->
            Spacer(Modifier.height(dimens.space6))
            Text(text = "Источник: «$quote»", style = typography.monoMicro, color = colors.textMuted)
        }
        Spacer(Modifier.height(dimens.space10))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.sm), verticalArrangement = Arrangement.spacedBy(dimens.sm)) {
            if (sticker.status == StickerStatus.PENDING) {
                PotsyButton(text = "Принять", onClick = onAccept, accent = colors.neonMint, filled = true)
                PotsyButton(text = "Отклонить", onClick = onDecline, accent = colors.danger)
            } else if (sticker.status == StickerStatus.ARCHIVED) {
                PotsyButton(text = "Вернуть в новые", onClick = onRestore, accent = colors.neonCyan, filled = true)
            } else {
                PotsyButton(text = "В архив", onClick = onArchive, accent = colors.neonAmber)
            }
            PotsyButton(text = "Сохранить", onClick = onSave, accent = accent, filled = true)
        }
    }
}

internal fun stickerAccent(type: StickerType, colors: PotsyColors): Color =
    when (type) {
        StickerType.TASK -> colors.neonCyan
        StickerType.CALENDAR_EVENT -> colors.neonAmber
        StickerType.NOTE_IDEA -> colors.neonViolet
        StickerType.CONTACT -> colors.neonMint
        StickerType.PROMISE -> colors.neonPulseMagenta
        StickerType.CALL_DRAFT -> colors.neonAmber
        StickerType.QUOTE -> colors.neonViolet
    }

private fun stickersStatusAccent(status: StickerStatus, colors: PotsyColors): Color =
    when (status) {
        StickerStatus.PENDING -> colors.neonAmber
        StickerStatus.ACCEPTED -> colors.neonMint
        StickerStatus.DECLINED -> colors.danger
        StickerStatus.ARCHIVED -> colors.textSecondary
    }

private fun stickerTypeHint(type: StickerType): String =
    when (type) {
        StickerType.TASK -> "задача в список дел"
        StickerType.CALENDAR_EVENT -> "событие календаря"
        StickerType.NOTE_IDEA -> "заметка/идея в Vault"
        StickerType.CONTACT -> "новый контакт"
        StickerType.PROMISE -> "обещание с контролем срока"
        StickerType.CALL_DRAFT -> "черновик звонка"
        StickerType.QUOTE -> "цитата для карточки"
    }

internal fun StickerStatus.label(): String =
    when (this) {
        StickerStatus.PENDING -> "НОВЫЙ"
        StickerStatus.ACCEPTED -> "ПРИНЯТ"
        StickerStatus.DECLINED -> "ОТКЛОНЁН"
        StickerStatus.ARCHIVED -> "АРХИВ"
    }
