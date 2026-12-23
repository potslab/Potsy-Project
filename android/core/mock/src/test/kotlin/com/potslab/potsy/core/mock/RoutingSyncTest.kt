package com.potslab.potsy.core.mock

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.mock.fixtures.AiFixtures
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.mock.repositories.MockRoutingState
import com.potslab.potsy.core.mock.repositories.MockSettingsRepository
import com.potslab.potsy.core.model.RoutingProfile
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Test

/** P1-6/P1-7: профиль маршрутизации и fallback — один источник у «Системы», AI Hub и HUD. */
@OptIn(ExperimentalCoroutinesApi::class)
class RoutingSyncTest {

    @Test
    fun `mock fixtures agree on routing profile and cloud fallback`() {
        assertThat(AiFixtures.mainLlmConfig.routingProfile).isEqualTo(SystemFixtures.routingPolicy.profile)
        assertThat(SystemFixtures.privacySettings.allowCloudFallback).isEqualTo(SystemFixtures.routingPolicy.fallbackToCloud)
    }

    @Test
    fun `settings and ai hub share routing state and air gap changes hud profile`() =
        runTest {
            val clock = testClock()
            val dispatchers = TestDispatchers()
            val state = MockRoutingState()
            val catalog = MockModelCatalogRepository(clock, dispatchers)
            val settings = MockSettingsRepository(clock, dispatchers, state)
            val aiHub = MockAiHubRepository(catalog, clock, dispatchers, state)

            assertThat(settings.routingPolicy.value.profile).isEqualTo(aiHub.routingProfile.value)
            assertThat(settings.routingPolicy.value.profile).isEqualTo(SystemFixtures.routingPolicy.profile)

            settings.setAirGap(true)
            assertThat(settings.routingPolicy.value.profile).isEqualTo(RoutingProfile.AIR_GAP)
            assertThat(aiHub.routingProfile.value).isEqualTo(RoutingProfile.AIR_GAP)
            assertThat(settings.routingPolicy.value.fallbackToCloud).isFalse()
            assertThat(settings.privacy.value.allowCloudFallback).isFalse()

            aiHub.setRoutingProfile(RoutingProfile.LOCAL_CLOUD)
            assertThat(settings.routingPolicy.value.profile).isEqualTo(RoutingProfile.LOCAL_CLOUD)
            assertThat(settings.routingPolicy.value.allowCloud).isTrue()
            assertThat(settings.routingPolicy.value.fallbackToCloud).isTrue()
            assertThat(settings.privacy.value.allowCloudFallback).isTrue()
        }
}
