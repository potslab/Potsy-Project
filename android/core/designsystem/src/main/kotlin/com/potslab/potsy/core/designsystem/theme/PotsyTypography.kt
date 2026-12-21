package com.potslab.potsy.core.designsystem.theme

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Типографика docs/02 §2.2. Шрифты не положены в res/font, поэтому по спеке —
 * SansSerif с увеличенным tracking/weight и Monospace для метрик/таймкодов.
 */
@Immutable
data class PotsyTypography(
    val fontFamily: FontFamily = FontFamily.SansSerif,
    val monoFamily: FontFamily = FontFamily.Monospace,
    val displayLarge: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Bold,
            fontSize = 34.sp,
            lineHeight = 40.sp,
            letterSpacing = 1.4.sp,
        ),
    val headlineMedium: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 24.sp,
            lineHeight = 30.sp,
            letterSpacing = 0.9.sp,
        ),
    val titleMedium: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 18.sp,
            lineHeight = 24.sp,
            letterSpacing = 0.6.sp,
        ),
    val bodyLarge: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 16.sp,
            lineHeight = 22.sp,
            letterSpacing = 0.15.sp,
        ),
    val bodyMedium: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Normal,
            fontSize = 14.sp,
            lineHeight = 19.sp,
            letterSpacing = 0.1.sp,
        ),
    val labelLarge: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.Medium,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            letterSpacing = 0.8.sp,
        ),
    val monoSmall: TextStyle =
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Normal,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            letterSpacing = 0.2.sp,
        ),
    val monoMicro: TextStyle =
        TextStyle(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontSize = 10.sp,
            lineHeight = 14.sp,
            letterSpacing = 0.3.sp,
        ),
    val hudLabel: TextStyle =
        TextStyle(
            fontFamily = FontFamily.SansSerif,
            fontWeight = FontWeight.SemiBold,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            letterSpacing = 1.4.sp,
        ),
)

val LocalPotsyTypography = staticCompositionLocalOf { PotsyTypography() }

/**
 * Кинетика заголовка: лёгкое «дыхание» letterSpacing/weight при смене состояния
 * (400–600 мс). При Reduced Motion анимация отключена — стиль меняется мгновенно.
 */
@Composable
fun kineticTextStyle(
    base: TextStyle,
    active: Boolean,
    reducedMotion: Boolean = LocalReducedMotion.current,
): TextStyle {
    val baseTracking = base.letterSpacing.value
    val targetTracking = if (active) baseTracking + 1.6f else baseTracking
    val tracking by
        animateFloatAsState(
            targetValue = targetTracking,
            animationSpec = tween(durationMillis = if (reducedMotion) 0 else 480),
            label = "kineticTracking",
        )
    return base.copy(
        letterSpacing = tracking.sp,
        fontWeight = if (active) FontWeight.Bold else base.fontWeight,
    )
}
