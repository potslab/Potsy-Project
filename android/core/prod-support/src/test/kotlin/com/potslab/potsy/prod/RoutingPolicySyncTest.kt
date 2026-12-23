package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** P1-6/P1-7: в prod политика настроек — единственный источник профиля и fallback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RoutingPolicySyncTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private lateinit var env: ProdTestEnv

    @Before
    fun setUp() {
        env = ProdTestEnv(tempFolder.newFolder())
    }

    @After
    fun tearDown() {
        env.dispose()
    }

    @Test
    fun `prod seeds agree on routing profile and cloud fallback`() {
        assertThat(ProdSeed.mainLlmConfig.routingProfile).isEqualTo(ProdSeed.routingPolicy.profile)
        assertThat(ProdSeed.privacy.allowCloudFallback).isEqualTo(ProdSeed.routingPolicy.fallbackToCloud)
    }

    @Test
    fun `air gap changes hud profile and ai hub follows policy`() = runBlocking {
        assertThat(env.aiHub.routingProfile.value).isEqualTo(env.settings.routingPolicy.value.profile)
        assertThat(env.settings.routingPolicy.value.profile).isEqualTo(ProdSeed.routingPolicy.profile)

        env.settings.setAirGap(true)
        assertThat(env.settings.routingPolicy.value.profile).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(env.aiHub.routingProfile.awaitValue { it == RoutingProfile.AIR_GAP }).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(env.settings.routingPolicy.value.fallbackToCloud).isFalse()
        assertThat(env.settings.privacy.value.allowCloudFallback).isFalse()

        env.aiHub.setRoutingProfile(RoutingProfile.HYBRID)
        assertThat(env.settings.routingPolicy.value.profile).isEqualTo(RoutingProfile.HYBRID)
        assertThat(env.settings.privacy.value.airGap).isFalse()
        assertThat(env.aiHub.routingProfile.awaitValue { it == RoutingProfile.HYBRID }).isEqualTo(RoutingProfile.HYBRID)
    }

    @Test
    fun `policy fallback toggle mirrors privacy and persists`() = runBlocking {
        env.settings.setRoutingPolicy(RoutingPolicy(profile = RoutingProfile.LOCAL_CLOUD, allowCloud = true, fallbackToCloud = false))
        assertThat(env.settings.routingPolicy.value.fallbackToCloud).isFalse()
        assertThat(env.settings.privacy.value.allowCloudFallback).isFalse()
        assertThat(env.aiHub.routingProfile.awaitValue { it == RoutingProfile.LOCAL_CLOUD }).isEqualTo(RoutingProfile.LOCAL_CLOUD)

        val reloaded = env.newSettings()
        val policy = reloaded.routingPolicy.awaitValue { it.fallbackToCloud.not() && it.profile == RoutingProfile.LOCAL_CLOUD }
        assertThat(policy.fallbackToCloud).isFalse()
        val privacy = reloaded.privacy.awaitValue { it.allowCloudFallback.not() }
        assertThat(privacy.allowCloudFallback).isFalse()
    }
}
