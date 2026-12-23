package com.potslab.potsy.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes

/**
 * Стеклянная карточка (docs/02 §2.3): радиус 24dp, padding 16dp, полупрозрачный
 * градиент GlassElevated (alpha 0.58–0.72), градиентная грань 1dp и мягкое
 * свечение через [NeonReactiveBorder]. Blur/refraction-слой на Android 12+
 * реализован свечением/полупрозрачностью без фактического blur контента.
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = LocalPotsyShapes.current.lg,
    borderColors: List<Color> = LocalPotsyColors.current.gradientAgent,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalPotsyColors.current
    val glass =
        Brush.linearGradient(
            colors =
                listOf(
                    colors.glassElevated.copy(alpha = 0.72f),
                    colors.glassElevated.copy(alpha = 0.58f),
                ),
        )
    val clickModifier =
        if (onClick != null) {
            Modifier.clickable(onClick = onClick)
        } else {
            Modifier
        }
    NeonReactiveBorder(
        modifier = modifier,
        shape = shape,
        colors = borderColors,
        active = active,
        borderWidth = 1.dp,
    ) {
        // Подложка — отдельный matchParentSize-слой: заполняет всю площадь внутри обводки
        // независимо от ширины контента (справа не остаётся «шва»), а wrap-content баблы
        // по-прежнему обжимаются по контенту (matchParentSize не влияет на замер родителя).
        Box(
            modifier =
                Modifier.matchParentSize()
                    .clip(shape)
                    .background(glass)
        )
        Box(
            modifier =
                Modifier.clip(shape)
                    .then(clickModifier)
                    .padding(contentPadding)
        ) {
            Column(content = content)
        }
    }
}
