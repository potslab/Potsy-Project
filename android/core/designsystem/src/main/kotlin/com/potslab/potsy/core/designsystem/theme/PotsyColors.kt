package com.potslab.potsy.core.designsystem.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.PotsySpace
import com.potslab.potsy.core.model.RoutingProfile

/** Палитра токенов docs/02 §2.1. Имена с PascalCase — канонические имена токенов. */
object PotsyPalette {
    val VoidBlack = Color(0xFF04050A)
    val ObsidianSurface = Color(0xFF0B0D16)
    val GlassElevated = Color(0xFF111424)

    /** #FFFFFF alpha 0.08–0.14 — верхняя грань стекла. */
    val GlassStroke = Color(0x22FFFFFF)
    val NeonCyan = Color(0xFF36F5FF)
    val NeonViolet = Color(0xFF9D6BFF)
    val NeonPulseMagenta = Color(0xFFFF3F9E)
    val NeonMint = Color(0xFF2DFFB2)
    val NeonAmber = Color(0xFFFFBC42)
    val TextPrimary = Color(0xFFF2F6FF)
    val TextSecondary = Color(0xFF9AA6C2)

    /** #7682A0: контраст ≥ 4.5:1 на VoidBlack/ObsidianSurface/GlassElevated (docs/02 §7). */
    val TextMuted = Color(0xFF7682A0)
    val Danger = Color(0xFFFF5A6E)
}

@Immutable
data class PotsyColors(
    val voidBlack: Color = PotsyPalette.VoidBlack,
    val obsidianSurface: Color = PotsyPalette.ObsidianSurface,
    val glassElevated: Color = PotsyPalette.GlassElevated,
    val glassStroke: Color = PotsyPalette.GlassStroke,
    val neonCyan: Color = PotsyPalette.NeonCyan,
    val neonViolet: Color = PotsyPalette.NeonViolet,
    val neonPulseMagenta: Color = PotsyPalette.NeonPulseMagenta,
    val neonMint: Color = PotsyPalette.NeonMint,
    val neonAmber: Color = PotsyPalette.NeonAmber,
    val textPrimary: Color = PotsyPalette.TextPrimary,
    val textSecondary: Color = PotsyPalette.TextSecondary,
    val textMuted: Color = PotsyPalette.TextMuted,
    val danger: Color = PotsyPalette.Danger,
    /** GradientAgent: Cyan→Violet. */
    val gradientAgent: List<Color> = listOf(PotsyPalette.NeonCyan, PotsyPalette.NeonViolet),
    /** GradientRec: Magenta→Amber. */
    val gradientRec: List<Color> = listOf(PotsyPalette.NeonPulseMagenta, PotsyPalette.NeonAmber),
) {
    /** Семантическая пара акцентов аватара по состоянию (docs/02 §2.1). */
    fun avatarPalette(state: AvatarState): Pair<Color, Color> =
        when (state) {
            AvatarState.IDLE -> neonCyan to neonViolet
            AvatarState.LISTENING -> neonCyan to neonMint
            AvatarState.THINKING -> neonViolet to neonViolet
            AvatarState.SPEAKING -> neonCyan to neonMint
            AvatarState.AMBIENT_REC -> neonPulseMagenta to neonPulseMagenta
            AvatarState.CALL_ACTIVE -> neonPulseMagenta to neonAmber
            AvatarState.OFFLINE_ERROR -> textMuted to danger
        }

    fun semanticAccent(state: AvatarState): Color = avatarPalette(state).first

    /**
     * Единственный источник акцента профиля маршрутизации: HUD и чипы Core берут цвет
     * отсюда, чтобы «Гибридный» не выглядел янтарным на одном экране и циановым на другом.
     */
    fun routingAccent(profile: RoutingProfile): Color =
        when (profile) {
            RoutingProfile.AIR_GAP -> neonMint
            RoutingProfile.LOCAL_CLOUD, RoutingProfile.HYBRID -> neonAmber
            RoutingProfile.CLOUD_LOCAL -> neonCyan
        }

    fun spaceAccent(space: PotsySpace): Color =
        when (space) {
            PotsySpace.PULSE -> neonCyan
            PotsySpace.CORE -> neonCyan
            PotsySpace.STICKERS -> neonMint
            PotsySpace.VAULT -> neonViolet
            PotsySpace.LINK -> neonAmber
        }

    companion object {
        val VoidBlack: Color = PotsyPalette.VoidBlack
        val ObsidianSurface: Color = PotsyPalette.ObsidianSurface
        val GlassElevated: Color = PotsyPalette.GlassElevated
        val GlassStroke: Color = PotsyPalette.GlassStroke
        val NeonCyan: Color = PotsyPalette.NeonCyan
        val NeonViolet: Color = PotsyPalette.NeonViolet
        val NeonPulseMagenta: Color = PotsyPalette.NeonPulseMagenta
        val NeonMint: Color = PotsyPalette.NeonMint
        val NeonAmber: Color = PotsyPalette.NeonAmber
        val TextPrimary: Color = PotsyPalette.TextPrimary
        val TextSecondary: Color = PotsyPalette.TextSecondary
        val TextMuted: Color = PotsyPalette.TextMuted
        val Danger: Color = PotsyPalette.Danger
    }
}

val LocalPotsyColors = staticCompositionLocalOf { PotsyColors() }
