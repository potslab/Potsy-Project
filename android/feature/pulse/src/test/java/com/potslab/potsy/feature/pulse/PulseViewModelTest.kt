package com.potslab.potsy.feature.pulse

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.repositories.MockPulseRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.mock.repositories.MockTelephonyRepository
import com.potslab.potsy.core.mock.telephony.MockTelephonyGateway
import com.potslab.potsy.core.model.StickerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PulseViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)
    private lateinit var pulseRepo: MockPulseRepository
    private lateinit var stickerRepo: MockStickerRepository
    private lateinit var viewModel: PulseViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        pulseRepo = MockPulseRepository(clock, AppDispatchers)
        stickerRepo = MockStickerRepository(clock)
        viewModel = PulseViewModel(pulseRepo, stickerRepo)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun loadsFeedDigestAndPendingStickers() = runTest {
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertThat(state.recordings).isNotEmpty()
        assertThat(state.digest).isNotNull()
        assertThat(state.promises).isNotEmpty()
        assertThat(state.phrase).isNotNull()
        assertThat(state.pendingStickers).isNotEmpty()
        assertThat(state.pendingCount).isGreaterThan(0)
    }

    @Test
    fun acceptAndDeclineStickerFromPulse() = runTest {
        advanceUntilIdle()
        val pending = viewModel.uiState.value.pendingStickers
        val first = pending[0]
        val second = pending[1]

        viewModel.acceptSticker(first.id)
        advanceUntilIdle()
        viewModel.declineSticker(second.id)
        advanceUntilIdle()

        val all = stickerRepo.stickers.value
        assertThat(all.first { it.id == first.id }.status).isEqualTo(StickerStatus.ACCEPTED)
        assertThat(all.first { it.id == second.id }.status).isEqualTo(StickerStatus.DECLINED)
        assertThat(viewModel.uiState.value.pendingStickers.none { it.id == first.id || it.id == second.id }).isTrue()
    }

    @Test
    fun rateDigestPointAndTogglePromise() = runTest {
        advanceUntilIdle()
        val point = viewModel.uiState.value.digestPoints.first { it.rating == 0 }
        val promise = viewModel.uiState.value.promises.first()

        viewModel.ratePoint(point.id, 1)
        viewModel.togglePromise(promise.id)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.digestPoints.first { it.id == point.id }.rating).isEqualTo(1)
        assertThat(state.promises.first { it.id == promise.id }.fulfilled).isNotEqualTo(promise.fulfilled)

        viewModel.ratePoint(point.id, 1)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.digestPoints.first { it.id == point.id }.rating).isEqualTo(0)
    }

    @Test
    fun exportPhraseMarksExportedWithMessage() = runTest {
        advanceUntilIdle()
        viewModel.exportPhrase()
        val state = viewModel.uiState.value
        assertThat(state.exportedPhrase).isTrue()
        assertThat(state.message).contains("Quotes/")
    }

    @Test
    fun recordingDetailRenameSpeakerExportAndRetranscribe() = runTest {
        val gateway = MockTelephonyGateway(clock, AppDispatchers)
        val telephonyRepo = MockTelephonyRepository(gateway, AppDispatchers, clock)
        val detailVm = RecordingDetailViewModel(pulseRepo, telephonyRepo)
        val recordingId = MockFixtures.recordings.first().id

        detailVm.load(recordingId)
        advanceUntilIdle()
        val detail = detailVm.uiState.value.detail
        assertThat(detail).isNotNull()
        val speaker = detail!!.session.speakers.first()

        detailVm.startRename(speaker.name)
        detailVm.updateRenameDraft("Собеседник-Босс")
        detailVm.saveRename()
        advanceUntilIdle()
        assertThat(detailVm.uiState.value.detail!!.session.speakers.any { it.name == "Собеседник-Босс" }).isTrue()

        detailVm.exportToObsidian()
        assertThat(detailVm.uiState.value.exported).isTrue()
        assertThat(detailVm.uiState.value.message).contains("Экспортировано в Obsidian")

        detailVm.retranscribe()
        assertThat(detailVm.uiState.value.retranscribing).isTrue()
        advanceTimeBy(400)
        detailVm.selectTab(2)
        assertThat(detailVm.uiState.value.selectedTab).isEqualTo(2)
        advanceUntilIdle()
        assertThat(detailVm.uiState.value.retranscribed).isTrue()
        assertThat(detailVm.uiState.value.retranscribing).isFalse()
        assertThat(detailVm.uiState.value.summaryOverride).contains("RNN-T")
    }
}
