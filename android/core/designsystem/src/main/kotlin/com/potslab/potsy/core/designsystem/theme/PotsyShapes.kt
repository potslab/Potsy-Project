package com.potslab.potsy.core.designsystem.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp

/** Радиусы docs/02 §2.3: sm=12, md=18, lg=24, pill=999. */
@Immutable
data class PotsyShapes(
    val sm: Shape = RoundedCornerShape(12.dp),
    val md: Shape = RoundedCornerShape(18.dp),
    val lg: Shape = RoundedCornerShape(24.dp),
    val pill: Shape = RoundedCornerShape(999.dp),
    val circle: Shape = CircleShape,
)

val LocalPotsyShapes = staticCompositionLocalOf { PotsyShapes() }
