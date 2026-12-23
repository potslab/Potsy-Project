package com.potslab.potsy.core.mock.repositories

import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Единое состояние маршрутизации demo-флора: политика ([MockSettingsRepository]) и профиль
 * ([MockAiHubRepository]) — один объект на приложение (Hilt `@Singleton`), поэтому HUD,
 * «Система» и AI Hub не расходятся (P1-6/P1-7).
 */
@Singleton
class MockRoutingState @Inject constructor() {
    private val _policy = MutableStateFlow(SystemFixtures.routingPolicy)
    val policy: StateFlow<RoutingPolicy> = _policy.asStateFlow()

    private val _profile = MutableStateFlow(_policy.value.profile)
    val profile: StateFlow<RoutingProfile> = _profile.asStateFlow()

    private val listeners = mutableListOf<(RoutingPolicy) -> Unit>()

    /** Подписка для зеркал (например, `PrivacySettings.airGap`/`allowCloudFallback` в «Системе»). */
    fun addListener(listener: (RoutingPolicy) -> Unit) {
        listeners += listener
        listener(_policy.value)
    }

    fun setPolicy(policy: RoutingPolicy) {
        val next =
            if (policy.profile == RoutingProfile.AIR_GAP) {
                policy.copy(allowCloud = false, fallbackToCloud = false)
            } else {
                policy
            }
        _policy.value = next
        _profile.value = next.profile
        listeners.forEach { it(next) }
    }

    /** Смена профиля из AI Hub: Air-Gap запрещает облако, выход из него возвращает облачные разрешения. */
    fun setProfile(profile: RoutingProfile) {
        val current = _policy.value
        val next =
            when {
                profile == RoutingProfile.AIR_GAP ->
                    current.copy(profile = profile, allowCloud = false, fallbackToCloud = false)
                current.profile == RoutingProfile.AIR_GAP ->
                    current.copy(profile = profile, allowCloud = true, fallbackToCloud = true)
                else -> current.copy(profile = profile)
            }
        setPolicy(next)
    }
}
