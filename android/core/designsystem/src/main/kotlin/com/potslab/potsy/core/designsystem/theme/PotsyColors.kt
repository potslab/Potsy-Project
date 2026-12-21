package com.potslab.potsy.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class PotsyColors(
    val voidBlack: Color = Color(0xFF04050A),
    val obsidianSurface: Color = Color(0xFF0B0D16),
    val glassElevated: Color = Color(0xFF111424),
    val glassStroke: Color = Color(0x22FFFFFF),
    val neonCyan: Color = Color(0xFF36F5FF),
    val neonViolet: Color = Color(0xFF9D6BFF),
    val neonPulseMagenta: Color = Color(0xFFFF3F9E),
    val neonMint: Color = Color(0xFF2DFFB2),
    val neonAmber: Color = Color(0xFFFFBC42),
    val textPrimary: Color = Color(0xFFF2F6FF),
    val textSecondary: Color = Color(0xFF9AA6C2),
    val textMuted: Color = Color(0xFF5B6580),
    val danger: Color = Color(0xFFFF5A6E),
)

val LocalPotsyColors = staticCompositionLocalOf { PotsyColors() }
val LocalReducedMotion = staticCompositionLocalOf { false }
