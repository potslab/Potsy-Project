package com.potslab.potsy.feature.settings

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.repositories.MockSettingsRepository
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ToolCategory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)
    private lateinit var repository: MockSettingsRepository
    private lateinit var viewModel: SettingsViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = MockSettingsRepository(clock, AppDispatchers)
        viewModel = SettingsViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun permissionMatrixUpdatesCategoryLevel() = runTest {
        advanceUntilIdle()
        viewModel.setPermission(ToolCategory.TELEPHONY, PermissionLevel.AUTO)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.permissions[ToolCategory.TELEPHONY]).isEqualTo(PermissionLevel.AUTO)
        assertThat(repository.permissions.value[ToolCategory.TELEPHONY]).isEqualTo(PermissionLevel.AUTO)
    }

    @Test
    fun airGapSwitchUpdatesPrivacyAndRoutingPolicy() = runTest {
        advanceUntilIdle()
        viewModel.setAirGap(true)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.privacy.airGap).isTrue()
        assertThat(state.routingPolicy.profile).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(state.routingPolicy.allowCloud).isFalse()
        assertThat(state.networkLog.first().blockedByAirGap || state.networkLog.first().path == "/airgap").isTrue()
    }

    @Test
    fun cloudFallbackToggleIsBoundToRoutingPolicy() = runTest {
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.routingPolicy.fallbackToCloud).isTrue()
        assertThat(viewModel.uiState.value.privacy.allowCloudFallback).isTrue()

        viewModel.setAllowCloudFallback(false)
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertThat(state.routingPolicy.fallbackToCloud).isFalse()
        assertThat(state.privacy.allowCloudFallback).isFalse()
    }

    @Test
    fun cloudProviderShowsHumanName() {
        assertThat(SettingsUiState.cloudProviderLabel("openai")).isEqualTo("OpenAI")
        assertThat(SettingsUiState.cloudProviderLabel(null)).isEqualTo("не выбран")
    }

    @Test
    fun addAndRemoveMcpServer() = runTest {
        advanceUntilIdle()
        val initial = viewModel.uiState.value.mcpServers.size
        viewModel.startAddMcp()
        viewModel.updateMcpDraft { it.copy(name = "Локальный MCP", url = "http://127.0.0.1:4100/mcp", headersText = "X-Test: 1") }
        viewModel.saveMcpDraft()
        advanceUntilIdle()

        val afterAdd = viewModel.uiState.value
        assertThat(afterAdd.mcpServers).hasSize(initial + 1)
        val created = afterAdd.mcpServers.first { it.name == "Локальный MCP" }
        assertThat(created.headers["X-Test"]).isEqualTo("1")
        assertThat(afterAdd.mcpDraft).isNull()

        viewModel.toggleMcp(created.id, false)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.mcpStatus[created.id]?.connected).isFalse()

        viewModel.removeMcp(created.id)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.mcpServers.any { it.id == created.id }).isFalse()
    }

    @Test
    fun autoDeleteAudioAndClearNetworkLog() = runTest {
        advanceUntilIdle()
        viewModel.setAutoDeleteAudioDays(7)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.privacy.autoDeleteAudioDays).isEqualTo(7)

        viewModel.clearNetworkLog()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.networkLog).isEmpty()
    }
}
