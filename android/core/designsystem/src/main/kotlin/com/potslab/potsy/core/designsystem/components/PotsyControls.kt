package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.FlowRowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography

/**
 * Базовые интерактивные контролы приложения на токенах дизайн-системы
 * (docs/02 §2, §5): кнопка-пилюля с неоновой гранью, чип-фильтр, тумблер,
 * текстовое поле, слайдер, прогресс-бар и строки опций. Используются
 * feature-экранами, чтобы не дублировать вёрстку и не хардкодить цвета/размеры.
 */

@Composable
fun PotsyButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    filled: Boolean = false,
    enabled: Boolean = true,
    glyph: PotsyGlyph? = null,
    contentDescription: String? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current
    val accentColor = accent ?: colors.neonCyan
    val edge = if (enabled) accentColor else colors.textMuted
    val labelColor = if (enabled) (if (filled) accentColor else colors.textPrimary) else colors.textMuted
    // Вращающаяся обводка — только на время нажатия/фокуса: постоянно живой
    // withFrameNanos-цикл на каждой кнопке экрана перегружает RenderThread (docs/02 §4, §7).
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val focused by interaction.collectIsFocusedAsState()
    val reactive = enabled && (pressed || focused)
    NeonReactiveBorder(
        modifier =
            modifier
                .heightIn(min = dimens.touchTarget)
                .semantics { if (contentDescription != null) this.contentDescription = contentDescription }
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = contentDescription ?: text,
                    onClick = onClick,
                ),
        shape = shapes.pill,
        colors = listOf(edge, edge.copy(alpha = 0.6f)),
        active = reactive,
        inactiveColor = edge.copy(alpha = 0.6f),
        borderWidth = dimens.borderThin,
        glow = filled && reactive,
    ) {
        Row(
            modifier =
                Modifier
                    .clip(shapes.pill)
                    .background(if (filled) accentColor.copy(alpha = 0.18f) else colors.glassElevated.copy(alpha = 0.55f))
                    .padding(horizontal = dimens.lg, vertical = dimens.sm),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dimens.sm, Alignment.CenterHorizontally),
        ) {
            if (glyph != null) {
                PotsyGlyphIcon(glyph = glyph, color = labelColor, modifier = Modifier.size(16.dp))
            }
            Text(
                text = text,
                style = typography.labelLarge,
                color = labelColor,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Ряд кнопок/контролов с переносом на следующую строку: на узких экранах
 * подписи не сжимаются в вертикальные капсулы, а вторая строка остаётся видна.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PotsyWrapRow(
    modifier: Modifier = Modifier,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.spacedBy(8.dp),
    content: @Composable FlowRowScope.() -> Unit,
) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = horizontalArrangement,
        verticalArrangement = verticalArrangement,
        content = content,
    )
}

@Composable
fun PotsyChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    enabled: Boolean = true,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current
    val accentColor = accent ?: colors.neonCyan
    val edge = if (selected) accentColor else colors.glassStroke
    Box(
        modifier =
            modifier
                .heightIn(min = dimens.touchTarget)
                .clip(shapes.pill)
                .clickable(enabled = enabled, role = Role.Button, onClickLabel = text, onClick = onClick)
                .semantics { if (selected) contentDescription = "$text · выбрано" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .clip(shapes.pill)
                    .background(if (selected) accentColor.copy(alpha = 0.16f) else colors.glassElevated.copy(alpha = 0.45f))
                    .border(dimens.borderThin, edge, shapes.pill)
                    .padding(horizontal = dimens.md, vertical = 7.dp),
        ) {
            Text(
                text = text,
                style = typography.labelLarge,
                color = if (selected) accentColor else colors.textSecondary,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun PotsyBadge(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    Box(
        modifier =
            modifier
                .clip(shapes.pill)
                .background(color.copy(alpha = 0.14f))
                .border(1.dp, color.copy(alpha = 0.45f), shapes.pill)
                .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(text = text, style = typography.monoMicro, color = color, maxLines = 1)
    }
}

@Composable
fun PotsyToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    contentDescription: String? = null,
) {
    val colors = LocalPotsyColors.current
    val shapes = LocalPotsyShapes.current
    val dimens = LocalPotsyDimens.current
    val accentColor = accent ?: colors.neonCyan
    Box(
        modifier =
            modifier
                .heightIn(min = dimens.touchTarget)
                .width(56.dp)
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .semantics { if (contentDescription != null) this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier =
                Modifier
                    .width(44.dp)
                    .height(24.dp)
                    .clip(shapes.pill)
                    .background(if (checked) accentColor.copy(alpha = 0.22f) else colors.glassElevated.copy(alpha = 0.7f))
                    .border(1.dp, if (checked) accentColor else colors.glassStroke, shapes.pill)
                    .padding(3.dp),
            contentAlignment = if (checked) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                modifier =
                    Modifier
                        .size(18.dp)
                        .clip(shapes.circle)
                        .background(if (checked) accentColor else colors.textMuted)
            )
        }
    }
}

@Composable
fun PotsySwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accent: Color? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(dimens.md),
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = typography.bodyMedium, color = colors.textPrimary)
            if (subtitle != null) {
                Text(text = subtitle, style = typography.monoMicro, color = colors.textSecondary)
            }
        }
        PotsyToggle(
            checked = checked,
            onCheckedChange = onCheckedChange,
            accent = accent,
            contentDescription = title,
        )
    }
}

