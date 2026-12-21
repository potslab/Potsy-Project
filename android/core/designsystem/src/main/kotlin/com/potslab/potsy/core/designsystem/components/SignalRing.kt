package com.potslab.potsy.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion
import kotlin.math.min

/**
 * Кольцо статуса связи/записи/звонка (docs/02 §5): дуга прогресса с неоновым
 * свечением, пульсирующие волны при `pulsing` (звонок/запись) и слот контента
 * в центре. При Reduced Motion пульсация отключена.
 */
@Composable
fun SignalRing(
    progress: Float = 1f,
    modifier: Modifier = Modifier,
    color: Color? = null,
    trackColor: Color? = null,
    strokeWidth: Dp = 2.5.dp,
    pulsing: Boolean = false,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val colors = LocalPotsyColors.current
    val reduced = LocalReducedMotion.current
    val ringColor = color ?: colors.neonCyan
    val track = trackColor ?: colors.glassStroke
    val transition = rememberInfiniteTransition(label = "signalRing")
    val pulse by
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec =
                infiniteRepeatable(
                    animation = tween(durationMillis = 1600, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
            label = "signalPulse",
        )

    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@Canvas
            val strokePx = strokeWidth.toPx()
            val radius = (min(w, h) - strokePx) * 0.5f
            val center = androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.5f)

            drawCircle(color = track, radius = radius, center = center, style = Stroke(strokePx))

            val sweep = 360f * progress.coerceIn(0f, 1f)
            if (sweep > 0f) {
                drawArc(
                    brush =
                        Brush.sweepGradient(
                            colors = listOf(ringColor.copy(alpha = 0.35f), ringColor, colors.neonViolet),
                            center = center,
                        ),
                    startAngle = -90f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = androidx.compose.ui.geometry.Offset(center.x - radius, center.y - radius),
                    size = androidx.compose.ui.geometry.Size(radius * 2f, radius * 2f),
                    style = Stroke(width = strokePx, cap = StrokeCap.Round),
                )
            }

            if (pulsing && !reduced) {
                val waveRadius = radius * (1f + 0.30f * pulse)
                drawCircle(
                    color = ringColor.copy(alpha = 0.45f * (1f - pulse)),
                    radius = waveRadius,
                    center = center,
                    style = Stroke(strokePx * 0.8f),
                )
            }
        }
        content()
    }
}
