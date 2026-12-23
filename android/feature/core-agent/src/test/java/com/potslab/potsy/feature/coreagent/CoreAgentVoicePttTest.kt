package com.potslab.potsy.feature.coreagent

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.mock.agent.MockAgentOrchestrator
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.repositories.MockAgentRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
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
class CoreAgentVoicePttTest {

    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)

    private class FakeVoicePtt : VoicePttController {
        private val _state = MutableStateFlow(VoicePttState())
        private val _levels = MutableStateFlow(AudioLevel.Silent)
        override val state: StateFlow<VoicePttState> = _state
        override val levels: StateFlow<AudioLevel> = _levels
        var presses = 0
        var releases = 0
        var cancels = 0
        var refreshes = 0

        override fun press() {
            presses++
        }

        override fun release() {
            releases++
        }

        override fun cancel() {
            cancels++
        }

        override fun refresh() {
            refreshes++
        }

        fun emit(state: VoicePttState) {
            _state.value = state
        }
    }

    private lateinit var voice: FakeVoicePtt
    private lateinit var viewModel: CoreAgentViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val aiHub =
            MockAiHubRepository(
                catalog = MockModelCatalogRepository(clock, AppDispatchers),
                clock = clock,
                dispatchers = AppDispatchers,
            )
        voice = FakeVoicePtt()
        viewModel =
            CoreAgentViewModel(
                repository = MockAgentRepository(clock),
                orchestrator = MockAgentOrchestrator(clock, MockAgentRepository(clock)),
                aiHub = aiHub,
                stickerRepository = MockStickerRepository(clock),
                voicePtt = voice,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun prodPttDrivesRealControllerAndMapsPhasesToAvatar() = runTest(dispatcher) {
        advanceUntilIdle()
        viewModel.onPttStart()
        assertThat(voice.presses).isEqualTo(1)
        // Реальный контроллер не запускает mock-сценарий с VOICE_PROMPT.
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.messages.none { it.text == CoreAgentUiState.VOICE_PROMPT }).isTrue()

        voice.emit(VoicePttState(phase = PttPhase.LISTENING, notice = "Слушаю…"))
        advanceUntilIdle()
        var state = viewModel.uiState.value
        assertThat(state.pttActive).isTrue()
        assertThat(state.avatarState).isEqualTo(AvatarState.LISTENING)
        assertThat(state.statusNote).isEqualTo("Слушаю…")

        viewModel.onPttRelease()
        assertThat(voice.releases).isEqualTo(1)

        voice.emit(VoicePttState(phase = PttPhase.THINKING, notice = "Думаю…"))
        advanceUntilIdle()
        state = viewModel.uiState.value
        assertThat(state.pttActive).isFalse()
        assertThat(state.avatarState).isEqualTo(AvatarState.THINKING)
        assertThat(state.statusNote).isEqualTo("Думаю…")

        voice.emit(VoicePttState(phase = PttPhase.SPEAKING, notice = "Отвечаю…"))
        advanceUntilIdle()
        state = viewModel.uiState.value
        assertThat(state.avatarState).isEqualTo(AvatarState.SPEAKING)
        assertThat(state.statusNote).isEqualTo("Отвечаю…")

        voice.emit(VoicePttState(phase = PttPhase.IDLE))
        advanceUntilIdle()
        state = viewModel.uiState.value
        assertThat(state.avatarState).isEqualTo(AvatarState.IDLE)
        assertThat(state.pttActive).isFalse()
        assertThat(state.statusNote).isNull()
        assertThat(state.error).isNull()
    }

    @Test
    fun notConfiguredVoiceIsDisabledWithHintAndDoesNotPress() = runTest(dispatcher) {
        voice.emit(
            VoicePttState(
                phase = PttPhase.IDLE,
                voiceReady = false,
                notice = "Настройте STT и TTS в AI Hub",
            )
        )
        advanceUntilIdle()

        var state = viewModel.uiState.value
        assertThat(state.voiceReady).isFalse()
        assertThat(state.statusNote).isEqualTo("Настройте STT и TTS в AI Hub")

        val refreshesBefore = voice.refreshes
        viewModel.onPttStart()
        assertThat(voice.presses).isEqualTo(0)
        assertThat(voice.refreshes).isGreaterThan(refreshesBefore)
        state = viewModel.uiState.value
        assertThat(state.statusNote).isEqualTo("Настройте STT и TTS в AI Hub")
        assertThat(state.error).isNull()
    }

    @Test
    fun errorPhaseSurfacesUserFacingErrorAndOfflineAvatar() = runTest(dispatcher) {
        val message = "Не удалось распознать речь — попробуйте ещё раз"
        voice.emit(VoicePttState(phase = PttPhase.ERROR, error = message))
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.avatarState).isEqualTo(AvatarState.OFFLINE_ERROR)
        assertThat(state.pttActive).isFalse()
        assertThat(state.error).isEqualTo(message)
        assertThat(state.error).doesNotContain("NotImplemented")
    }

    @Test
    fun configuredVoiceKeepsPttEnabledAfterRefresh() = runTest(dispatcher) {
        voice.emit(VoicePttState(phase = PttPhase.IDLE, voiceReady = true, notice = null))
        advanceUntilIdle()

        val before = voice.refreshes
        viewModel.onPttStart()
        assertThat(voice.presses).isEqualTo(1)
        assertThat(voice.refreshes).isAtLeast(before)
    }
}
