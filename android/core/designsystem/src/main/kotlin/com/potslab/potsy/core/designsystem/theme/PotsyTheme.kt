package com.potslab.potsy.core.designsystem.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier

@Composable
fun PotsyTheme(
    colors: PotsyColors = PotsyColors(),
    reducedMotion: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scheme =
        darkColorScheme(
            primary = colors.neonCyan,
            secondary = colors.neonViolet,
            tertiary = colors.neonMint,
            background = colors.voidBlack,
            surface = colors.obsidianSurface,
            onBackground = colors.textPrimary,
            onSurface = colors.textPrimary,
            error = colors.danger,
        )
    CompositionLocalProvider(
        LocalPotsyColors provides colors,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

@Composable
fun PotsyBackground(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = LocalPotsyColors.current
    Box(modifier = modifier.background(colors.voidBlack)) { content() }
}
