package com.potslab.potsy.core.designsystem.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.PotsySpace
import org.junit.Test

class ThemeTokensTest {
    private fun argb(color: Color): Int = (color.value shr 32).toInt()

    @Test
    fun colors_matchDocs02Palette() {
        val c = PotsyColors()
        assertThat(argb(c.voidBlack)).isEqualTo(0xFF04050A.toInt())
        assertThat(argb(c.obsidianSurface)).isEqualTo(0xFF0B0D16.toInt())
        assertThat(argb(c.glassElevated)).isEqualTo(0xFF111424.toInt())
        assertThat(argb(c.neonCyan)).isEqualTo(0xFF36F5FF.toInt())
        assertThat(argb(c.neonViolet)).isEqualTo(0xFF9D6BFF.toInt())
        assertThat(argb(c.neonPulseMagenta)).isEqualTo(0xFFFF3F9E.toInt())
        assertThat(argb(c.neonMint)).isEqualTo(0xFF2DFFB2.toInt())
        assertThat(argb(c.neonAmber)).isEqualTo(0xFFFFBC42.toInt())
        assertThat(argb(c.textPrimary)).isEqualTo(0xFFF2F6FF.toInt())
        assertThat(argb(c.textSecondary)).isEqualTo(0xFF9AA6C2.toInt())
        assertThat(argb(c.textMuted)).isEqualTo(0xFF5B6580.toInt())
        assertThat(argb(c.danger)).isEqualTo(0xFFFF5A6E.toInt())
        // GlassStroke: белый с alpha 0.08–0.14.
        assertThat(c.glassStroke.red).isWithin(1e-3f).of(1f)
        assertThat(c.glassStroke.alpha).isAtLeast(0.08f)
        assertThat(c.glassStroke.alpha).isAtMost(0.14f)
    }

    @Test
    fun gradients_areAgentCyanVioletAndRecMagentaAmber() {
        val c = PotsyColors()
        assertThat(c.gradientAgent).containsExactly(c.neonCyan, c.neonViolet).inOrder()
        assertThat(c.gradientRec).containsExactly(c.neonPulseMagenta, c.neonAmber).inOrder()
        assertThat(c.gradientAgent).isEqualTo(PotsyPalette.NeonCyan.let { listOf(it, PotsyPalette.NeonViolet) })
    }

    @Test
    fun semanticAccents_matchAvatarStateTable() {
        val c = PotsyColors()
        assertThat(c.avatarPalette(AvatarState.IDLE)).isEqualTo(c.neonCyan to c.neonViolet)
        assertThat(c.avatarPalette(AvatarState.LISTENING)).isEqualTo(c.neonCyan to c.neonMint)
        assertThat(c.avatarPalette(AvatarState.THINKING).first).isEqualTo(c.neonViolet)
        assertThat(c.avatarPalette(AvatarState.SPEAKING)).isEqualTo(c.neonCyan to c.neonMint)
        assertThat(c.avatarPalette(AvatarState.AMBIENT_REC).first).isEqualTo(c.neonPulseMagenta)
        assertThat(c.avatarPalette(AvatarState.CALL_ACTIVE))
            .isEqualTo(c.neonPulseMagenta to c.neonAmber)
        assertThat(c.avatarPalette(AvatarState.OFFLINE_ERROR))
            .isEqualTo(c.textMuted to c.danger)
    }

    @Test
    fun spaceAccents_coverAllSpaces() {
        val c = PotsyColors()
        assertThat(c.spaceAccent(PotsySpace.PULSE)).isEqualTo(c.neonCyan)
        assertThat(c.spaceAccent(PotsySpace.CORE)).isEqualTo(c.neonCyan)
        assertThat(c.spaceAccent(PotsySpace.STICKERS)).isEqualTo(c.neonMint)
        assertThat(c.spaceAccent(PotsySpace.VAULT)).isEqualTo(c.neonViolet)
        assertThat(c.spaceAccent(PotsySpace.LINK)).isEqualTo(c.neonAmber)
    }

    @Test
    fun dimens_matchDocs02SpacingAndRadii() {
        val d = PotsyDimens()
        assertThat(d.xs).isEqualTo(4.dp)
        assertThat(d.sm).isEqualTo(8.dp)
        assertThat(d.md).isEqualTo(12.dp)
        assertThat(d.lg).isEqualTo(16.dp)
        assertThat(d.xl).isEqualTo(24.dp)
        assertThat(d.xxl).isEqualTo(32.dp)
        assertThat(d.radiusSm).isEqualTo(12.dp)
        assertThat(d.radiusMd).isEqualTo(18.dp)
        assertThat(d.radiusLg).isEqualTo(24.dp)
        assertThat(d.radiusPill).isEqualTo(999.dp)
        assertThat(d.cardPadding).isEqualTo(16.dp)
        assertThat(d.touchTarget.value).isAtLeast(48f)
    }

    @Test
    fun shapes_matchDocsRadii() {
        val s = PotsyShapes()
        assertThat(s.sm).isEqualTo(RoundedCornerShape(12.dp))
        assertThat(s.md).isEqualTo(RoundedCornerShape(18.dp))
        assertThat(s.lg).isEqualTo(RoundedCornerShape(24.dp))
        assertThat(s.pill).isEqualTo(RoundedCornerShape(999.dp))
    }

    @Test
    fun typography_containsAllDocStyles() {
        val t = PotsyTypography()
        assertThat(t.displayLarge.fontSize).isEqualTo(34.sp)
        assertThat(t.headlineMedium.fontSize).isEqualTo(24.sp)
        assertThat(t.titleMedium.fontSize).isEqualTo(18.sp)
        assertThat(t.bodyLarge.fontSize).isEqualTo(16.sp)
        assertThat(t.bodyMedium.fontSize).isEqualTo(14.sp)
        assertThat(t.bodyMedium.lineHeight.value / t.bodyMedium.fontSize.value).isWithin(0.05f).of(1.35f)
        assertThat(t.labelLarge.fontSize).isEqualTo(13.sp)
        assertThat(t.monoSmall.fontSize).isEqualTo(12.sp)
        assertThat(t.monoMicro.fontSize).isEqualTo(10.sp)
        assertThat(t.hudLabel.fontSize).isEqualTo(11.sp)
        assertThat(t.monoSmall.fontFamily).isEqualTo(t.monoFamily)
    }
}
