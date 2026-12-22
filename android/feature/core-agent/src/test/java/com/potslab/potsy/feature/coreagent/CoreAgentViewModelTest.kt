package com.potslab.potsy.feature.coreagent

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.mock.agent.MockAgentOrchestrator
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.repositories.MockAgentRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.StickerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CoreAgentViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)

    private lateinit var viewModel: CoreAgentViewModel
    private lateinit var agentRepository: MockAgentRepository
    private lateinit var aiHub: MockAiHubRepository
    private lateinit var stickerRepository: MockStickerRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        agentRepository = MockAgentRepository(clock)
        aiHub =
            MockAiHubRepository(
                catalog = MockModelCatalogRepository(clock, AppDispatchers),
                clock = clock,
                dispatchers = AppDispatchers,
            )
        stickerRepository = MockStickerRepository(clock)
        viewModel =
            CoreAgentViewModel(
                repository = agentRepository,
                orchestrator = MockAgentOrchestrator(clock, agentRepository),
                aiHub = aiHub,
                stickerRepository = stickerRepository,
            )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun sendingTextAppendsUserMessageAndStreamsAgentReply() = runTest(dispatcher) {
        viewModel.updateInput("Что важного было сегодня?")
        viewModel.send()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.input).isEmpty()
        assertThat(state.sending).isFalse()
        assertThat(state.avatarState).isEqualTo(AvatarState.IDLE)
        val user = state.messages.lastOrNull { it.text == "Что важного было сегодня?" }
        assertThat(user).isNotNull()
        val reply = state.messages.last()
        assertThat(reply.turnId).startsWith("turn_")
        assertThat(reply.text).contains("Разобрал запрос")
        assertThat(reply.isStreaming).isFalse()
        assertThat(reply.source).isEqualTo(AgentSource.LOCAL)
        assertThat(state.traces.any { it.name == "search_transcripts" }).isTrue()
        assertThat(state.traces.any { it.name == "vault_read_note" }).isTrue()
    }

    @Test
    fun callScenarioProducesPendingPreviewAndConfirmationClearsIt() = runTest(dispatcher) {
        viewModel.send("Закажи столик в Пряном на 20:00")
        advanceUntilIdle()

        val pending = viewModel.uiState.value.pendingCall
        assertThat(pending).isNotNull()
        assertThat(pending!!.draft.contactName).contains("Пряный")
        assertThat(viewModel.uiState.value.artifacts.any { it.title.contains("План звонка") }).isTrue()
        assertThat(viewModel.uiState.value.proposals).isNotEmpty()

        viewModel.confirmCall()
        advanceUntilIdle()

        val after = viewModel.uiState.value
        assertThat(after.pendingCall).isNull()
        assertThat(after.traces.any { it.name == "phone_confirm_call" && it.status.name == "SUCCEEDED" }).isTrue()
        assertThat(after.messages.last().text).contains("Подтверждаю звонок")
    }

    @Test
    fun cancellingCallPreviewDropsItWithoutSending() = runTest(dispatcher) {
        viewModel.send("Закажи столик в Пряном")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.pendingCall).isNotNull()

        viewModel.cancelCall()

        assertThat(viewModel.uiState.value.pendingCall).isNull()
        assertThat(viewModel.uiState.value.statusNote).contains("отменён")
    }

    @Test
    fun selectingRoutingProfilePersistsToAiHub() = runTest(dispatcher) {
        viewModel.selectProfile(RoutingProfile.AIR_GAP)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.profile).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(aiHub.routingProfile.value).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(aiHub.mainLlmConfig.value.routingProfile).isEqualTo(RoutingProfile.AIR_GAP)

        viewModel.selectProfile(RoutingProfile.CLOUD_LOCAL)
        advanceUntilIdle()
        assertThat(aiHub.routingProfile.value).isEqualTo(RoutingProfile.CLOUD_LOCAL)
    }

    @Test
    fun pttHoldMovesAvatarListeningThenThinkingThenSpeakingAndBackToIdle() = runTest(dispatcher) {
        viewModel.onPttStart()
        assertThat(viewModel.uiState.value.avatarState).isEqualTo(AvatarState.LISTENING)
        assertThat(viewModel.uiState.value.pttActive).isTrue()

        viewModel.onPttRelease()
        assertThat(viewModel.uiState.value.pttActive).isFalse()
        assertThat(viewModel.uiState.value.avatarState).isEqualTo(AvatarState.THINKING)

        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertThat(state.avatarState).isEqualTo(AvatarState.IDLE)
        assertThat(state.pendingCall).isNotNull()
        assertThat(state.messages.any { it.text == CoreAgentUiState.VOICE_PROMPT }).isTrue()
    }

    @Test
    fun contextChipsArePassedIntoRequestAndStored() = runTest(dispatcher) {
        viewModel.toggleChip("chip_vault")
        assertThat(viewModel.uiState.value.selectedChipIds).contains("chip_vault")

        viewModel.send("Сравни локальные модели")
        advanceUntilIdle()

        val artifact = viewModel.uiState.value.artifacts.firstOrNull { it.title.contains("Сравнение") }
        assertThat(artifact).isNotNull()
        assertThat(artifact!!.markdown).contains("| Модель |")
        assertThat(viewModel.uiState.value.traces.any { it.name == "vault_search" }).isTrue()
    }

    @Test
    fun proposalCanBeAcceptedIntoStickerRepository() = runTest(dispatcher) {
        viewModel.send("Напомни про молоко")
        advanceUntilIdle()
        val proposal = viewModel.uiState.value.proposals.firstOrNull()
        assertThat(proposal).isNotNull()

        viewModel.acceptProposal(proposal!!)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.proposals.none { it.id == proposal.id }).isTrue()
        val stored = stickerRepository.stickers.value.firstOrNull { it.title == proposal.title }
        assertThat(stored).isNotNull()
        assertThat(stored!!.status).isEqualTo(StickerStatus.PENDING)
    }

    @Test
    fun sourceLabelMapsLocalAndCloud() {
        assertThat(agentSourceLabel(AgentSource.LOCAL)).isEqualTo("LOCAL • LiteRT")
        assertThat(agentSourceLabel(AgentSource.CLOUD)).isEqualTo("CLOUD • OpenAI")
        assertThat(agentSourceLabel(null)).isEqualTo("LOCAL • LiteRT")
    }

    @Test
    fun cancelledTurnResetsSendingState() = runTest(dispatcher) {
        var turnJob: Job? = null
        val orchestrator =
            object : AgentOrchestrator {
                override fun send(text: String, chips: List<ContextChip>): Flow<AgentEvent> =
                    flow {
                        turnJob = currentCoroutineContext()[Job]
                        emit(
                            AgentEvent.CallPreview(
                                turnId = "turn_evt",
                                draft = CallDraft(id = "draft_1", contactName = "Пряный", goal = "Бронь"),
                                confirmationId = "conf_1",
                            )
                        )
                        awaitCancellation()
                    }

                override fun confirmTool(callId: String): Flow<AgentEvent> = emptyFlow()

                override fun cancelTurn(turnId: String) {
                    turnJob?.cancel()
                }

                override fun askAbout(recordingId: String): Flow<AgentEvent> = emptyFlow()
            }
        val vm =
            CoreAgentViewModel(
                repository = agentRepository,
                orchestrator = orchestrator,
                aiHub = aiHub,
                stickerRepository = stickerRepository,
            )

        vm.send("Закажи столик")
        advanceUntilIdle()
        assertThat(vm.uiState.value.sending).isTrue()
        assertThat(vm.uiState.value.pendingCall).isNotNull()

        vm.cancelCall()
        advanceUntilIdle()

        assertThat(vm.uiState.value.pendingCall).isNull()
        assertThat(vm.uiState.value.sending).isFalse()
        assertThat(vm.uiState.value.avatarState).isEqualTo(AvatarState.IDLE)
    }
}
