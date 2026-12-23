package com.potslab.potsy.feature.telephony

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.repositories.MockTelephonyRepository
import com.potslab.potsy.core.mock.telephony.MockTelephonyGateway
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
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
class TelephonyViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)
    private lateinit var gateway: MockTelephonyGateway
    private lateinit var repository: MockTelephonyRepository
    private lateinit var policyStorage: InMemoryScreeningPolicyStorage
    private lateinit var viewModel: TelephonyViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        gateway = MockTelephonyGateway(clock, AppDispatchers)
        repository = MockTelephonyRepository(gateway, AppDispatchers, clock)
        policyStorage = InMemoryScreeningPolicyStorage()
        viewModel = TelephonyViewModel(repository, gateway, policyStorage)
    }

    private class ThrowingConfirmRepository(private val delegate: TelephonyRepository) : TelephonyRepository by delegate {
        override suspend fun confirmCall(id: String): AppResult<CallSession> =
            throw NotImplementedError("подключить движок: SIP/VoIP (Режим A, полный дуплекс)")
    }

    private class ProdLikeGateway(private val delegate: TelephonyGateway) : TelephonyGateway by delegate {
        override val supportsIncomingSimulation: Boolean = false
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun scheduleCallAddsToScheduleAndCancelRemoves() = runTest {
        advanceUntilIdle()
        val initial = viewModel.uiState.value.schedules.size

        viewModel.updateScheduleContact("Мария, «Пряный»")
        viewModel.updateSchedulePhone("+7 (495) 120-20-20")
        viewModel.updateScheduleGoal("Подтвердить столик на 20:00")
        viewModel.setScheduleWhenByIndex(2)
        viewModel.setScheduleRepeatByIndex(0)
        viewModel.setScheduleLimitByIndex(1)
        viewModel.createSchedule()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.schedules).hasSize(initial + 1)
        val created = state.schedules.first { it.goal == "Подтвердить столик на 20:00" }
        assertThat(created.contactName).isEqualTo("Мария, «Пряный»")
        assertThat(created.repeatRule).isNull()
        assertThat(state.scheduleContact).isEmpty()

        viewModel.cancelSchedule(created.id)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.schedules.none { it.id == created.id }).isTrue()
    }

    @Test
    fun prepareThenConfirmStartsOutgoingAiCall() = runTest {
        advanceUntilIdle()
        viewModel.updateDraftName("Мария, «Пряный»")
        viewModel.updateDraftPhone("+7 (495) 120-20-20")
        viewModel.updateDraftGoal("Забронировать столик")
        viewModel.prepareCall()
        advanceUntilIdle()

        val preview = viewModel.uiState.value.outgoingPreview
        assertThat(preview).isNotNull()
        assertThat(preview!!.party.name).isEqualTo("Мария, «Пряный»")

        viewModel.confirmCall()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.outgoingPreview).isNull()
        assertThat(viewModel.uiState.value.active).isNotNull()
        assertThat(viewModel.uiState.value.draftContactName).isEmpty()
    }

    @Test
    fun busyAutoAnswerPersistsGreeting() = runTest {
        advanceUntilIdle()
        viewModel.updateGreeting("Здравствуйте! Это цифровой ассистент Алексея.")
        viewModel.setBusy(true)
        advanceUntilIdle()

        assertThat(viewModel.uiState.value.busyEnabled).isTrue()
        assertThat(viewModel.uiState.value.secretary.busyAutoAnswerEnabled).isTrue()
        assertThat(viewModel.uiState.value.secretary.greetingTemplate).contains("цифровой ассистент")
    }

    @Test
    fun audioRouteSelectionChangesActiveCallRoute() = runTest {
        advanceUntilIdle()
        viewModel.updateDraftName("Мария, «Пряный»")
        viewModel.updateDraftGoal("Забронировать столик")
        viewModel.prepareCall()
        advanceUntilIdle()
        viewModel.confirmCall()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.active?.audioRoute).isEqualTo(AudioRoute.ESP32_HANDSFREE)

        viewModel.setAudioRouteByIndex(0)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.active?.audioRoute).isEqualTo(AudioRoute.PHONE_MIC)
        assertThat(viewModel.uiState.value.active?.handsfree).isFalse()

        viewModel.setAudioRouteByIndex(2)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.active?.audioRoute).isEqualTo(AudioRoute.BT_HEADSET)
        assertThat(viewModel.uiState.value.message).contains("BT-гарнитура")

        viewModel.setAudioRouteByIndex(1)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.active?.audioRoute).isEqualTo(AudioRoute.ESP32_HANDSFREE)
        assertThat(viewModel.uiState.value.active?.handsfree).isTrue()
    }

    @Test
    fun modeSelectionAndContactSearchUpdateState() = runTest {
        advanceUntilIdle()
        viewModel.selectMode(CallMode.SIM_SCREENING)
        assertThat(viewModel.uiState.value.selectedMode).isEqualTo(CallMode.SIM_SCREENING)

        viewModel.updateContactQuery("Мария")
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.filteringContacts.any { it.name.contains("Мария") }).isTrue()

        viewModel.simulateIncomingCall()
        advanceUntilIdle()
        val state = viewModel.uiState.value
        assertThat(state.incoming != null || state.active != null).isTrue()
        assertThat(state.supportsSimulation).isTrue()
    }

    @Test
    fun `screening lists are saved to storage and restored by a new view model`() = runTest {
        advanceUntilIdle()
        viewModel.updateBlacklistDraft("+7 (926) 111-22-33")
        viewModel.addToBlacklist()
        viewModel.updateWhitelistDraft("+7 (495) 120-20-20")
        viewModel.addToWhitelist()
        viewModel.setUnknownCallerPolicyByIndex(UnknownCallerPolicy.REJECT.ordinal)
        advanceUntilIdle()

        val saved = policyStorage.load()
        assertThat(saved.blacklist).containsExactly("+7 (926) 111-22-33")
        assertThat(saved.whitelist).containsExactly("+7 (495) 120-20-20")
        assertThat(saved.unknownCallerPolicy).isEqualTo(UnknownCallerPolicy.REJECT)
        assertThat(viewModel.uiState.value.screeningPolicy).isEqualTo(saved)

        val recreated = TelephonyViewModel(repository, gateway, policyStorage)
        advanceUntilIdle()
        assertThat(recreated.uiState.value.screeningPolicy.blacklist).containsExactly("+7 (926) 111-22-33")

        recreated.removeFromBlacklist("+7 (926) 111-22-33")
        advanceUntilIdle()
        assertThat(policyStorage.load().blacklist).isEmpty()
    }

    @Test
    fun `sim selected mode travels into call draft and confirm keeps audio on user side`() = runTest {
        advanceUntilIdle()
        viewModel.selectMode(CallMode.SIM_SCREENING)
        viewModel.updateDraftName("Мария, «Пряный»")
        viewModel.updateDraftPhone("+7 (495) 120-20-20")
        viewModel.updateDraftGoal("Забронировать столик")
        viewModel.prepareCall()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.outgoingPreview?.mode).isEqualTo(CallMode.SIM_SCREENING)

        viewModel.confirmCall()
        advanceUntilIdle()
        val active = viewModel.uiState.value.active
        assertThat(active).isNotNull()
        assertThat(active!!.mode).isEqualTo(CallMode.SIM_SCREENING)
        assertThat(active.state).isEqualTo(CallState.ACTIVE_USER)
        assertThat(active.audioRoute).isEqualTo(AudioRoute.PHONE_MIC)
        assertThat(active.recorded).isFalse()
    }

    @Test
    fun `sip engine NotImplementedError is reported as message instead of crashing`() = runTest {
        val vm = TelephonyViewModel(ThrowingConfirmRepository(repository), gateway, policyStorage)
        advanceUntilIdle()
        vm.updateDraftName("Мария, «Пряный»")
        vm.updateDraftGoal("Забронировать столик")
        vm.prepareCall()
        advanceUntilIdle()
        assertThat(vm.uiState.value.outgoingPreview).isNotNull()

        vm.confirmCall()
        advanceUntilIdle()
        val state = vm.uiState.value
        assertThat(state.message).contains("VoIP-звонки в этой сборке недоступны")
        assertThat(state.message).doesNotContain("NotImplementedError")
        assertThat(state.active).isNull()
    }

    @Test
    fun `prod-like gateway hides simulation and simulator call reports real source`() = runTest {
        val vm = TelephonyViewModel(repository, ProdLikeGateway(gateway), policyStorage)
        advanceUntilIdle()
        assertThat(vm.uiState.value.supportsSimulation).isFalse()
        vm.simulateIncomingCall()
        advanceUntilIdle()
        assertThat(vm.uiState.value.message).contains("скрининг звонков")
        assertThat(vm.uiState.value.message).doesNotContain("prod")
        assertThat(vm.uiState.value.incoming).isNull()
    }
}
