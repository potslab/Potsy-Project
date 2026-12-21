package com.potslab.potsy.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Фон VoidBlack + мягкие неоновые пятна и тонкая сетка (docs/02 §5).
 * [spaceProgress] — смещение текущей страницы Spatial Deck в единицах страницы
 * (−1..1; больше не нужно, см. [backgroundParallax]), [accent] — акцент
 * текущего пространства. При Reduced Motion дыхание отключено.
 */
@Composable
fun PotsyBackground(
    modifier: Modifier = Modifier,
    spaceProgress: Float = 0f,
    accent: Color? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val colors = LocalPotsyColors.current
    val reduced = LocalReducedMotion.current
    val phase: Float =
        if (reduced) {
            0f
        } else {
            val transition = rememberInfiniteTransition(label = "potsyBackground")
            val value by
                transition.animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(durationMillis = 14000, easing = LinearEasing),
                            repeatMode = RepeatMode.Restart,
                        ),
                    label = "bgPhase",
                )
            value
        }
    val primary = accent ?: colors.neonCyan

    Box(modifier.background(colors.voidBlack)) {
        Canvas(Modifier.matchParentSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val drift = phase * 2f * PI.toFloat()
            val parallax = backgroundParallax(spaceProgress, w)

            // Три мягких неоновых пятна: бирюза сверху, фиолет справа, маджента снизу.
            drawBlob(
                center =
                    Offset(
                        x = w * (0.24f + 0.05f * sin(drift)) + parallax,
                        y = h * (0.18f + 0.03f * cos(drift)),
                    ),
                radius = w * 0.62f,
                color = primary,
                peakAlpha = 0.16f,
            )
            drawBlob(
                center =
                    Offset(
                        x = w * (0.88f + 0.04f * cos(drift)) + parallax * 0.6f,
                        y = h * (0.44f + 0.05f * sin(drift)),
                    ),
                radius = w * 0.55f,
                color = colors.neonViolet,
                peakAlpha = 0.13f,
            )
            drawBlob(
                center =
                    Offset(
                        x = w * (0.50f + 0.06f * sin(drift + 1.7f)) + parallax * 0.35f,
                        y = h * (0.94f + 0.03f * cos(drift + 0.6f)),
                    ),
                radius = w * 0.66f,
                color = colors.neonPulseMagenta,
                peakAlpha = 0.08f,
            )

            // Тонкая сетка.
            val step = 48.dp.toPx()
            val gridColor = colors.glassStroke.copy(alpha = 0.05f)
            var x = (parallax * 0.25f) % step
            if (x < 0f) x += step
            while (x < w) {
                drawLine(gridColor, Offset(x, 0f), Offset(x, h), strokeWidth = 1f)
                x += step
            }
            var y = 0f
            while (y < h) {
                drawLine(gridColor, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                y += step
            }
        }
        content()
    }
}

/**
 * Параллакс фона: не более ±0.3 ширины от смещения в одну страницу (docs/02 §6).
 * Без ограничения акцентное пятно уезжает за экран на дальних пространствах.
 */
internal fun backgroundParallax(spaceProgress: Float, width: Float): Float =
    -spaceProgress.coerceIn(-1f, 1f) * width * 0.3f

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBlob(
    center: Offset,
    radius: Float,
    color: Color,
    peakAlpha: Float,
) {
    if (radius <= 0f) return
    drawCircle(
        brush =
            Brush.radialGradient(
                colors = listOf(color.copy(alpha = peakAlpha), color.copy(alpha = peakAlpha * 0.35f), Color.Transparent),
                center = center,
                radius = radius,
            ),
        radius = radius,
        center = center,
    )
}