@Composable
fun PotsyTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    label: String? = null,
    accent: Color? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    enabled: Boolean = true,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current
    val accentColor = accent ?: colors.neonCyan
    var focused by remember { mutableStateOf(false) }
    Column(modifier) {
        if (label != null) {
            Text(text = label, style = typography.monoMicro, color = colors.textSecondary)
            Spacer(Modifier.height(4.dp))
        }
        NeonReactiveBorder(
            modifier = Modifier.fillMaxWidth(),
            shape = shapes.md,
            colors = listOf(accentColor, colors.neonViolet),
            active = focused && enabled,
            borderWidth = dimens.borderThin,
            glow = false,
        ) {
            Box(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(shapes.md)
                        .background(colors.glassElevated.copy(alpha = 0.55f))
                        .then(if (singleLine) Modifier.heightIn(min = dimens.touchTarget) else Modifier)
                        .padding(horizontal = dimens.md, vertical = if (singleLine) 10.dp else dimens.md),
                contentAlignment = if (singleLine) Alignment.CenterStart else Alignment.TopStart,
            ) {
                BasicTextField(
                    value = value,
                    onValueChange = if (enabled) onValueChange else { _ -> },
                    singleLine = singleLine,
                    minLines = if (singleLine) 1 else minLines,
                    enabled = enabled,
                    textStyle = typography.bodyMedium.copy(color = if (enabled) colors.textPrimary else colors.textMuted),
                    cursorBrush = SolidColor(accentColor),
                    modifier = Modifier.fillMaxWidth().onFocusChanged { focused = it.isFocused },
                    decorationBox = { inner ->
                        Box {
                            if (value.isEmpty() && placeholder.isNotEmpty()) {
                                Text(text = placeholder, style = typography.bodyMedium, color = colors.textMuted)
                            }
                            inner()
                        }
                    },
                )
            }
        }
    }
}

@Composable
fun PotsySliderRow(
    label: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    range: ClosedFloatingPointRange<Float> = 0f..1f,
    valueLabel: String = "",
    accent: Color? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val accentColor = accent ?: colors.neonCyan
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, style = typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
            if (valueLabel.isNotEmpty()) {
                Text(text = valueLabel, style = typography.monoSmall, color = accentColor)
            }
        }
        Slider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors =
                SliderDefaults.colors(
                    thumbColor = accentColor,
                    activeTrackColor = accentColor,
                    inactiveTrackColor = colors.textMuted.copy(alpha = 0.35f),
                ),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
fun PotsyProgress(
    progress: Float,
    modifier: Modifier = Modifier,
    accent: Color? = null,
    height: Dp = 6.dp,
) {
    val colors = LocalPotsyColors.current
    val shapes = LocalPotsyShapes.current
    val accentColor = accent ?: colors.neonCyan
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(height)
                .clip(shapes.pill)
                .background(colors.textMuted.copy(alpha = 0.25f))
    ) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth(progress.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .clip(shapes.pill)
                    .background(accentColor)
        )
    }
}

@Composable
fun PotsyOptionRow(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, option ->
            PotsyChip(
                text = option,
                selected = index == selectedIndex,
                onClick = { onSelect(index) },
                accent = accent,
            )
        }
    }
}

@Composable
fun PotsySectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    accent: Color? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val accentColor = accent ?: colors.neonCyan
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                modifier =
                    Modifier
                        .size(8.dp)
                        .clip(shapes.circle)
                        .background(accentColor)
            )
            Text(text = title, style = typography.titleMedium, color = colors.textPrimary)
        }
        if (subtitle != null) {
            Text(text = subtitle, style = typography.monoMicro, color = colors.textSecondary)
        }
    }
}

/** Полупрозрачный разделитель секций без сторонних зависимостей. */
@Composable
fun PotsyDivider(modifier: Modifier = Modifier) {
    val colors = LocalPotsyColors.current
    Box(
        modifier =
            modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(colors.glassStroke)
    )
}

/** Небольшая метка-строка «ключ — значение» для карточек настроек и метрик. */
@Composable
fun PotsyMetaLine(
    key: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = key,
            style = typography.monoMicro,
            color = colors.textMuted,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = typography.monoSmall,
            color = valueColor ?: colors.textSecondary,
        )
    }
}

/** Скруглённая плашка-контейнер для сегментированных переключателей и мини-таблиц. */
@Composable
fun PotsyPanel(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalPotsyColors.current
    val shapes = LocalPotsyShapes.current
    Box(
        modifier =
            modifier
                .clip(shapes.sm)
                .background(colors.glassElevated.copy(alpha = 0.45f))
                .border(1.dp, colors.glassStroke, shapes.sm)
                .padding(4.dp),
    ) {
        content()
    }
}
