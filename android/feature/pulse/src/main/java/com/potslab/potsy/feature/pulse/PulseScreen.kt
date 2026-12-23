package com.potslab.potsy.feature.pulse

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.AudioWaveform
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySwitchRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.PulseFeed
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerType
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Пространство Pulse: карусель смарт-виджетов (Итоги дня, Новые стикеры, Держу слово,
 * Фраза дня), «Предлагаемые действия» со свайпами (вправо — принять, влево — отклонить,
 * тап — изменить) и хронологическая лента записей с мини-спектром, тегами, источником
 * и счётчиком стикеров.
 */
@Composable
fun PulseScreen(
    state: PulseUiState,
    onSelectWidget: (Int) -> Unit,
    onAcceptSticker: (String) -> Unit,
    onDeclineSticker: (String) -> Unit,
    onEditSticker: (String) -> Unit,
    onTogglePromise: (String) -> Unit,
    onOpenDigest: () -> Unit,
    onOpenStickers: () -> Unit,
    onOpenRecording: (String) -> Unit,
    onToggleCapture: () -> Unit = {},
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.listContentTop, bottom = DefaultPotsyDimens.screenBottomInset),
) {
    val dimens = LocalPotsyDimens.current
    val scroll = rememberScrollState()
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current

    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.space14),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = "Сегодня", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = state.digest?.date ?: "—",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
            PotsyBadge(text = "PULSE", color = colors.neonCyan)
        }

        WidgetCarousel(
            state = state,
            onSelectWidget = onSelectWidget,
            onTogglePromise = onTogglePromise,
            onOpenDigest = onOpenDigest,
            onOpenStickers = onOpenStickers,
        )

        if (state.message != null) {
            PotsyBadge(text = state.message, color = colors.neonMint)
        }

        PotsySectionHeader(
            title = "Предлагаемые действия",
            subtitle = "Свайп вправо — принять, влево — отклонить, тап — изменить",
            accent = colors.neonAmber,
        )
        if (state.pendingStickers.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(
                    text = "Все предложения разобраны. Новые появятся после обработки записей.",
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        } else {
            state.pendingStickers.take(5).forEach { sticker ->
                SwipeableActionSticker(
                    sticker = sticker,
                    onAccept = { onAcceptSticker(sticker.id) },
                    onDecline = { onDeclineSticker(sticker.id) },
                    onEdit = { onEditSticker(sticker.id) },
                )
            }
            if (state.pendingStickers.size > 5 || state.pendingCount > 5) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    PotsyButton(
                        text = "Все стикеры (${state.pendingCount})",
                        onClick = onOpenStickers,
                        accent = colors.neonAmber,
                    )
                }
            }
        }

        PotsySectionHeader(
            title = "Лента записей",
            subtitle = "${state.recordings.size} записей · источник PHONE / BT / ESP32",
            accent = colors.neonCyan,
        )
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space10)) {
            PotsyButton(
                text = if (state.captureRunning) "Стоп" else "Записать",
                onClick = onToggleCapture,
                accent = if (state.captureRunning) colors.danger else colors.neonCyan,
                filled = state.captureRunning,
            )
            val note = if (state.captureRunning) "Идёт запись · ${state.captureElapsedMs / 1000} с" else state.captureNotice
            if (note != null) {
                Text(text = note, style = typography.monoMicro, color = colors.textSecondary)
            }
        }
        state.captureError?.let { message ->
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColors = listOf(colors.danger, colors.neonAmber),
            ) {
                Text(text = message, style = typography.monoSmall, color = colors.danger)
            }
        }
        state.recordings.forEach { recording ->
            RecordingFeedCard(recording = recording, onClick = { onOpenRecording(recording.id) })
        }
    }
}

@Composable
private fun WidgetCarousel(
    state: PulseUiState,
    onSelectWidget: (Int) -> Unit,
    onTogglePromise: (String) -> Unit,
    onOpenDigest: () -> Unit,
    onOpenStickers: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val shapes = LocalPotsyShapes.current
    val pagerState = rememberPagerState(initialPage = state.widgetPage, pageCount = { PulseUiState.WIDGET_COUNT })
    LaunchedEffect(pagerState) {
        snapshotFlow { pagerState.settledPage }.distinctUntilChanged().collect { onSelectWidget(it) }
    }
    LaunchedEffect(state.widgetPage) {
        if (pagerState.currentPage != state.widgetPage) pagerState.animateScrollToPage(state.widgetPage)
    }

    Column(verticalArrangement = Arrangement.spacedBy(dimens.sm)) {
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth().height(dimens.pulsePagerHeight)) { page ->
            when (page) {
                0 -> DigestWidget(state, onOpenDigest)
                1 -> NewStickersWidget(state, onOpenStickers)
                2 -> PromisesWidget(state, onTogglePromise, onOpenDigest)
                else -> PhraseWidget(state, onOpenDigest)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            repeat(PulseUiState.WIDGET_COUNT) { index ->
                val active = index == pagerState.currentPage
                Box(
                    modifier =
                        Modifier
                            .padding(horizontal = dimens.space3)
                            .size(width = if (active) dimens.space18 else dimens.space7, height = dimens.space7)
                            .clip(shapes.pill)
                            .background(if (active) colors.neonCyan else colors.textMuted.copy(alpha = 0.5f))
                )
            }
        }
    }
}

