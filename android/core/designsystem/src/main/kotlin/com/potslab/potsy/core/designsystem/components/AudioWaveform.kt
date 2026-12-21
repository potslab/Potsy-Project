package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors

/** Сегмент waveform, подсвеченный цветом спикера (диаризация). */
data class WaveformSpeakerSegment(val start: Float, val end: Float, val color: Color)

/**
 * Waveform-плеер / мини-спектр (docs/02 §5): вертикальные бары по амплитудам,
 * прослушанная часть — неоном, при `onSeek != null` — тап/драг для перемотки,
 * [speakerSegments] подсвечивают реплики спикеров.
 */
@Composable
fun AudioWaveform(
    amplitudes: List<Float>,
    modifier: Modifier = Modifier,
    progress: Float = 0f,
    onSeek: ((Float) -> Unit)? = null,
    height: Dp = 64.dp,
    playedColor: Color? = null,
    idleColor: Color? = null,
    speakerSegments: List<WaveformSpeakerSegment> = emptyList(),
) {
    val colors = LocalPotsyColors.current
    val played = playedColor ?: colors.neonCyan
    val idle = idleColor ?: colors.textMuted.copy(alpha = 0.65f)
    val safeAmplitudes =
        if (amplitudes.isEmpty()) {
            List(48) { 0.2f }
        } else {
            amplitudes
        }

    val seekModifier =
        if (onSeek != null) {
            Modifier
                .pointerInput(onSeek) {
                    detectTapGestures { offset ->
                        onSeek((offset.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                    }
                }
                .pointerInput(onSeek) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        onSeek((change.position.x / size.width.coerceAtLeast(1)).coerceIn(0f, 1f))
                    }
                }
        } else {
            Modifier
        }

    Canvas(modifier.then(seekModifier).height(height)) {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@Canvas
        val count = safeAmplitudes.size
        val slot = w / count
        val barWidth = (slot * 0.55f).coerceAtLeast(1.5f)
        val midY = h * 0.5f
        val maxHalf = h * 0.45f

        for (i in 0 until count) {
            val fraction = (i + 0.5f) / count
            val amp = safeAmplitudes[i].coerceIn(0f, 1f)
            val half = (maxHalf * (0.12f + 0.88f * amp)).coerceAtLeast(barWidth * 0.5f)
            val x = (i + 0.5f) * slot
            val speaker =
                speakerSegments.firstOrNull { fraction >= it.start && fraction <= it.end }
            val color =
                when {
                    speaker != null -> speaker.color
                    fraction <= progress -> played
                    else -> idle
                }
            drawLine(
                color = color,
                start = Offset(x, midY - half),
                end = Offset(x, midY + half),
                strokeWidth = barWidth,
                cap = StrokeCap.Round,
            )
        }

        if (progress > 0f) {
            val x = progress.coerceIn(0f, 1f) * w
            drawLine(
                color = colors.textPrimary.copy(alpha = 0.55f),
                start = Offset(x, 0f),
                end = Offset(x, h),
                strokeWidth = 1.2.dp.toPx(),
            )
        }
    }
}
