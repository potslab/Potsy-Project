package com.potslab.potsy.feature.stickers

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.model.StickerStatus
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
class StickersViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: MockStickerRepository
    private lateinit var viewModel: StickersViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = MockStickerRepository(FixedClockProvider(MockFixtures.BASE_EPOCH_MS))
        viewModel = StickersViewModel(repository)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun acceptPendingStickerMovesItToAccepted() = runTest {
        advanceUntilIdle()
        val pending = viewModel.uiState.value.visible
        assertThat(pending).isNotEmpty()
        val target = pending.first()
        val acceptedBefore = viewModel.uiState.value.counts[StickerStatus.ACCEPTED] ?: 0

        viewModel.accept(target.id)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.all.first { it.id == target.id }.status).isEqualTo(StickerStatus.ACCEPTED)
        assertThat(state.visible.none { it.id == target.id }).isTrue()
        assertThat(state.counts[StickerStatus.ACCEPTED]).isEqualTo(acceptedBefore + 1)
        assertThat(state.message).contains("Принято")
    }

    @Test
    fun declineStickerMovesItToDeclined() = runTest {
        advanceUntilIdle()
        val target = viewModel.uiState.value.visible.first()
        val declinedBefore = viewModel.uiState.value.counts[StickerStatus.DECLINED] ?: 0

        viewModel.decline(target.id)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.all.first { it.id == target.id }.status).isEqualTo(StickerStatus.DECLINED)
        assertThat(state.counts[StickerStatus.DECLINED]).isEqualTo(declinedBefore + 1)
    }

    @Test
    fun editTitleAndSaveAcceptsSticker() = runTest {
        advanceUntilIdle()
        val target = viewModel.uiState.value.visible.first()

        viewModel.openEdit(target.id)
        viewModel.updateEditTitle("Новое название задачи")
        viewModel.updateEditSubtitle("Уточнено пользователем")
        viewModel.saveEdit(acceptAfter = true)
        advanceUntilIdle()

        val updated = viewModel.uiState.value.all.first { it.id == target.id }
        assertThat(updated.title).isEqualTo("Новое название задачи")
        assertThat(updated.subtitle).isEqualTo("Уточнено пользователем")
        assertThat(updated.status).isEqualTo(StickerStatus.ACCEPTED)
        assertThat(viewModel.uiState.value.editing).isNull()
    }

    @Test
    fun archiveThenRestoreReturnsToPending() = runTest {
        advanceUntilIdle()
        val target = viewModel.uiState.value.visible.first()

        viewModel.archive(target.id)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.all.first { it.id == target.id }.status).isEqualTo(StickerStatus.ARCHIVED)

        viewModel.restore(target.id)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.all.first { it.id == target.id }.status).isEqualTo(StickerStatus.PENDING)
    }
}
