package com.potslab.potsy.feature.vault

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.vault.MockRagEngine
import com.potslab.potsy.core.mock.vault.MockVaultRepository
import com.potslab.potsy.core.model.SearchMode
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
class VaultViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)
    private lateinit var repository: MockVaultRepository
    private lateinit var viewModel: VaultViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = MockVaultRepository(clock, AppDispatchers)
        viewModel = VaultViewModel(repository, MockRagEngine(repository, clock))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun connectSafFolderLoadsTreeAndDocuments() = runTest {
        advanceUntilIdle()
        viewModel.connect()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.connected).isTrue()
        assertThat(state.tree).isNotEmpty()
        assertThat(state.documents).isNotEmpty()
        assertThat(state.message).contains("Папка подключена")
    }

    @Test
    fun openEditAndSaveDocument() = runTest {
        advanceUntilIdle()
        viewModel.connect()
        advanceUntilIdle()
        val path = viewModel.uiState.value.documents.first().path

        viewModel.open(path)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.openDoc?.path).isEqualTo(path)

        viewModel.startEdit()
        viewModel.updateEditor("---\ntitle: Тест\n---\n\n# Обновлено\n\nСвязь [[Daily]]\n")
        viewModel.save()
        advanceUntilIdle()

        val doc = viewModel.uiState.value.openDoc
        assertThat(viewModel.uiState.value.editing).isFalse()
        assertThat(doc?.content).contains("# Обновлено")
        assertThat(doc?.links).contains("Daily")
    }

    @Test
    fun hybridSearchFindsNotesWithSnippets() = runTest {
        advanceUntilIdle()
        viewModel.connect()
        advanceUntilIdle()
        viewModel.updateSearchQuery("Пряный")
        viewModel.setSearchMode(SearchMode.HYBRID)
        viewModel.runSearch()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.searchPerformed).isTrue()
        assertThat(state.hits).isNotEmpty()
        assertThat(state.hits.first().snippet).isNotEmpty()
    }

    @Test
    fun reindexAndGraphTransformState() = runTest {
        advanceUntilIdle()
        viewModel.reindex()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.message).contains("Переиндексация")
        assertThat(viewModel.uiState.value.indexStatus.totalNotes).isGreaterThan(0)

        viewModel.panGraph(40f, -20f)
        viewModel.zoomGraph(1.5f)
        assertThat(viewModel.uiState.value.graphPanX).isEqualTo(40f)
        assertThat(viewModel.uiState.value.graphScale).isEqualTo(1.5f)
        viewModel.resetGraph()
        assertThat(viewModel.uiState.value.graphScale).isEqualTo(1f)
    }

    @Test
    fun graphLabelsAreShortenedAtWordBoundary() {
        assertThat(shortNodeLabel("Баннер Potsy", 16)).isEqualTo("Баннер Potsy")
        val long = shortNodeLabel("Транскрипт: встреча с инвестором", 16)
        assertThat(long).isEqualTo("Транскрипт…")
        assertThat(shortNodeLabel("Встреча с инвестором (заметка)", 16)).isEqualTo("Встреча с…")
        assertThat(shortNodeLabel("Планёрка по продукту Potsy", 16).length).isAtMost(16)
    }
}
