package com.potslab.potsy.feature.vault

import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.VaultDocument
import com.potslab.potsy.core.model.VaultEdge
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

/** Позиции узлов графа в координатах экрана (круговая раскладка + pan/zoom). */
internal fun graphNodePositions(
    documents: List<VaultDocument>,
    widthPx: Float,
    heightPx: Float,
    scale: Float,
    panX: Float,
    panY: Float,
): Map<String, Offset> {
    if (documents.isEmpty()) return emptyMap()
    val cx = widthPx / 2f + panX
    val cy = heightPx / 2f + panY
    val radius = min(widthPx, heightPx) * 0.34f * scale
    return documents.mapIndexed { index, doc ->
        val angle = (2.0 * PI * index / documents.size) - PI / 2.0
        val point = Offset(cx + (radius * cos(angle)).toFloat(), cy + (radius * sin(angle)).toFloat())
        doc.path to point
    }.toMap()
}

/**
 * Overlay графа связей Vault (Canvas): узлы-заметки и рёбра `[[wikilinks]]`,
 * drag — панорама, pinch/кнопки — масштаб, тап по узлу открывает заметку.
 */
@Composable
fun VaultGraphScreen(
    documents: List<VaultDocument>,
    edges: List<VaultEdge>,
    scale: Float,
    panX: Float,
    panY: Float,
    onPan: (Float, Float) -> Unit,
    onZoom: (Float) -> Unit,
    onReset: () -> Unit,
    onOpenNote: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.xl, bottom = DefaultPotsyDimens.xl),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val density = LocalDensity.current
    val nodeRadiusPx = with(density) { dimens.graphNodeRadius.toPx() }
    val titlePaint =
        remember {
            Paint().apply {
                isAntiAlias = true
                textAlign = Paint.Align.CENTER
                textSize = 26f
            }
        }
    val edgeTargets =
        remember(documents, edges) {
            val byTitle = documents.associateBy { it.title.lowercase() }
            val byName = documents.associateBy { it.path.substringAfterLast('/').removeSuffix(".md").lowercase() }
            edges.mapNotNull { edge ->
                val target = byTitle[edge.targetPath.substringAfterLast('/').removeSuffix(".md").lowercase()]
                    ?: byName[edge.targetPath.substringAfterLast('/').removeSuffix(".md").lowercase()]
                if (target != null) edge.sourcePath to target.path else null
            }
        }

    Column(
        modifier = modifier.fillMaxSize().padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyButton(text = "← Назад", onClick = onBack, accent = colors.textSecondary)
            Column(Modifier.weight(1f)) {
                Text(text = "Граф связей", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "${documents.size} заметок · ${edgeTargets.size} связей · масштаб ${(scale * 100).toInt()}%",
                    style = typography.monoMicro,
                    color = colors.neonViolet,
                )
            }
            PotsyBadge(text = "[[wikilinks]]", color = colors.neonViolet)
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth().weight(1f)) {
            val widthPx = with(density) { maxWidth.toPx() }
            val heightPx = with(density) { maxHeight.toPx() }
            val positions =
                graphNodePositions(
                    documents = documents,
                    widthPx = widthPx,
                    heightPx = heightPx,
                    scale = scale,
                    panX = panX,
                    panY = panY,
                )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(colors.glassElevated.copy(alpha = 0.35f))
                        .pointerInput(Unit) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                onPan(pan.x, pan.y)
                                if (zoom != 1f) onZoom(zoom)
                            }
                        }
                        .pointerInput(positions) {
                            detectTapGestures { tap ->
                                val hit =
                                    positions.entries
                                        .minByOrNull { (_, point) -> hypot(point.x - tap.x, point.y - tap.y) }
                                        ?.takeIf { (_, point) -> hypot(point.x - tap.x, point.y - tap.y) <= nodeRadiusPx * 2.2f }
                                if (hit != null) onOpenNote(hit.key)
                            }
                        },
            ) {
                Canvas(Modifier.fillMaxSize()) {
                    edgeTargets.forEach { (source, target) ->
                        val from = positions[source] ?: return@forEach
                        val to = positions[target] ?: return@forEach
                        drawLine(
                            color = colors.neonViolet.copy(alpha = 0.55f),
                            start = from,
                            end = to,
                            strokeWidth = 3f,
                        )
                    }
                    documents.forEach { doc ->
                        val point = positions[doc.path] ?: return@forEach
                        val accent = if (doc.links.isNotEmpty()) colors.neonCyan else colors.neonViolet
                        drawCircle(color = accent.copy(alpha = 0.22f), radius = nodeRadiusPx * 1.9f, center = point)
                        drawCircle(color = accent, radius = nodeRadiusPx, center = point)
                        drawCircle(
                            color = colors.textPrimary.copy(alpha = 0.85f),
                            radius = nodeRadiusPx,
                            center = point,
                            style = Stroke(width = 2.5f),
                        )
                        titlePaint.color = colors.textPrimary.toArgb()
                        drawContext.canvas.nativeCanvas.drawText(
                            shortNodeLabel(doc.title, 16),
                            point.x,
                            point.y + nodeRadiusPx * 2.6f,
                            titlePaint,
                        )
                    }
                }
            }
        }

        PotsyWrapRow {
            PotsyButton(text = "+ Увеличить", onClick = { onZoom(1.2f) }, accent = colors.neonCyan)
            PotsyButton(text = "− Уменьшить", onClick = { onZoom(0.8f) }, accent = colors.neonCyan)
            PotsyButton(text = "Сбросить вид", onClick = onReset, accent = colors.neonViolet, filled = true)
        }

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(colors.neonViolet, colors.neonCyan),
        ) {
            Text(
                text = "Заметки (тап — открыть):",
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            val openable = documents.take(6)
            PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                openable.forEach { doc ->
                    PotsyBadge(text = shortNodeLabel(doc.title, 16), color = colors.neonCyan)
                }
            }
            if (openable.isNotEmpty()) {
                PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    openable.take(3).forEach { doc ->
                        PotsyButton(text = "Открыть: ${shortNodeLabel(doc.title, 14)}", onClick = { onOpenNote(doc.path) }, accent = colors.neonViolet)
                    }
                }
            }
        }
    }
}

/** Короткая подпись узла графа/бейджа: режет по границе слова и ставит «…». */
internal fun shortNodeLabel(title: String, maxChars: Int = 16): String {
    val clean = title.trim()
    if (clean.length <= maxChars) return clean
    val cut = clean.take((maxChars - 1).coerceAtLeast(1))
    val atWord = cut.substringBeforeLast(' ', missingDelimiterValue = "")
    val base = if (atWord.length >= 4) atWord else cut
    return base.trimEnd(' ', ',', ':', ';', '(', '«') + "…"
}
