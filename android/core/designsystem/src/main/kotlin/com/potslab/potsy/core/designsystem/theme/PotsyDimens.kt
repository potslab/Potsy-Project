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
    /** Шаги сетки вне основной шкалы: только для плотных мест (2/3/6/7/10/14/18dp). */
    val space2: Dp = 2.dp,
    val space3: Dp = 3.dp,
    val space6: Dp = 6.dp,
    val space7: Dp = 7.dp,
    val space10: Dp = 10.dp,
    val space14: Dp = 14.dp,
    val space18: Dp = 18.dp,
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
    // Композитные размеры экранов (docs/02 §2.3): только через токены, не raw .dp.
    val heroSpacerHeight: Dp = 340.dp,
    val coreContentTop: Dp = 84.dp,
    val listContentTop: Dp = 124.dp,
    val hudContentTop: Dp = 172.dp,
    val linkContentTop: Dp = 184.dp,
    val screenBottomInset: Dp = 148.dp,
    val dockClearance: Dp = 152.dp,
    val bubbleMaxWidth: Dp = 312.dp,
    val artifactMaxWidth: Dp = 336.dp,
    val callAvatarSize: Dp = 180.dp,
    val pulseWidgetHeight: Dp = 190.dp,
    val pulsePagerHeight: Dp = 196.dp,
    val stickerCardHeight: Dp = 108.dp,
    val swipeHintHeight: Dp = 96.dp,
    val swipeMaxDrag: Dp = 150.dp,
    val swipeThreshold: Dp = 88.dp,
    val waveformMiniHeight: Dp = 26.dp,
    val detailTabHeight: Dp = 72.dp,
    val graphNodeRadius: Dp = 15.dp,
    val hudScrimHeight: Dp = 140.dp,
    // Декоративные кольца SignalRing (demo/hero).
    val signalRingSmall: Dp = 34.dp,
    val signalRingMedium: Dp = 42.dp,
    val signalRingLarge: Dp = 44.dp,
)

val LocalPotsyDimens = staticCompositionLocalOf { PotsyDimens() }

/** Значения токенов вне CompositionLocal — для default-параметров @Composable-функций. */
val DefaultPotsyDimens = PotsyDimens()
