package com.potslab.potsy.feature.pulse

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.MicPermissionGate
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.repositories.MockPulseRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AudioPipelineState
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.RecordingSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PulseCaptureControlTest {

    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)

    private class FakeAudioPipeline : AudioPipelineService {
        private val _state = MutableStateFlow(AudioPipelineState())
        private val _levels = MutableStateFlow(AudioLevel.Silent)
        private val _events = MutableSharedFlow<CaptureEvent>(extraBufferCapacity = 16)
        override val state: StateFlow<AudioPipelineState> = _state
        override val recentLevels: StateFlow<AudioLevel> = _levels
        override val events: Flow<CaptureEvent> = _events
        val startedSources = mutableListOf<RecordingSource>()
        var stops = 0

        override fun startCapture(source: RecordingSource) {
            startedSources += source
            _state.value = _state.value.copy(running = true, source = source)
        }

        override fun stopCapture() {
            stops++
            _state.value = _state.value.copy(running = false)
        }

        fun send(event: CaptureEvent) {
            _events.tryEmit(event)
        }
    }

    private class FakeMicGate(var granted: Boolean) : MicPermissionGate {
        override fun hasRecordAudioPermission(): Boolean = granted
    }

    private lateinit var pipeline: FakeAudioPipeline
    private lateinit var gate: FakeMicGate

    private fun buildViewModel(): PulseViewModel =
        PulseViewModel(
            pulseRepository = MockPulseRepository(clock, AppDispatchers),
            stickerRepository = MockStickerRepository(clock),
            audioPipeline = pipeline,
            micPermission = gate,
        )

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        pipeline = FakeAudioPipeline()
        gate = FakeMicGate(granted = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun captureStartStopTracksStateAndEvents() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onToggleCapture()
        advanceUntilIdle()

        assertThat(pipeline.startedSources).containsExactly(RecordingSource.PHONE)
        assertThat(viewModel.uiState.value.captureRunning).isTrue()
        assertThat(viewModel.uiState.value.captureError).isNull()

        pipeline.send(CaptureEvent.Started("rec_1", RecordingSource.PHONE))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.captureNotice).isEqualTo("Идёт запись…")

        pipeline.send(CaptureEvent.VaultSaved("Transcripts/rec_1.md"))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.captureNotice).isEqualTo("Запись сохранена")

        pipeline.send(CaptureEvent.Stopped("rec_1", 4_000))
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.captureNotice).isEqualTo("Запись сохранена")

        viewModel.onToggleCapture()
        advanceUntilIdle()
        assertThat(pipeline.stops).isEqualTo(1)
    }

    @Test
    fun captureErrorSurfacesUserText() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onToggleCapture()
        advanceUntilIdle()
        pipeline.send(CaptureEvent.Error("Не удалось сохранить запись — попробуйте ещё раз"))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.captureError).isEqualTo("Не удалось сохранить запись — попробуйте ещё раз")
        assertThat(state.captureError).doesNotContain("NotImplemented")
    }

    @Test
    fun deniedPermissionDoesNotStartCaptureAndShowsUserText() = runTest(dispatcher) {
        gate.granted = false
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onToggleCapture()
        advanceUntilIdle()

        assertThat(pipeline.startedSources).isEmpty()
        assertThat(viewModel.uiState.value.micPermissionPending).isTrue()

        viewModel.onMicPermissionResult(granted = false)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(pipeline.startedSources).isEmpty()
        assertThat(state.micPermissionPending).isFalse()
        assertThat(state.captureError).contains("микрофон")
        assertThat(state.captureError).doesNotContain("Exception")
    }

    @Test
    fun grantedDialogStartsCapture() = runTest(dispatcher) {
        gate.granted = false
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onToggleCapture()
        advanceUntilIdle()
        assertThat(pipeline.startedSources).isEmpty()
        assertThat(viewModel.uiState.value.micPermissionPending).isTrue()

        viewModel.onMicPermissionResult(granted = true)
        advanceUntilIdle()

        assertThat(pipeline.startedSources).containsExactly(RecordingSource.PHONE)
        assertThat(viewModel.uiState.value.micPermissionPending).isFalse()
        assertThat(viewModel.uiState.value.captureError).isNull()
    }
}
