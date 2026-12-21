package com.potslab.potsy.core.designsystem.components

import androidx.compose.ui.graphics.Color
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.designsystem.theme.PotsyColors
import com.potslab.potsy.core.model.PotsySpace
import org.junit.Test

class PotsyBackgroundTest {
    private val colors = PotsyColors()
    private val spaces = PotsySpace.entries

    private fun assertColorClose(actual: Color, expected: Color) {
        assertThat(actual.red).isWithin(1e-3f).of(expected.red)
        assertThat(actual.green).isWithin(1e-3f).of(expected.green)
        assertThat(actual.blue).isWithin(1e-3f).of(expected.blue)
        assertThat(actual.alpha).isWithin(1e-3f).of(expected.alpha)
    }

    @Test
    fun parallax_isClampedToThirtyPercentOfWidth() {
        assertThat(backgroundParallax(0f, 1000f)).isWithin(1e-3f).of(0f)
        assertThat(backgroundParallax(1f, 1000f)).isWithin(1e-3f).of(-300f)
        assertThat(backgroundParallax(-1f, 1000f)).isWithin(1e-3f).of(300f)
        // Суммарный индекс страницы 2..4 (как было раньше) не уводит фон за экран.
        assertThat(backgroundParallax(2f, 1000f)).isWithin(1e-3f).of(-300f)
        assertThat(backgroundParallax(4f, 1000f)).isWithin(1e-3f).of(-300f)
        assertThat(backgroundParallax(-4f, 1000f)).isWithin(1e-3f).of(300f)
    }

    @Test
    fun accentBlob_staysOnScreenForEverySpaceIncludingVaultAndLink() {
        val w = 1080f
        val radius = w * 0.62f
        for (index in spaces.indices) {
            val atRest = blendedSpaceAccent(spaces, colors, index, 0f)
            assertThat(atRest).isEqualTo(colors.spaceAccent(spaces[index]))
            for (progress in listOf(-1f, -0.5f, 0f, 0.5f, 1f)) {
                val parallax = backgroundParallax(progress, w)
                assertThat(kotlin.math.abs(parallax)).isAtMost(w * 0.3f + 1e-3f)
                // Центр акцентного пятна (0.24w ± 0.05w) + параллакс: правый край в кадре.
                val rightEdge = w * (0.24f - 0.05f) + parallax + radius
                assertThat(rightEdge).isGreaterThan(0f)
            }
        }
        val vaultIndex = spaces.indexOf(PotsySpace.VAULT)
        val linkIndex = spaces.indexOf(PotsySpace.LINK)
        assertThat(blendedSpaceAccent(spaces, colors, vaultIndex, 0f)).isEqualTo(colors.neonViolet)
        assertThat(blendedSpaceAccent(spaces, colors, linkIndex, 0f)).isEqualTo(colors.neonAmber)
    }

    @Test
    fun accentMorph_blendsNeighboursAndIsContinuousAcrossPageFlip() {
        val stickers = spaces.indexOf(PotsySpace.STICKERS)
        val vault = spaces.indexOf(PotsySpace.VAULT)
        // Половина свайпа STICKERS → VAULT и VAULT → STICKERS дают одинаковый микс.
        val leftSide = blendedSpaceAccent(spaces, colors, stickers, 0.5f)
        val rightSide = blendedSpaceAccent(spaces, colors, vault, -0.5f)
        assertColorClose(leftSide, rightSide)
        assertThat(leftSide).isNotEqualTo(colors.spaceAccent(PotsySpace.STICKERS))
        assertThat(leftSide).isNotEqualTo(colors.spaceAccent(PotsySpace.VAULT))
        // Крайние пространства не падают от отсутствующего соседа.
        assertColorClose(blendedSpaceAccent(spaces, colors, 0, -0.5f), colors.spaceAccent(spaces.first()))
        assertColorClose(
            blendedSpaceAccent(spaces, colors, spaces.lastIndex, 0.5f),
            colors.spaceAccent(spaces.last()),
        )
    }
}
