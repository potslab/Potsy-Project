package com.potslab.potsy.feature.companion

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.mock.companion.MockCompanionBleClient
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.mock.repositories.MockCompanionRepository
import com.potslab.potsy.core.model.CompanionButton
import com.potslab.potsy.core.model.CompanionButtonAction
import com.potslab.potsy.core.model.CompanionButtonProfile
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
class CompanionViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val clock = FixedClockProvider(MockFixtures.BASE_EPOCH_MS)
    private lateinit var ble: MockCompanionBleClient
    private lateinit var viewModel: CompanionViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        ble = MockCompanionBleClient(clock, AppDispatchers)
        viewModel = CompanionViewModel(MockCompanionRepository(ble, clock), ble)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun scanAndPairWithSixDigitCode() = runTest {
        advanceUntilIdle()
        viewModel.startScan()
        advanceUntilIdle()
        val candidate = viewModel.uiState.value.scanResults.first()

        viewModel.beginPair(candidate.id)
        viewModel.updatePairingCode("12ab3456")
        assertThat(viewModel.uiState.value.pairingCode).isEqualTo("123456")
        viewModel.submitPair()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.device?.paired).isTrue()
        assertThat(state.pairingTargetId).isNull()
        assertThat(state.message).contains("Спаривание успешно")
    }

    @Test
    fun wrongCodeLengthIsRejected() = runTest {
        advanceUntilIdle()
        val candidate = viewModel.uiState.value.scanResults.first()
        viewModel.beginPair(candidate.id)
        viewModel.updatePairingCode("123")
        viewModel.submitPair()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.message).contains("6 цифр")
    }

    @Test
    fun profileBrightnessAndActionAssignmentUpdateState() = runTest {
        advanceUntilIdle()
        viewModel.selectButtonProfile(CompanionButtonProfile.TOUCH_ONE_BUTTON)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.buttonProfile).isEqualTo(CompanionButtonProfile.TOUCH_ONE_BUTTON)

        viewModel.setBrightness(5)
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.brightness).isEqualTo(5)

        viewModel.assignAction(CompanionButton.UP, CompanionButtonAction.CALL_ANSWER)
        assertThat(viewModel.uiState.value.buttonActions[CompanionButton.UP]).isEqualTo(CompanionButtonAction.CALL_ANSWER)
    }

    @Test
    fun incomingCallNotificationUpdatesDevicePreview() = runTest {
        advanceUntilIdle()
        viewModel.notifyIncomingCallOnDevice()
        advanceUntilIdle()

        val preview = viewModel.uiState.value.preview
        assertThat(preview.callParty).contains("Курьер")
        assertThat(preview.callState).isNotNull()
        assertThat(viewModel.uiState.value.message).contains("Звонок показан")
    }

    @Test
    fun pairingModeAcceptsSixDigitCodeAndLinksDevice() = runTest {
        advanceUntilIdle()
        viewModel.startPairingMode()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.pairingMode).isTrue()
        assertThat(viewModel.uiState.value.message).contains("Введите код с экрана устройства")

        viewModel.updatePairingCode("123456")
        viewModel.submitPairingCode()
        advanceUntilIdle()

        val state = viewModel.uiState.value
        assertThat(state.pairingMode).isFalse()
        assertThat(state.device?.paired).isTrue()
        val log = state.eventLog.joinToString("\n")
        assertThat(log).contains("Спаривание: код 123456")
        assertThat(log).contains("Подключено: cube-01")
    }

    @Test
    fun pairingModeRejectsShortCodeAndPermissionDenialShowsError() = runTest {
        advanceUntilIdle()
        viewModel.startPairingMode()
        advanceUntilIdle()
        viewModel.updatePairingCode("123")
        viewModel.submitPairingCode()
        advanceUntilIdle()
        assertThat(viewModel.uiState.value.message).contains("6 цифр")

        viewModel.cancelPairingMode()
        assertThat(viewModel.uiState.value.pairingMode).isFalse()
        viewModel.onBlePermissionsDenied()
        assertThat(viewModel.uiState.value.message).contains("разрешения Bluetooth")
    }
}
