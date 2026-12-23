package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin
import kotlinx.coroutines.isActive

/**
 * Реактивная неоновая обводка 1–1.5dp (docs/02 §4): градиент Cyan→Violet,
 * вращающийся вокруг элемента, либо следующий за точкой касания [pointer],
 * с мягким внешним свечением. При `active = false` — статичная грань
 * [inactiveColor] (по умолчанию приглушённый `colors.last()`), при
 * Reduced Motion — статичный градиент.
 *
 * Вращение — только для действительно активных элементов (фокус ввода, активная
 * карточка, PTT, нажатая кнопка): каждая активная обводка держит кадровый цикл
 * `withFrameNanos`, поэтому `active = true` на всех кнопках экрана недопустим.
 */
@Composable
fun NeonReactiveBorder(
    modifier: Modifier = Modifier,
    shape: Shape = LocalPotsyShapes.current.lg,
    colors: List<Color> = LocalPotsyColors.current.gradientAgent,
    active: Boolean = true,
    pointer: Offset? = null,
    borderWidth: Dp = 1.2.dp,
    glow: Boolean = true,
    inactiveColor: Color? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val reduced = LocalReducedMotion.current
    val fallbackColors = LocalPotsyColors.current
    val palette = if (colors.isEmpty()) listOf(fallbackColors.neonCyan, fallbackColors.neonViolet) else colors

    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active, reduced, pointer) {
        if (!active || reduced || pointer != null) return@LaunchedEffect
        var last = 0L
        while (isActive) {
            withFrameNanos { now ->
                if (last != 0L) {
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    angle = (angle + dt * 95f) % 360f
                }
                last = now
            }
        }
    }

    Box(
        modifier =
            modifier.drawWithContent {
                drawContent()
                val outline = shape.createOutline(size, layoutDirection, this)
                val strokePx = borderWidth.toPx()
                if (!active) {
                    drawOutline(outline, inactiveColor ?: palette.last().copy(alpha = 0.22f), style = Stroke(strokePx))
                    return@drawWithContent
                }
                val touch = pointer
                val focus =
                    if (touch != null) {
                        Offset(
                            touch.x.coerceIn(0f, size.width),
                            touch.y.coerceIn(0f, size.height),
                        )
                    } else {
                        Offset(size.width * 0.5f, size.height * 0.5f)
                    }
                val radius = max(size.width, size.height) * 0.75f
                val rad = Math.toRadians((if (touch != null) -45.0 else angle).toDouble())
                val dx = cos(rad).toFloat() * radius
                val dy = sin(rad).toFloat() * radius
                val brush =
                    Brush.linearGradient(
                        colors = palette,
                        start = Offset(focus.x - dx, focus.y - dy),
                        end = Offset(focus.x + dx, focus.y + dy),
                    )
                if (glow) {
                    drawOutline(outline, brush, alpha = 0.22f, style = Stroke(strokePx * 4f))
                    drawOutline(outline, brush, alpha = 0.45f, style = Stroke(strokePx * 2f))
                }
                drawOutline(outline, brush, alpha = 1f, style = Stroke(strokePx))
                if (touch != null) {
                    val spotR = 44.dp.toPx()
                    drawCircle(
                        brush =
                            Brush.radialGradient(
                                colors = listOf(palette.first().copy(alpha = 0.35f), Color.Transparent),
                                center = focus,
                                radius = spotR,
                            ),
                        radius = spotR,
                        center = focus,
                    )
                }
            },
        propagateMinConstraints = true,
        content = content,
    )
}
