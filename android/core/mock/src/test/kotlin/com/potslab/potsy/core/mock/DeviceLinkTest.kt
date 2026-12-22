package com.potslab.potsy.core.mock

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.mock.companion.MockCompanionBleClient
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.mock.repositories.MockCompanionRepository
import com.potslab.potsy.core.mock.repositories.MockTelephonyRepository
import com.potslab.potsy.core.mock.telephony.MockTelephonyGateway
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleFrameCodec
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.ChatStreamFrame
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.StickerAlertFrame
import com.potslab.potsy.core.model.UiStateFrame
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MockCompanionBleClientTest {

    @Test
    fun `pair rejects bad code and links device on six digits`() =
        runTest {
            val ble = MockCompanionBleClient(testClock(), TestDispatchers(UnconfinedTestDispatcher(testScheduler)))
            val wrong = ble.pair("zheng-01", "12ab")
            assertThat(wrong).isInstanceOf(AppResult.Error::class.java)
            assertThat(ble.state.value).isEqualTo(CompanionLinkState.LINKED)

            val paired = ble.pair("zheng-01", "123456")
            assertThat(paired).isInstanceOf(AppResult.Success::class.java)
            assertThat((paired as AppResult.Success).value.id).isEqualTo("zheng-01")
            assertThat(ble.state.value).isEqualTo(CompanionLinkState.LINKED)
            assertThat(ble.device.value?.name).isEqualTo("Potsy Zhengchen")
            assertThat(ble.pair("unknown", "123456")).isInstanceOf(AppResult.Error::class.java)
        }

    @Test
    fun `scan returns devices and forget clears link`() =
        runTest {
            val ble = MockCompanionBleClient(testClock(), TestDispatchers(UnconfinedTestDispatcher(testScheduler)))
            val devices = ble.scan()
            assertThat(devices.map { it.id }).containsExactly("cube-01", "zheng-01")
            ble.forget()
            assertThat(ble.device.value).isNull()
            assertThat(ble.state.value).isEqualTo(CompanionLinkState.OFFLINE)
        }

    @Test
    fun `sendChat sends framed JSON over CHAT_STREAM`() =
        runTest {
            val ble = MockCompanionBleClient(testClock(), TestDispatchers(UnconfinedTestDispatcher(testScheduler)))
            ble.sendChat("Привет с телефона", fromUser = true)
            val frame = ble.sentFrames.single()
            assertThat(frame.characteristic).isEqualTo(BleCharacteristic.CHAT_STREAM)
            val decoded = BleFrameCodec.decodeJsonFrame<ChatStreamFrame>(frame.payload)
            assertThat(decoded.type).isEqualTo(ChatStreamFrame.TYPE_USER)
            assertThat(decoded.text).isEqualTo("Привет с телефона")
            assertThat(ble.lastPreview.value.lastChatText).isEqualTo("Привет с телефона")

            ble.sendChat("Ответ агента")
            assertThat(BleFrameCodec.decodeJsonFrame<ChatStreamFrame>(ble.sentFrames.last().payload).type)
                .isEqualTo(ChatStreamFrame.TYPE_DELTA)
        }

    @Test
    fun `sendStickerAlert increments badge and encodes sticker frame`() =
        runTest {
            val ble = MockCompanionBleClient(testClock(), TestDispatchers(UnconfinedTestDispatcher(testScheduler)))
            val sticker = MockFixtures.stickers.first()
            val badgeBefore = ble.lastPreview.value.stickerBadge
            ble.sendStickerAlert(sticker)
            val frame = ble.sentFrames.last()
            assertThat(frame.characteristic).isEqualTo(BleCharacteristic.STICKER_ALERT)
            val decoded = BleFrameCodec.decodeJsonFrame<StickerAlertFrame>(frame.payload)
            assertThat(decoded.id).isEqualTo(sticker.id)
            assertThat(decoded.actions).containsExactly("accept", "decline")
            assertThat(ble.lastPreview.value.stickerBadge).isEqualTo(badgeBefore + 1)
            assertThat(ble.lastPreview.value.screen).isEqualTo("stickers")
        }

    @Test
    fun `sendUiState and sendCallState update preview and encode UI_STATE`() =
        runTest {
            val ble = MockCompanionBleClient(testClock(), TestDispatchers(UnconfinedTestDispatcher(testScheduler)))
            ble.sendUiState(ble.lastPreview.value.copy(title = "Агент", subtitle = "Слушаю"))
            val uiFrame = ble.sentFrames.last()
            assertThat(uiFrame.characteristic).isEqualTo(BleCharacteristic.UI_STATE)
            val decoded = BleFrameCodec.decodeJsonFrame<UiStateFrame>(uiFrame.payload)
            assertThat(decoded.title).isEqualTo("Агент")
            assertThat(decoded.fw).isEqualTo(PotsyGatt.FIRMWARE_VERSION)

            ble.sendCallState(SystemFixtures.activeRestaurantCall)
            val callFrames = ble.sentFrames.drop(ble.sentFrames.size - 2)
            assertThat(callFrames.map { it.characteristic })
                .containsExactly(BleCharacteristic.CTRL_EVENTS, BleCharacteristic.UI_STATE).inOrder()
            val ctrl = BleFrameCodec.decodeCtrl(callFrames.first().payload)
            assertThat(ctrl.opcode).isEqualTo(PotsyGatt.Opcodes.CALL_STATE)
            val msg = com.potslab.potsy.core.model.CallStateMsg.decode(ctrl.args)
            assertThat(msg.state).isEqualTo(PotsyGatt.CallStateWire.ACTIVE_AGENT)
            assertThat(msg.caller).contains("Пряный")
            assertThat(msg.summary).isNotEmpty()
            val callFrame = BleFrameCodec.decodeJsonFrame<UiStateFrame>(ble.sentFrames.last().payload)
            assertThat(callFrame.screen).isEqualTo("call")
            assertThat(callFrame.avatar).isEqualTo("call_active")
            assertThat(ble.lastPreview.value.callState).isEqualTo(CallState.ACTIVE_AGENT)
            assertThat(ble.lastPreview.value.callParty).contains("Пряный")
        }

    @Test
    fun `config clamps values, ota info returns firmware and repository sends preview`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val ble = MockCompanionBleClient(testClock(), dispatchers)
            val repo = MockCompanionRepository(ble, testClock())

            repo.updateConfig(profile = CompanionButtonProfile.TOUCH_ONE_BUTTON, brightness = 99, screenTimeoutSec = 5)
            assertThat(ble.brightness).isEqualTo(5)
            assertThat(ble.screenTimeoutSec).isEqualTo(10)
            assertThat(repo.buttonProfile.value).isEqualTo(CompanionButtonProfile.TOUCH_ONE_BUTTON)
            assertThat(ble.device.value?.buttonProfile).isEqualTo(CompanionButtonProfile.TOUCH_ONE_BUTTON)
            assertThat(ble.sentFrames.last().characteristic).isEqualTo(BleCharacteristic.UI_STATE)

            val ota = ble.requestOtaInfo()
            assertThat(ota).isInstanceOf(AppResult.Success::class.java)
            val info = (ota as AppResult.Success).value
            assertThat(info.cmd).isEqualTo(OtaCtrlFrame.CMD_INFO_RESULT)
            assertThat(info.fw).isEqualTo(PotsyGatt.FIRMWARE_VERSION)

            repo.startScan()
            assertThat(repo.scanResults.value).hasSize(2)
            repo.findDevice()
            assertThat(ble.sentFrames.last().characteristic).isEqualTo(BleCharacteristic.UI_STATE)
            repo.reboot()
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MockTelephonyTest {

    private fun gateway(scheduler: kotlinx.coroutines.test.TestCoroutineScheduler) =
        MockTelephonyGateway(testClock(), TestDispatchers(UnconfinedTestDispatcher(scheduler)))

    @Test
    fun `prepare confirm intercept end flows through call states and log`() =
        runTest {
            val gw = gateway(testScheduler)
            try {
                val repo = MockTelephonyRepository(gw, TestDispatchers(UnconfinedTestDispatcher(testScheduler)), testClock())
                val logBefore = repo.callLog.value.size

                val draft =
                    CallDraft(
                        id = "draft_1",
                        contactName = "Ресторан «Пряный»",
                        phoneNumber = "+7 (495) 120-20-20",
                        goal = "Забронировать столик на 20:00",
                    )
                val prepared = repo.prepareCall(draft)
                assertThat(prepared).isInstanceOf(AppResult.Success::class.java)
                val session = (prepared as AppResult.Success).value
                assertThat(session.state).isEqualTo(CallState.IDLE)

                val active = repo.confirmCall(session.id)
                assertThat(active).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.activeCall.value?.state).isEqualTo(CallState.ACTIVE_AGENT)
                assertThat(gw.activeCall.value?.audioRoute).isEqualTo(AudioRoute.ESP32_HANDSFREE)
                assertThat(repo.transcript.value).isNotEmpty()
                assertThat(repo.transcript.value.all { it.callId == session.id }).isTrue()

                assertThat(repo.intercept()).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.activeCall.value?.state).isEqualTo(CallState.ACTIVE_USER)
                assertThat(gw.activeCall.value?.handsfree).isFalse()

                assertThat(repo.setHandsfree(true)).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.activeCall.value?.handsfree).isTrue()

                assertThat(repo.endCall()).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.activeCall.value).isNull()
                assertThat(repo.callLog.value.size).isEqualTo(logBefore + 1)
                assertThat(repo.callLog.value.first().id).contains(session.id)

                repo.cancelScope()
            } finally {
                gw.cancelScope()
            }
        }

    @Test
    fun `incoming courier call is intercepted by secretary in busy mode`() =
        runTest {
            val gw = gateway(testScheduler)
            try {
                val call = gw.simulateIncomingCall(SystemFixtures.courierParty, CallMode.SIM_SCREENING)
                assertThat(call).isNotNull()
                assertThat(gw.incomingCall.value?.isSecretary).isTrue()
                assertThat(gw.screeningDecision.value?.action).isEqualTo(CallAction.ANSWER)
                assertThat(gw.screeningDecision.value?.rule).isEqualTo("busy_auto_answer")

                testScheduler.advanceTimeBy(500)
                testScheduler.runCurrent()
                assertThat(gw.activeCall.value?.state).isEqualTo(CallState.ACTIVE_AGENT)
                assertThat(gw.callTranscript.value.map { it.speaker }).contains("Секретарь")

                assertThat(gw.endCall()).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.activeCall.value).isNull()
            } finally {
                gw.cancelScope()
            }
        }

    @Test
    fun `incoming call without secretary can be answered or declined`() =
        runTest {
            val gw = gateway(testScheduler)
            try {
                gw.setBusyAutoAnswer(false, "")
                val call = gw.simulateIncomingCall(SystemFixtures.restaurantParty, CallMode.SIP_VOIP)!!
                assertThat(gw.incomingCall.value?.id).isEqualTo(call.id)
                assertThat(gw.screeningDecision.value?.action).isEqualTo(CallAction.CALLBACK)

                assertThat(gw.answerCall(call.id)).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.activeCall.value?.state).isEqualTo(CallState.ACTIVE_USER)
                assertThat(gw.callTranscript.value).isNotEmpty()
                gw.endCall()

                val second = gw.simulateIncomingCall(SystemFixtures.courierParty, CallMode.SIM_SCREENING)!!
                assertThat(gw.declineCall(second.id)).isInstanceOf(AppResult.Success::class.java)
                assertThat(gw.incomingCall.value).isNull()
                assertThat(gw.callLog().first().any { it.summary.contains("отклонён") }).isTrue()
            } finally {
                gw.cancelScope()
            }
        }

    @Test
    fun `schedules contacts and secretary settings mutate correctly`() =
        runTest {
            val gw = gateway(testScheduler)
            try {
                val repo = MockTelephonyRepository(gw, TestDispatchers(UnconfinedTestDispatcher(testScheduler)), testClock())
                val schedule =
                    com.potslab.potsy.core.model.ScheduledCall(
                        id = "",
                        contactName = "Марина",
                        phoneNumber = "+7 (903) 111-22-33",
                        goal = "Созвон по релизу",
                        scheduledAt = MockFixtures.BASE_EPOCH_MS + 5 * MockFixtures.HOUR_MS,
                    )
                val added = repo.scheduleCall(schedule)
                assertThat(added).isInstanceOf(AppResult.Success::class.java)
                val id = (added as AppResult.Success).value.id
                assertThat(id).isNotEmpty()
                assertThat(repo.schedules.value.any { it.id == id }).isTrue()
                assertThat(repo.cancelScheduledCall(id)).isInstanceOf(AppResult.Success::class.java)
                assertThat(repo.schedules.value.any { it.id == id }).isFalse()
                assertThat(repo.cancelScheduledCall("missing")).isInstanceOf(AppResult.Error::class.java)

                val contacts = repo.searchContacts("Прян")
                assertThat(contacts.map { it.name }).contains("Мария, «Пряный»")
                assertThat(repo.searchContacts("").size).isEqualTo(SystemFixtures.contacts.size)

                repo.setBusyAutoAnswer(false, "Привет! Это секретарь.")
                assertThat(repo.secretary.value.busyAutoAnswerEnabled).isFalse()
                assertThat(repo.secretary.value.greetingTemplate).isEqualTo("Привет! Это секретарь.")
                assertThat(repo.roleState.value.hasCallScreeningRole).isTrue()
                repo.cancelScope()
            } finally {
                gw.cancelScope()
            }
        }

    @Test
    fun `active call transcript grows while call progresses up to cap`() =
        runTest {
            val gw = gateway(testScheduler)
            try {
                val repo = MockTelephonyRepository(gw, TestDispatchers(UnconfinedTestDispatcher(testScheduler)), testClock())
                val draft =
                    CallDraft(
                        id = "draft_live",
                        contactName = "Ресторан «Пряный»",
                        phoneNumber = "+7 (495) 120-20-20",
                        goal = "Забронировать столик на 20:00",
                    )
                val session = (repo.prepareCall(draft) as AppResult.Success).value
                repo.confirmCall(session.id)
                val seeded = repo.transcript.value.size
                assertThat(seeded).isEqualTo(SystemFixtures.restaurantTranscript.size)

                testScheduler.advanceTimeBy(2_100)
                testScheduler.runCurrent()
                val afterTicks = repo.transcript.value
                assertThat(afterTicks).hasSize(seeded + 3)
                assertThat(afterTicks.all { it.callId == session.id }).isTrue()
                assertThat(afterTicks.map { it.id }.toSet()).hasSize(afterTicks.size)

                // Транскрипт растёт до лимита и дальше не раздувается
                testScheduler.advanceTimeBy(700 * 20)
                testScheduler.runCurrent()
                val capped = repo.transcript.value.size
                assertThat(capped).isGreaterThan(afterTicks.size)
                testScheduler.advanceTimeBy(700 * 20)
                testScheduler.runCurrent()
                assertThat(repo.transcript.value).hasSize(capped)

                assertThat(repo.endCall()).isInstanceOf(AppResult.Success::class.java)
                repo.cancelScope()
            } finally {
                gw.cancelScope()
            }
        }
}
