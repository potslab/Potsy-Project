package com.potslab.potsy.core.designsystem.avatar

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ParticleBudgetTest {
    @Test
    fun tierCounts_matchSpec() {
        assertThat(ParticleTier.HIGH.particles).isEqualTo(3000)
        assertThat(ParticleTier.MEDIUM.particles).isEqualTo(1800)
        assertThat(ParticleTier.LOW.particles).isEqualTo(1200)
        assertThat(ParticleBudget.MIN_PARTICLES).isEqualTo(1200)
        assertThat(ParticleBudget.MAX_PARTICLES).isEqualTo(3500)
    }

    @Test
    fun budgetFor_defaultsToTierCount() {
        assertThat(ParticleBudget.budgetFor(ParticleTier.HIGH)).isEqualTo(3000)
        assertThat(ParticleBudget.budgetFor(ParticleTier.MEDIUM)).isEqualTo(1800)
        assertThat(ParticleBudget.budgetFor(ParticleTier.LOW)).isEqualTo(1200)
    }

    @Test
    fun budgetFor_reducesForPowerSaveBackgroundAndReducedMotion() {
        val normal = ParticleBudget.budgetFor(ParticleTier.HIGH)
        val power = ParticleBudget.budgetFor(ParticleTier.HIGH, powerSave = true)
        val background = ParticleBudget.budgetFor(ParticleTier.HIGH, background = true)
        val reduced = ParticleBudget.budgetFor(ParticleTier.HIGH, reducedMotion = true)
        assertThat(power).isLessThan(normal)
        assertThat(background).isLessThan(power)
        assertThat(reduced).isLessThan(normal)
        assertThat(reduced).isAtLeast(ParticleBudget.ECONOMY_FLOOR)
        val all = ParticleBudget.budgetFor(ParticleTier.LOW, powerSave = true, background = true, reducedMotion = true)
        assertThat(all).isAtLeast(ParticleBudget.ECONOMY_FLOOR)
        assertThat(all).isAtMost(ParticleBudget.MAX_PARTICLES)
    }

    @Test
    fun detectTier_usesMemoryScaleAndLowRam() {
        val gb = 1024L * 1024 * 1024
        assertThat(ParticleBudget.detectTier(maxMemoryBytes = 3 * gb, animatorScale = 1f)).isEqualTo(ParticleTier.HIGH)
        assertThat(ParticleBudget.detectTier(maxMemoryBytes = 1536L * 1024 * 1024, animatorScale = 1f)).isEqualTo(ParticleTier.MEDIUM)
        assertThat(ParticleBudget.detectTier(maxMemoryBytes = 512L * 1024 * 1024, animatorScale = 1f)).isEqualTo(ParticleTier.LOW)
        assertThat(ParticleBudget.detectTier(maxMemoryBytes = 4 * gb, animatorScale = 1f, lowRamDevice = true)).isEqualTo(ParticleTier.LOW)
        assertThat(ParticleBudget.detectTier(maxMemoryBytes = 4 * gb, animatorScale = 0f)).isEqualTo(ParticleTier.LOW)
        assertThat(ParticleBudget.detectTier(maxMemoryBytes = 4 * gb, animatorScale = 0.5f)).isEqualTo(ParticleTier.MEDIUM)
    }

    @Test
    fun auto_isWithinAvatarRange() {
        val auto = ParticleBudget.auto()
        assertThat(auto).isAtLeast(ParticleBudget.MIN_PARTICLES)
        assertThat(auto).isAtMost(ParticleBudget.MAX_PARTICLES)
    }
}