@Composable
private fun DigestWidget(state: PulseUiState, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val digest = state.digest
    GlassCard(
        modifier = Modifier.fillMaxWidth().height(dimens.pulseWidgetHeight),
        borderColors = listOf(colors.neonCyan, colors.neonViolet),
        active = true,
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = "ИТОГИ ДНЯ", style = typography.monoMicro, color = colors.neonCyan, modifier = Modifier.weight(1f))
            PotsyBadge(text = digest?.date ?: "—", color = colors.neonCyan)
        }
        Spacer(Modifier.height(dimens.space6))
        Text(
            text = "${digest?.recordingMinutes ?: 0} мин записи",
            style = typography.headlineMedium,
            color = colors.textPrimary,
        )
        Text(
            text = "${digest?.recordingsCount ?: 0} записей · ${digest?.conversations ?: 0} разговоров · серия ${digest?.streakDays ?: 0} дн",
            style = typography.monoSmall,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(dimens.sm))
        Text(
            text = digest?.focusTomorrow?.let { "Фокус: $it" }.orEmpty(),
            style = typography.bodyMedium,
            color = colors.textSecondary,
            maxLines = 2,
        )
        Spacer(Modifier.weight(1f))
        Text(text = "Открыть итоги →", style = typography.labelLarge, color = colors.neonCyan)
    }
}

@Composable
private fun NewStickersWidget(state: PulseUiState, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth().height(dimens.pulseWidgetHeight),
        borderColors = listOf(colors.neonAmber, colors.neonPulseMagenta),
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = "НОВЫЕ СТИКЕРЫ", style = typography.monoMicro, color = colors.neonAmber, modifier = Modifier.weight(1f))
            PotsyBadge(text = "N = ${state.pendingCount}", color = colors.neonAmber)
        }
        Spacer(Modifier.height(dimens.space6))
        Text(text = "${state.pendingCount}", style = typography.displayLarge, color = colors.neonAmber)
        Column(verticalArrangement = Arrangement.spacedBy(dimens.xs)) {
            state.pendingStickers.take(2).forEach { sticker ->
                Text(
                    text = "· ${sticker.type.name}: ${sticker.title}",
                    style = typography.monoSmall,
                    color = colors.textPrimary,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.weight(1f))
        Text(text = "Разобрать стикеры →", style = typography.labelLarge, color = colors.neonAmber)
    }
}

@Composable
private fun PromisesWidget(state: PulseUiState, onTogglePromise: (String) -> Unit, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth().height(dimens.pulseWidgetHeight),
        borderColors = listOf(colors.neonMint, colors.neonCyan),
        onClick = onClick,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = "ДЕРЖУ СЛОВО", style = typography.monoMicro, color = colors.neonMint, modifier = Modifier.weight(1f))
            PotsyBadge(
                text = "${state.promises.count { !it.fulfilled }}/${state.promises.size}",
                color = colors.neonMint,
            )
        }
        state.promises.take(2).forEach { promise ->
            PotsySwitchRow(
                title = promise.text,
                subtitle = promise.contact?.let { "Контакту: $it" },
                checked = promise.fulfilled,
                onCheckedChange = { onTogglePromise(promise.id) },
                accent = colors.neonMint,
            )
        }
    }
}

