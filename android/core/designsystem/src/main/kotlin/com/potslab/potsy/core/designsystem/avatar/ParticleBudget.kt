package com.potslab.potsy.core.designsystem.avatar

/**
 * Бюджет частиц аватара (docs/02 §3.2): High 3000, Medium 1800, Low 1200.
 * Чистая математика — тестируется JVM-юнит-тестами; Android-детект (RAM/батарея/
 * animator scale) передаётся параметрами из UI-слоя.
 */
enum class ParticleTier(val particles: Int) {
    HIGH(3000),
    MEDIUM(1800),
    LOW(1200),
}

object ParticleBudget {
    const val MIN_PARTICLES: Int = 1200
    const val MAX_PARTICLES: Int = 3500

    /** Мини-аватар в шапке Spatial Deck — тот же рендер, но с урезанным облаком. */
    const val MINI_PARTICLES: Int = 600

    /** Нижняя граница «экономии» в фоне/PowerSave. */
    const val ECONOMY_FLOOR: Int = 600

    fun auto(): Int = budgetFor(detectTier())

    /**
     * High/Medium/Low по доступной памяти процесса, low-RAM флагу и
     * `Animator duration scale` (при 0 — Reduced Motion → Low).
     */
    fun detectTier(
        maxMemoryBytes: Long = Runtime.getRuntime().maxMemory(),
        animatorScale: Float = 1f,
        lowRamDevice: Boolean = false,
    ): ParticleTier {
        if (lowRamDevice || animatorScale <= 0f) return ParticleTier.LOW
        val mb = maxMemoryBytes / (1024.0 * 1024.0)
        return when {
            animatorScale < 0.75f -> ParticleTier.MEDIUM
            mb >= 2048.0 -> ParticleTier.HIGH
            mb >= 1024.0 -> ParticleTier.MEDIUM
            else -> ParticleTier.LOW
        }
    }

    /**
     * Итоговое число активных частиц: база тира, доля при PowerSave (0.55),
     * в фоне (0.4) и при Reduced Motion (0.6), с полом [ECONOMY_FLOOR].
     */
    fun budgetFor(
        tier: ParticleTier,
        powerSave: Boolean = false,
        background: Boolean = false,
        reducedMotion: Boolean = false,
    ): Int {
        var count = tier.particles.toFloat()
        if (powerSave) count *= 0.55f
        if (background) count *= 0.40f
        if (reducedMotion) count *= 0.60f
        return count.toInt().coerceIn(ECONOMY_FLOOR, MAX_PARTICLES)
    }
}
