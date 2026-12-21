package com.potslab.potsy.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Размеры docs/02 §2.3. */
@Immutable
data class PotsyDimens(
    val xs: Dp = 4.dp,
    val sm: Dp = 8.dp,
    val md: Dp = 12.dp,
    val lg: Dp = 16.dp,
    val xl: Dp = 24.dp,
    val xxl: Dp = 32.dp,
    val radiusSm: Dp = 12.dp,
    val radiusMd: Dp = 18.dp,
    val radiusLg: Dp = 24.dp,
    val radiusPill: Dp = 999.dp,
    val cardPadding: Dp = 16.dp,
    val borderThin: Dp = 1.dp,
    val borderActive: Dp = 1.2.dp,
    val touchTarget: Dp = 48.dp,
    val maxContentWidth: Dp = 720.dp,
    val heroAvatarMax: Dp = 280.dp,
    val miniAvatar: Dp = 56.dp,
    val dockHeight: Dp = 64.dp,
)

val LocalPotsyDimens = staticCompositionLocalOf { PotsyDimens() }