@Composable
private fun PhraseWidget(state: PulseUiState, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val phrase = state.phrase
    GlassCard(
        modifier = Modifier.fillMaxWidth().height(dimens.pulseWidgetHeight),
        borderColors = listOf(colors.neonViolet, colors.neonPulseMagenta),
        onClick = onClick,
    ) {
        Text(text = "ФРАЗА ДНЯ", style = typography.monoMicro, color = colors.neonViolet)
        Spacer(Modifier.height(dimens.sm))
        Text(
            text = "«${phrase?.text ?: "…"}»",
            style = typography.titleMedium,
            color = colors.textPrimary,
            maxLines = 3,
        )
        Spacer(Modifier.height(dimens.space6))
        Text(
            text = listOfNotNull(phrase?.author, phrase?.context).joinToString(" · "),
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
        Spacer(Modifier.weight(1f))
        Text(text = "Экспортировать карточку →", style = typography.labelLarge, color = colors.neonViolet)
    }
}

@Composable
private fun SwipeableActionSticker(
    sticker: Sticker,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
    onEdit: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val density = LocalDensity.current
    val maxDrag = with(density) { dimens.swipeMaxDrag.toPx() }
    val threshold = with(density) { dimens.swipeThreshold.toPx() }
    var dragX by remember(sticker.id) { mutableFloatStateOf(0f) }
    val accent = pulseStickerAccent(sticker.type, colors)
    val positive = dragX >= 0f

    Box(Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(dimens.swipeHintHeight)
                    .clip(shapes.lg)
                    .background(
                        if (positive) colors.neonMint.copy(alpha = 0.12f) else colors.danger.copy(alpha = 0.12f)
                    )
                    .padding(horizontal = dimens.space18),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = if (positive) "→ Принять" else "",
                style = typography.monoSmall,
                color = colors.neonMint,
            )
            Text(
                text = if (positive) "" else "Отклонить ←",
                style = typography.monoSmall,
                color = colors.danger,
            )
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
                                // иначе вертикальный скролл ленты открывал бы редактор как по тапу.
                                if (!dragged && abs(totalX) > 12f && abs(totalX) > abs(totalY)) dragged = true
                                if (dragged) {
                                    change.consume()
                                    dragX = totalX.coerceIn(-maxDrag, maxDrag)
                                }
                            }
                            if (dragged) {
                                if (totalX > threshold) onAccept() else if (totalX < -threshold) onDecline()
                            } else if (abs(totalX) <= 12f && abs(totalY) <= 12f) {
                                onEdit()
                            }
                            dragX = 0f
                        }
                    },
        ) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColors = listOf(accent, accent.copy(alpha = 0.45f)),
                contentPadding = PaddingValues(dimens.space14),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                    PotsyBadge(text = sticker.type.name, color = accent)
                    Text(
                        text = "уверенность ${(sticker.confidence * 100).toInt()}%",
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                        modifier = Modifier.weight(1f),
                    )
                }
                Spacer(Modifier.height(dimens.xs))
                Text(text = sticker.title, style = typography.bodyMedium, color = colors.textPrimary)
                if (sticker.subtitle.isNotBlank()) {
                    Text(text = sticker.subtitle, style = typography.monoMicro, color = colors.textSecondary)
                }
            }
        }
    }
}

@Composable
internal fun pulseStickerAccent(type: StickerType, colors: com.potslab.potsy.core.designsystem.theme.PotsyColors): Color =
    when (type) {
        StickerType.TASK -> colors.neonCyan
        StickerType.CALENDAR_EVENT -> colors.neonAmber
        StickerType.NOTE_IDEA -> colors.neonViolet
        StickerType.CONTACT -> colors.neonMint
        StickerType.PROMISE -> colors.neonPulseMagenta
        StickerType.CALL_DRAFT -> colors.neonAmber
        StickerType.QUOTE -> colors.neonViolet
    }

@Composable
private fun RecordingFeedCard(recording: RecordingSession, onClick: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonCyan.copy(alpha = 0.55f), colors.neonViolet.copy(alpha = 0.35f)),
        onClick = onClick,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = recording.title, style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text =
                        "${Formatters.formatClock(recording.startedAt / 1000)} · " +
                            "${Formatters.formatDuration(recording.durationMs)} · ${recording.source.name}",
                    style = typography.monoMicro,
                    color = colors.neonCyan,
                )
            }
            PotsyBadge(text = recording.source.name, color = pulseSourceColor(recording.source, colors))
        }
        Spacer(Modifier.height(dimens.space6))
        Text(
            text = recording.summary,
            style = typography.bodyMedium,
            color = colors.textSecondary,
            maxLines = 2,
        )
        Spacer(Modifier.height(dimens.sm))
        AudioWaveform(
            amplitudes = recording.waveform,
            modifier = Modifier.fillMaxWidth(),
            progress = 0f,
            height = dimens.waveformMiniHeight,
            playedColor = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.sm))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            recording.tags.take(3).forEach { tag ->
                PotsyBadge(text = "#$tag", color = colors.textSecondary)
            }
            if (recording.stickerCount > 0) {
                PotsyBadge(text = "стикеров: ${recording.stickerCount}", color = colors.neonAmber)
            }
        }
    }
}

private fun pulseSourceColor(
    source: RecordingSource,
    colors: com.potslab.potsy.core.designsystem.theme.PotsyColors,
): Color =
    when (source) {
        RecordingSource.PHONE -> colors.neonCyan
        RecordingSource.BT -> colors.neonViolet
        RecordingSource.ESP32 -> colors.neonMint
    }
