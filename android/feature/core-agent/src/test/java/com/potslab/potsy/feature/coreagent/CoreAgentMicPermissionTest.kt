package com.potslab.potsy.feature.coreagent

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.MicPermissionGate
import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.mock.agent.MockAgentOrchestrator
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.repositories.MockAgentRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.PttPhase
import com.potslab.potsy.core.model.VoicePttState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
class CoreAgentMicPermissionTest {

    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)

    private class FakeVoicePtt : VoicePttController {
        private val _state = MutableStateFlow(VoicePttState(phase = PttPhase.IDLE, voiceReady = true))
        private val _levels = MutableStateFlow(AudioLevel.Silent)
        override val state: StateFlow<VoicePttState> = _state
        override val levels: StateFlow<AudioLevel> = _levels
        var presses = 0
        var releases = 0
        var refreshes = 0

        override fun press() {
            presses++
        }

        override fun release() {
            releases++
        }

        override fun cancel() = Unit

        override fun refresh() {
            refreshes++
        }
    }

    private class FakeMicPermissionGate(var granted: Boolean) : MicPermissionGate {
        override fun hasRecordAudioPermission(): Boolean = granted
    }

    private lateinit var voice: FakeVoicePtt
    private lateinit var gate: FakeMicPermissionGate

    private fun buildViewModel(): CoreAgentViewModel {
        val aiHub =
            MockAiHubRepository(
                catalog = MockModelCatalogRepository(clock, AppDispatchers),
                clock = clock,
                dispatchers = AppDispatchers,
            )
        return CoreAgentViewModel(
            repository = MockAgentRepository(clock),
            orchestrator = MockAgentOrchestrator(clock, MockAgentRepository(clock)),
            aiHub = aiHub,
            stickerRepository = MockStickerRepository(clock),
            voicePtt = voice,
            micPermission = gate,
        )
    }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        voice = FakeVoicePtt()
        gate = FakeMicPermissionGate(granted = false)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun realVoiceStartsNotReadyUntilControllerReports() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        // До первого ответа контроллера док PTT в prod не должен быть enabled.
        assertThat(viewModel.uiState.value.voiceReady).isFalse()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.voiceReady).isTrue()
    }

    @Test
    fun deniedPermissionShowsUserTextAndDoesNotPress() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onPttStart()
        advanceUntilIdle()

        assertThat(voice.presses).isEqualTo(0)
        assertThat(viewModel.uiState.value.micPermissionPending).isTrue()

        viewModel.onMicPermissionResult(granted = false)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(voice.presses).isEqualTo(0)
        assertThat(state.micPermissionPending).isFalse()
        assertThat(state.error).isNotNull()
        assertThat(state.error).contains("микрофон")
        assertThat(state.error).doesNotContain("NotImplemented")
        assertThat(state.error).doesNotContain("SafeStorage")
        assertThat(state.error).doesNotContain("Exception")
    }

    @Test
    fun grantedPermissionStartsPtt() = runTest(dispatcher) {
        gate.granted = true
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onPttStart()
        advanceUntilIdle()

        assertThat(voice.presses).isEqualTo(1)
        assertThat(viewModel.uiState.value.micPermissionPending).isFalse()
        assertThat(viewModel.uiState.value.error).isNull()
    }

    @Test
    fun grantAfterReleaseDoesNotPressAndShowsHoldHint() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        // Нажатие PTT на свежей установке: диалог разрешений отменяет жест удержания.
        viewModel.onPttStart()
        advanceUntilIdle()
        assertThat(voice.presses).isEqualTo(0)
        assertThat(viewModel.uiState.value.micPermissionPending).isTrue()

        viewModel.onPttRelease()
        gate.granted = true
        viewModel.onMicPermissionResult(granted = true)
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(voice.presses).isEqualTo(0)
        assertThat(state.micPermissionPending).isFalse()
        assertThat(state.error).isNull()
        assertThat(state.statusNote).contains("удерживайте")
        assertThat(state.voiceDockNotice).contains("удерживайте")
        assertThat(state.statusNote).doesNotContain("NotImplemented")
        assertThat(state.statusNote).doesNotContain("SafeStorage")
    }

    @Test
    fun nextHoldAfterGrantStartsPttWithoutDialog() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onPttStart()
        advanceUntilIdle()
        viewModel.onPttRelease()
        gate.granted = true
        viewModel.onMicPermissionResult(granted = true)
        advanceUntilIdle()
        assertThat(voice.presses).isEqualTo(0)

        // Следующее полное удержание стартует PTT без повторного запроса права.
        viewModel.onPttStart()
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertThat(voice.presses).isEqualTo(1)
        assertThat(state.micPermissionPending).isFalse()
        assertThat(state.voiceDockNotice).isNull()
        assertThat(state.statusNote).isNull()

        viewModel.onPttRelease()
        advanceUntilIdle()
        assertThat(voice.releases).isEqualTo(2)
    }

    @Test
    fun holdingThroughGrantStartsPtt() = runTest(dispatcher) {
        val viewModel = buildViewModel()
        advanceUntilIdle()

        viewModel.onPttStart()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.micPermissionPending).isTrue()

        // Кнопка всё ещё удерживается к моменту ответа диалога — можно начинать запись.
        gate.granted = true
        viewModel.onMicPermissionResult(granted = true)
        advanceUntilIdle()

        assertThat(voice.presses).isEqualTo(1)
        assertThat(viewModel.uiState.value.error).isNull()
        viewModel.onPttRelease()
        advanceUntilIdle()
        assertThat(voice.releases).isEqualTo(1)
    }
}
