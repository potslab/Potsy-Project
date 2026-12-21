package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.model.PotsySpace
import kotlin.math.min

/** Собственный набор глифов (без сторонних icon-библиотек), рисуется на Canvas. */
enum class PotsyGlyph {
    PULSE,
    CORE,
    STICKERS,
    VAULT,
    LINK,
    SETTINGS,
    MIC,
    STOP,
    CHEVRON_UP,
    CHEVRON_DOWN,
    EXPAND,
    SEARCH,
    RECORD,
    PHONE,
    CHECK,
}

fun PotsySpace.glyph(): PotsyGlyph =
    when (this) {
        PotsySpace.PULSE -> PotsyGlyph.PULSE
        PotsySpace.CORE -> PotsyGlyph.CORE
        PotsySpace.STICKERS -> PotsyGlyph.STICKERS
        PotsySpace.VAULT -> PotsyGlyph.VAULT
        PotsySpace.LINK -> PotsyGlyph.LINK
    }

@Composable
fun PotsyGlyphIcon(
    glyph: PotsyGlyph,
    color: Color,
    modifier: Modifier = Modifier.size(20.dp),
    contentDescription: String? = null,
) {
    val semanticsModifier =
        if (contentDescription != null) {
            modifier.semantics { this.contentDescription = contentDescription }
        } else {
            modifier
        }
    Canvas(semanticsModifier) {
        drawGlyph(glyph, color)
    }
}

