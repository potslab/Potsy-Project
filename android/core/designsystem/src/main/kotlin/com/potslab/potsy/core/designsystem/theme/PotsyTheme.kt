package com.potslab.potsy.core.designsystem.theme

import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext

val LocalReducedMotion = staticCompositionLocalOf { false }

/**
 * Системный Reduced Motion: docs/02 §7 — `Settings.Global.ANIMATOR_DURATION_SCALE == 0`.
 * Используется как значение по умолчанию для `PotsyParticleAvatar(reducedMotion = ...)`.
 */
@Composable
fun isSystemReducedMotion(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
                Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
            }
            .getOrDefault(false)
    }
}

@Composable
fun PotsyTheme(
    colors: PotsyColors = PotsyColors(),
    typography: PotsyTypography = PotsyTypography(),
    dimens: PotsyDimens = PotsyDimens(),
    shapes: PotsyShapes = PotsyShapes(),
    reducedMotion: Boolean = isSystemReducedMotion(),
    content: @Composable () -> Unit,
) {
    val scheme =
        darkColorScheme(
            primary = colors.neonCyan,
            secondary = colors.neonViolet,
            tertiary = colors.neonMint,
            background = colors.voidBlack,
            surface = colors.obsidianSurface,
            surfaceVariant = colors.glassElevated,
            onPrimary = colors.voidBlack,
            onSecondary = colors.voidBlack,
            onBackground = colors.textPrimary,
            onSurface = colors.textPrimary,
            onSurfaceVariant = colors.textSecondary,
            error = colors.danger,
        )
    val materialTypography =
        Typography(
            displayLarge = typography.displayLarge,
            headlineMedium = typography.headlineMedium,
            titleMedium = typography.titleMedium,
            bodyLarge = typography.bodyLarge,
            bodyMedium = typography.bodyMedium,
            labelLarge = typography.labelLarge,
        )
    CompositionLocalProvider(
        LocalPotsyColors provides colors,
        LocalPotsyTypography provides typography,
        LocalPotsyDimens provides dimens,
        LocalPotsyShapes provides shapes,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(colorScheme = scheme, typography = materialTypography, content = content)
    }
}
