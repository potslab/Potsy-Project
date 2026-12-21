package com.potslab.potsy.feature.aihub

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.model.RoutingProfile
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
class AiHubViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)
    private lateinit var repository: MockAiHubRepository
    private lateinit var viewModel: AiHubViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = MockAiHubRepository(MockModelCatalogRepository(clock, AppDispatchers), clock, AppDispatchers)
        viewModel = AiHubViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun selectRoutingProfileUpdatesStateAndRepository() = runTest {
        advanceUntilIdle()
        viewModel.setRoutingProfile(RoutingProfile.AIR_GAP)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.routingProfile).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(repository.routingProfile.value).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(viewModel.uiState.value.message).contains("Air-Gap")
    }

    @Test
    fun addProviderViaDraftAndTestConnection() = runTest {
        advanceUntilIdle()
        val initialCount = viewModel.uiState.value.providers.size
        viewModel.startNewProvider()
        viewModel.updateDraft { it.copy(name = "Локальный Ollama", baseUrl = "http://127.0.0.1:11434/v1", timeoutSec = 45) }
        viewModel.saveProvider()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.providers).hasSize(initialCount + 1)
        val added = state.providers.first { it.name == "Локальный Ollama" }
        assertThat(state.providerDraft).isNull()

        viewModel.testProvider(added.id)
        advanceUntilIdle()
        val result = viewModel.uiState.value.providerTestResults[added.id]
        assertThat(result).isNotNull()
        assertThat(result!!.ok).isTrue()
    }

    @Test
    fun selectMainModelUpdatesConfig() = runTest {
        advanceUntilIdle()
        viewModel.selectMainModel("local", "qwen3-1.7b")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.mainConfig.model).isEqualTo("qwen3-1.7b")
        assertThat(repository.mainLlmConfig.value.model).isEqualTo("qwen3-1.7b")
    }

    @Test
    fun searchLiteRtFiltersCatalogAndTooglesSttDiarization() = runTest {
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.liteRtCatalog).isNotEmpty()

        viewModel.updateCatalogQuery("qwen")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.liteRtCatalog.all { it.name.lowercase().contains("qwen") || it.hfRepo.lowercase().contains("qwen") }).isTrue()

        val before = viewModel.uiState.value.sttSettings.diarization
        viewModel.updateStt { it.copy(diarization = !before) }
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.sttSettings.diarization).isEqualTo(!before)
        assertThat(repository.sttSettings.value.diarization).isEqualTo(!before)
    }

    @Test
    fun benchmarkResultIsStored() = runTest {
        advanceUntilIdle()
        viewModel.runBenchmark("qwen3-1.7b")
        advanceUntilIdle()
        val result = viewModel.uiState.value.benchmark
        assertThat(result).isNotNull()
        assertThat(result!!.ttftMs).isEqualTo(180L)
        assertThat(viewModel.uiState.value.benchmarkingId).isNull()
    }
}