private fun DrawScope.drawGlyph(glyph: PotsyGlyph, color: Color) {
    val s = min(size.width, size.height)
    if (s <= 0f) return
    val cx = size.width * 0.5f
    val cy = size.height * 0.5f
    val stroke = Stroke(width = s * 0.075f, cap = StrokeCap.Round, join = StrokeJoin.Round)

    fun p(x: Float, y: Float) = Offset(cx + (x - 0.5f) * s, cy + (y - 0.5f) * s)

    when (glyph) {
        PotsyGlyph.PULSE -> {
            val path =
                Path().apply {
                    moveTo(p(0.08f, 0.54f).x, p(0.08f, 0.54f).y)
                    lineTo(p(0.30f, 0.54f).x, p(0.30f, 0.54f).y)
                    lineTo(p(0.42f, 0.28f).x, p(0.42f, 0.28f).y)
                    lineTo(p(0.56f, 0.76f).x, p(0.56f, 0.76f).y)
                    lineTo(p(0.68f, 0.50f).x, p(0.68f, 0.50f).y)
                    lineTo(p(0.92f, 0.50f).x, p(0.92f, 0.50f).y)
                }
            drawPath(path, color, style = stroke)
        }
        PotsyGlyph.CORE -> {
            drawCircle(color, radius = s * 0.30f, center = Offset(cx, cy), style = stroke)
            drawCircle(color, radius = s * 0.11f, center = Offset(cx, cy))
            drawCircle(color, radius = s * 0.055f, center = p(0.5f + 0.30f * 0.72f, 0.5f - 0.30f * 0.70f))
        }
        PotsyGlyph.STICKERS -> {
            drawRoundRect(
                color = color,
                topLeft = p(0.16f, 0.20f),
                size = Size(s * 0.68f, s * 0.62f),
                cornerRadius = CornerRadius(s * 0.12f),
                style = stroke,
            )
            drawLine(color, p(0.58f, 0.20f), p(0.84f, 0.44f), strokeWidth = s * 0.075f, cap = StrokeCap.Round)
            drawCircle(color, radius = s * 0.06f, center = p(0.36f, 0.42f))
        }
        PotsyGlyph.VAULT -> {
            val nodes = listOf(p(0.26f, 0.26f), p(0.74f, 0.26f), p(0.26f, 0.74f), p(0.74f, 0.74f))
            drawLine(color.copy(alpha = 0.6f), nodes[0], nodes[3], strokeWidth = s * 0.05f)
            drawLine(color.copy(alpha = 0.6f), nodes[1], nodes[2], strokeWidth = s * 0.05f)
            for (node in nodes) drawCircle(color, radius = s * 0.10f, center = node)
        }
        PotsyGlyph.LINK -> {
            drawCircle(color, radius = s * 0.20f, center = p(0.36f, 0.5f), style = stroke)
            drawCircle(color, radius = s * 0.20f, center = p(0.64f, 0.5f), style = stroke)
            drawLine(color, p(0.36f, 0.5f), p(0.64f, 0.5f), strokeWidth = s * 0.075f, cap = StrokeCap.Round)
        }
        PotsyGlyph.SETTINGS -> {
            drawCircle(color, radius = s * 0.20f, center = Offset(cx, cy), style = stroke)
            drawCircle(color, radius = s * 0.06f, center = Offset(cx, cy))
            for (k in 0 until 8) {
                val a = k * Math.PI / 4.0
                val dx = kotlin.math.cos(a).toFloat()
                val dy = kotlin.math.sin(a).toFloat()
                drawLine(
                    color,
                    Offset(cx + dx * s * 0.27f, cy + dy * s * 0.27f),
                    Offset(cx + dx * s * 0.37f, cy + dy * s * 0.37f),
                    strokeWidth = s * 0.09f,
                    cap = StrokeCap.Round,
                )
            }
        }
        PotsyGlyph.MIC -> {
            drawRoundRect(
                color = color,
                topLeft = p(0.37f, 0.12f),
                size = Size(s * 0.26f, s * 0.44f),
                cornerRadius = CornerRadius(s * 0.13f),
            )
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = p(0.26f, 0.34f),
                size = Size(s * 0.48f, s * 0.44f),
                style = stroke,
            )
            drawLine(color, p(0.5f, 0.74f), p(0.5f, 0.88f), strokeWidth = s * 0.075f, cap = StrokeCap.Round)
            drawLine(color, p(0.34f, 0.88f), p(0.66f, 0.88f), strokeWidth = s * 0.075f, cap = StrokeCap.Round)
        }
        PotsyGlyph.STOP -> {
            drawRoundRect(
                color = color,
                topLeft = p(0.28f, 0.28f),
                size = Size(s * 0.44f, s * 0.44f),
                cornerRadius = CornerRadius(s * 0.10f),
            )
        }
        PotsyGlyph.CHEVRON_UP -> {
            val path =
                Path().apply {
                    moveTo(p(0.22f, 0.62f).x, p(0.22f, 0.62f).y)
                    lineTo(p(0.50f, 0.34f).x, p(0.50f, 0.34f).y)
                    lineTo(p(0.78f, 0.62f).x, p(0.78f, 0.62f).y)
                }
            drawPath(path, color, style = stroke)
        }
        PotsyGlyph.CHEVRON_DOWN -> {
            val path =
                Path().apply {
                    moveTo(p(0.22f, 0.38f).x, p(0.22f, 0.38f).y)
                    lineTo(p(0.50f, 0.66f).x, p(0.50f, 0.66f).y)
                    lineTo(p(0.78f, 0.38f).x, p(0.78f, 0.38f).y)
                }
            drawPath(path, color, style = stroke)
        }
        PotsyGlyph.EXPAND -> {
            drawCircle(color, radius = s * 0.085f, center = p(0.24f, 0.5f))
            drawCircle(color, radius = s * 0.085f, center = p(0.5f, 0.5f))
            drawCircle(color, radius = s * 0.085f, center = p(0.76f, 0.5f))
        }
        PotsyGlyph.SEARCH -> {
            drawCircle(color, radius = s * 0.24f, center = p(0.44f, 0.44f), style = stroke)
            drawLine(color, p(0.62f, 0.62f), p(0.82f, 0.82f), strokeWidth = s * 0.09f, cap = StrokeCap.Round)
        }
        PotsyGlyph.RECORD -> {
            drawCircle(color, radius = s * 0.24f, center = Offset(cx, cy))
            drawCircle(color, radius = s * 0.36f, center = Offset(cx, cy), style = stroke)
        }
        PotsyGlyph.PHONE -> {
            drawArc(
                color = color,
                startAngle = 200f,
                sweepAngle = 140f,
                useCenter = false,
                topLeft = p(0.18f, 0.20f),
                size = Size(s * 0.64f, s * 0.62f),
                style = stroke,
            )
            drawCircle(color, radius = s * 0.09f, center = p(0.30f, 0.70f))
            drawCircle(color, radius = s * 0.09f, center = p(0.70f, 0.70f))
        }
        PotsyGlyph.CHECK -> {
            val path =
                Path().apply {
                    moveTo(p(0.18f, 0.52f).x, p(0.18f, 0.52f).y)
                    lineTo(p(0.42f, 0.76f).x, p(0.42f, 0.76f).y)
                    lineTo(p(0.84f, 0.26f).x, p(0.84f, 0.26f).y)
                }
            drawPath(path, color, style = stroke)
        }
    }
}

/** Переиспользуемый размер глифа по умолчанию. */
val GlyphSize: Dp = 22.dp
