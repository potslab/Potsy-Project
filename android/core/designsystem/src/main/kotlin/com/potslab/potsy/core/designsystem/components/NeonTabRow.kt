package com.potslab.potsy.core.designsystem.components

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion

/**
 * Вкладки с неоновым бегунком (docs/02 §5): Саммари/Транскрипт/Стикеры,
 * секции AI Hub. Ширина вкладки пропорциональна длине подписи, поэтому
 * 6 разделов AI Hub умещаются в одну строку без переносов; подписи всегда
 * в одну строку с ellipsis. Бегунок переезжает пружиной (fade 150 мс при
 * Reduced Motion).
 */
@Composable
fun NeonTabRow(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    accent: Color? = null,
) {
    if (tabs.isEmpty()) return
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val reduced = LocalReducedMotion.current
    val accentColor = accent ?: colors.neonCyan
    val safeIndex = selectedIndex.coerceIn(0, tabs.lastIndex)

    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Вес вкладки ≈ длина подписи + боковые отступы, чтобы короткие «LLM»
        // и «TTS» не отнимали ширину у «Эмбеддинги».
        val weights = tabs.map { maxOf(it.length, 5) + 4 }
        val totalWeight = weights.sum()
        val widths = weights.map { maxWidth * (it.toFloat() / totalWeight) }
        val starts = widths.runningFold(0.dp) { acc, w -> acc + w }.dropLast(1)
        val centers = widths.mapIndexed { index, w -> starts[index] + w / 2 }
        val spec: AnimationSpec<Dp> =
            if (reduced) tween(durationMillis = 150)
            else spring(dampingRatio = 0.78f, stiffness = 420f)
        val indicatorX by
            animateDpAsState(
                targetValue = centers[safeIndex] - widths[safeIndex] / 2,
                animationSpec = spec,
                label = "neonTabIndicatorX",
            )
        val indicatorWidth by
            animateDpAsState(
                targetValue = widths[safeIndex],
                animationSpec = spec,
                label = "neonTabIndicatorWidth",
            )

        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth()) {
                tabs.forEachIndexed { index, title ->
                    val isSelected = index == safeIndex
                    Box(
                        modifier =
                            Modifier.width(widths[index])
                                .heightIn(min = dimens.touchTarget)
                                .semantics { selected = isSelected }
                                .clickable(role = Role.Tab) { onSelect(index) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = title,
                            style = typography.labelLarge,
                            color = if (isSelected) colors.textPrimary else colors.textSecondary,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
            Box(
                modifier =
                    Modifier.offset(x = indicatorX)
                        .width(indicatorWidth)
                        .height(2.dp)
                        .background(
                            brush =
                                Brush.horizontalGradient(
                                    colors =
                                        listOf(
                                            accentColor.copy(alpha = 0f),
                                            accentColor,
                                            colors.neonViolet,
                                            accentColor.copy(alpha = 0f),
                                        ),
                                ),
                            shape = RoundedCornerShape(1.dp),
                        )
            )
        }
    }
}
