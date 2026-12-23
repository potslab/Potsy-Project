package com.potslab.potsy.feature.coreagent

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.prod.ProdSeed
import org.junit.Test

/** P1-6/P1-7: переключатель профиля Core совпадает с HUD (`RoutingProfile.label`) и не теряет значения. */
class CoreProfileOptionsTest {

    @Test
    fun `profile options cover every routing profile`() {
        val options = CoreAgentUiState.PROFILE_OPTIONS

        assertThat(options).containsExactlyElementsIn(RoutingProfile.entries)
        assertThat(options).containsNoDuplicates()
        RoutingProfile.entries.forEach { profile ->
            val index = options.indexOf(profile)
            assertThat(index).isAtLeast(0)
            assertThat(options[index]).isEqualTo(profile)
            // Подпись чипа в Core совпадает с подписью HUD (HudStatusBar → status.routingProfile.label).
            assertThat(options[index].label).isEqualTo(profile.label)
        }
    }

    @Test
    fun `mock seed profile selects matching chip`() {
        val seedProfile = SystemFixtures.routingPolicy.profile
        val options = CoreAgentUiState.PROFILE_OPTIONS
        val index = options.indexOf(seedProfile)

        assertThat(index).isAtLeast(0)
        assertThat(options[index]).isEqualTo(seedProfile)
        assertThat(options[index].label).isEqualTo(seedProfile.label)
    }

    @Test
    fun `prod seed profile selects matching chip`() {
        val seedProfile = ProdSeed.routingPolicy.profile
        val options = CoreAgentUiState.PROFILE_OPTIONS
        val index = options.indexOf(seedProfile)

        assertThat(index).isAtLeast(0)
        assertThat(options[index]).isEqualTo(seedProfile)
        assertThat(options[index].label).isEqualTo(seedProfile.label)
    }
}
