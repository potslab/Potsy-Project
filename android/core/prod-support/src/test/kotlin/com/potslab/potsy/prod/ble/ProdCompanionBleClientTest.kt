package com.potslab.potsy.prod.ble

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.BleFrameCodec
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallStateMsg
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PotsyCtrlCodec
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.ScreeningDecision
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TelephonyRoleState
import com.potslab.potsy.core.model.UiStateFrame
import com.potslab.potsy.prod.ProdCompanionBleClient
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TestDispatchers(
    private val dispatcher: CoroutineDispatcher,
) : DispatcherProvider {
    override val main: CoroutineDispatcher = dispatcher
    override val io: CoroutineDispatcher = dispatcher
    override val default: CoroutineDispatcher = dispatcher
}

class FakeBleTransport : PotsyBleTransport {
    override var listener: PotsyBleTransport.Listener? = null

    var supported = true
    var enabled = true
    var openError: String? = null
    var advertiseError: String? = null
    var notifyResult = true
    var autoOta = false
    var openCount = 0
    var startAdvertisingCount = 0
    var stopAdvertisingCount = 0
    var closeCount = 0
    var disconnectCount = 0
    var connected = false
    var address: String? = "AA:BB:CC:DD:EE:FF"

    val sent: MutableList<Pair<BleCharacteristic, ByteArray>> = mutableListOf()
    private val decoders = mutableMapOf<BleCharacteristic, BleFrameCodec.StreamDecoder>()

    override fun isSupported(): Boolean = supported

    override fun isEnabled(): Boolean = enabled

    override fun open(): String? {
        openCount += 1
        return openError
    }

    override fun startAdvertising(): String? {
        startAdvertisingCount += 1
        return advertiseError
    }

    override fun stopAdvertising() {
        stopAdvertisingCount += 1
    }

    override fun close() {
        closeCount += 1
        connected = false
    }

    override fun notify(characteristic: BleCharacteristic, value: ByteArray): Boolean {
        sent += characteristic to value.copyOf()
        if (!notifyResult) return false
        if (autoOta && characteristic == BleCharacteristic.OTA_CTRL) {
            val decoder = decoders.getOrPut(characteristic) { BleFrameCodec.StreamDecoder(PotsyGatt.JSON_MAX_PAYLOAD) }
            decoder.feed(value).forEach { payload ->
                val frame =
                    BleFrameCodec.json.decodeFromString(OtaCtrlFrame.serializer(), payload.toString(Charsets.UTF_8))
                if (frame.cmd == OtaCtrlFrame.CMD_INFO) {
                    val response =
                        BleFrameCodec.encodeJsonFrame(
                            OtaCtrlFrame(cmd = OtaCtrlFrame.CMD_INFO_RESULT, fw = "0.1.0", slot = "ota_0", free = 1_340_000)
                        )
                    listener?.onWrite(BleCharacteristic.OTA_CTRL, response)
                }
            }
        }
        listener?.onNotificationSent(characteristic, true)
        return true
    }

    override fun disconnect() {
        disconnectCount += 1
        connected = false
    }

    override fun addressOrNull(): String? = if (connected) address else null

    fun connect() {
        connected = true
        listener?.onClientConnected(address ?: "AA:BB:CC:DD:EE:FF", -50)
    }

    fun failAdvertising(message: String = "Не удалось запустить BLE-рекламу (код 3)") {
        listener?.onError(message)
    }

    fun dropConnection(reason: String? = null) {
        connected = false
        listener?.onClientDisconnected(reason)
    }

    fun write(characteristic: BleCharacteristic, value: ByteArray) {
        listener?.onWrite(characteristic, value)
    }

    fun setMtu(mtu: Int) {
        listener?.onMtuChanged(mtu)
    }

    fun streamDecoded(characteristic: BleCharacteristic, maxPayload: Int): List<ByteArray> {
        val decoder = BleFrameCodec.StreamDecoder(maxPayload)
        val out = mutableListOf<ByteArray>()
        sent.filter { it.first == characteristic }.forEach { (_, chunk) -> out += decoder.feed(chunk) }
        return out
    }

    fun chunksOf(characteristic: BleCharacteristic): List<ByteArray> =
        sent.filter { it.first == characteristic }.map { it.second }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProdCompanionBleClientTest {
    private val deviceId = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66)
    private val code = "482913"
    private val clock = FixedClockProvider(1_800_000_000_000L)
    private val transport = FakeBleTransport()
    private val recordedActions = mutableListOf<Pair<CallAction, CallSession?>>()

    private fun newClient(
        permissions: BlePermissionChecker = BlePermissionChecker.ALLOWED,
        handler: CallActionHandler =
            CallActionHandler { action, call ->
                recordedActions += action to call
                AppResult.Success(Unit)
            },
        dispatchers: DispatcherProvider,
    ): ProdCompanionBleClient =
        ProdCompanionBleClient(
            clock = clock,
            dispatchers = dispatchers,
            transport = transport,
            permissions = permissions,
            callActionHandler = handler,
            batteryPctProvider = { 74 },
        )

    private suspend fun TestScope.linkPairing(client: ProdCompanionBleClient) {
        client.startPairing()
        client.submitPairingCode(code)
        transport.connect()
        transport.write(
            BleCharacteristic.CTRL_EVENTS,
            BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, code)),
        )
        advanceUntilIdle()
    }

    @Test
    fun `start pairing without permissions returns clear error and never opens transport`() =
        runTest {
            val denied =
                object : BlePermissionChecker {
                    override fun missingPermissions(): List<String> =
                        listOf("android.permission.BLUETOOTH_ADVERTISE")
                }
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(permissions = denied, dispatchers = dispatchers)
            val events = mutableListOf<BleEvent>()
            val job = launch(dispatchers.main) { client.events.collect { events += it } }

            val result = client.startPairing()
            advanceUntilIdle()

            assertThat(result).isInstanceOf(AppResult.Error::class.java)
            assertThat((result as AppResult.Error).message).contains("BLUETOOTH_ADVERTISE")
            assertThat(client.state.value).isEqualTo(CompanionLinkState.ERROR)
            assertThat(transport.openCount).isEqualTo(0)
            assertThat(events.filterIsInstance<BleEvent.Error>()).isNotEmpty()
            job.cancel()
        }

    @Test
    fun `start pairing opens gatt server advertises and accepts matching hello`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            val events = mutableListOf<BleEvent>()
            val job = launch(dispatchers.main) { client.events.collect { events += it } }

            assertThat(client.startPairing()).isEqualTo(AppResult.Success(Unit))
            advanceUntilIdle()
            assertThat(transport.openCount).isEqualTo(1)
            assertThat(transport.startAdvertisingCount).isEqualTo(1)
            assertThat(client.state.value).isEqualTo(CompanionLinkState.PAIRING)

            assertThat(client.submitPairingCode("12ab")).isInstanceOf(AppResult.Error::class.java)
            assertThat(client.submitPairingCode(code)).isEqualTo(AppResult.Success(Unit))

            transport.connect()
            transport.write(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, code)),
            )
            advanceUntilIdle()

            assertThat(client.state.value).isEqualTo(CompanionLinkState.LINKED)
            val device = client.device.value!!
            assertThat(device.id).isEqualTo("112233445566")
            assertThat(device.paired).isTrue()
            assertThat(device.address).isEqualTo("AA:BB:CC:DD:EE:FF")
            assertThat(device.firmwareVersion).isEqualTo(PotsyGatt.FIRMWARE_VERSION)
            assertThat(transport.stopAdvertisingCount).isAtLeast(1)
            assertThat(events.filterIsInstance<BleEvent.Paired>()).hasSize(1)
            assertThat(events.filterIsInstance<BleEvent.Connected>()).hasSize(1)

            val ctrlPayloads = transport.streamDecoded(BleCharacteristic.CTRL_EVENTS, PotsyGatt.CTRL_MAX_PAYLOAD)
            assertThat(ctrlPayloads.map { it[0].toInt() and 0xFF }).containsAtLeast(
                PotsyGatt.Opcodes.PAIR_ACCEPT,
                PotsyGatt.Opcodes.TIME_SYNC,
            )
            val accept = ctrlPayloads.first { it[0].toInt() and 0xFF == PotsyGatt.Opcodes.PAIR_ACCEPT }
            assertThat(accept.copyOfRange(1, accept.size)).isEqualTo(deviceId)
            val sync = ctrlPayloads.first { it[0].toInt() and 0xFF == PotsyGatt.Opcodes.TIME_SYNC }
            assertThat(PotsyCtrlCodec.decodeTimeSync(sync.copyOfRange(1, sync.size)).epochSec)
                .isEqualTo(clock.epochSeconds())
            job.cancel()
        }

    @Test
    fun `unknown code in hello sends pair reject and error event`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            val events = mutableListOf<BleEvent>()
            val job = launch(dispatchers.main) { client.events.collect { events += it } }

            client.startPairing()
            client.submitPairingCode(code)
            transport.connect()
            transport.write(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(
                    PotsyGatt.Opcodes.PAIR_HELLO,
                    PotsyCtrlCodec.encodePairHello(deviceId, "000000"),
                ),
            )
            advanceUntilIdle()

            assertThat(client.state.value).isNotEqualTo(CompanionLinkState.LINKED)
            assertThat(events.filterIsInstance<BleEvent.Paired>()).isEmpty()
            assertThat(events.filterIsInstance<BleEvent.Error>().single().message).contains("отклонена")
            val ctrlPayloads = transport.streamDecoded(BleCharacteristic.CTRL_EVENTS, PotsyGatt.CTRL_MAX_PAYLOAD)
            assertThat(ctrlPayloads.map { it[0].toInt() and 0xFF }).contains(PotsyGatt.Opcodes.PAIR_REJECT)
            job.cancel()
        }

    @Test
    fun `send call state sends ui state and ctrl call state in chunks no larger than mtu minus three`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            linkPairing(client)
            transport.setMtu(23)

            val call =
                CallSession(
                    id = "call_9",
                    party = CallParty(name = "Мария, «Пряный»", number = "+7 (495) 120-20-20"),
                    direction = CallDirection.INCOMING,
                    mode = CallMode.SIM_SCREENING,
                    state = CallState.RINGING,
                    goal = "Забронировать столик на 20:00 в «Пряном»",
                    summary = "Входящий звонок",
                )
            transport.sent.clear()
            client.sendCallState(call)
            advanceUntilIdle()

            val uiChunks = transport.chunksOf(BleCharacteristic.UI_STATE)
            val ctrlChunks = transport.chunksOf(BleCharacteristic.CTRL_EVENTS)
            assertThat(uiChunks).isNotEmpty()
            assertThat(ctrlChunks).isNotEmpty()
            (uiChunks + ctrlChunks).forEach { chunk -> assertThat(chunk.size).isAtMost(20) }
            assertThat(uiChunks.size).isGreaterThan(1) // большой JSON режется на несколько чанков

            val uiPayloads = transport.streamDecoded(BleCharacteristic.UI_STATE, PotsyGatt.JSON_MAX_PAYLOAD)
            val ui = BleFrameCodec.json.decodeFromString(UiStateFrame.serializer(), uiPayloads.single().toString(Charsets.UTF_8))
            assertThat(ui.screen).isEqualTo("call")
            assertThat(ui.title).isEqualTo("Мария, «Пряный»")
            assertThat(ui.subtitle).isEqualTo("Забронировать столик на 20:00 в «Пряном»")
            assertThat(client.lastPreview.value.callState).isEqualTo(CallState.RINGING)

            val ctrlPayloads = transport.streamDecoded(BleCharacteristic.CTRL_EVENTS, PotsyGatt.CTRL_MAX_PAYLOAD)
            val callStatePayload = ctrlPayloads.single { it[0].toInt() and 0xFF == PotsyGatt.Opcodes.CALL_STATE }
            val msg = CallStateMsg.decode(callStatePayload.copyOfRange(1, callStatePayload.size))
            assertThat(msg.state).isEqualTo(PotsyGatt.CallStateWire.RINGING)
            assertThat(msg.direction).isEqualTo(0)
            assertThat(msg.caller).isEqualTo("Мария, «Пряный»")
            assertThat(msg.summary).isEqualTo("Забронировать столик на 20:00 в «Пряном»")
        }

    @Test
    fun `call action from device is routed to telephony handler and errors surface as events`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            var failNext = false
            val client =
                newClient(
                    dispatchers = dispatchers,
                    handler =
                        CallActionHandler { action, call ->
                            recordedActions += action to call
                            if (failNext) AppResult.Error("Нет разрешения CALL_PHONE") else AppResult.Success(Unit)
                        },
                )
            val events = mutableListOf<BleEvent>()
            val job = launch(dispatchers.main) { client.events.collect { events += it } }
            linkPairing(client)
            val call =
                CallSession(
                    id = "call_10",
                    party = CallParty(name = "Курьер", number = "+7 999 000-11-22"),
                    direction = CallDirection.INCOMING,
                    mode = CallMode.SIM_SCREENING,
                    state = CallState.RINGING,
                )
            client.sendCallState(call)
            advanceUntilIdle()

            transport.write(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.CALL_ACTION, PotsyCtrlCodec.encodeCallAction(CallAction.ANSWER)),
            )
            advanceUntilIdle()
            assertThat(recordedActions).hasSize(1)
            assertThat(recordedActions.single().first).isEqualTo(CallAction.ANSWER)
            assertThat(recordedActions.single().second?.id).isEqualTo("call_10")
            assertThat(events.filterIsInstance<BleEvent.CallAction>().single().action).isEqualTo(CallAction.ANSWER)

            failNext = true
            transport.write(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.CALL_ACTION, PotsyCtrlCodec.encodeCallAction(CallAction.CALLBACK)),
            )
            advanceUntilIdle()
            assertThat(events.filterIsInstance<BleEvent.Error>().single().message).contains("CALL_PHONE")
            job.cancel()
        }

    @Test
    fun `ota info request resolves from info result frame and reboot sends reboot json`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            assertThat(client.requestOtaInfo()).isInstanceOf(AppResult.Error::class.java)

            linkPairing(client)
            transport.autoOta = true
            val result = client.requestOtaInfo()
            advanceUntilIdle()
            assertThat(result).isInstanceOf(AppResult.Success::class.java)
            val info = (result as AppResult.Success).value
            assertThat(info.cmd).isEqualTo(OtaCtrlFrame.CMD_INFO_RESULT)
            assertThat(info.fw).isEqualTo("0.1.0")
            assertThat(info.slot).isEqualTo("ota_0")
            assertThat(info.free).isEqualTo(1_340_000)
            assertThat(client.device.value?.firmwareVersion).isEqualTo("0.1.0")

            transport.sent.clear()
            assertThat(client.rebootDevice()).isEqualTo(AppResult.Success(Unit))
            advanceUntilIdle()
            val payloads = transport.streamDecoded(BleCharacteristic.OTA_CTRL, PotsyGatt.JSON_MAX_PAYLOAD)
            val commands =
                payloads.map {
                    BleFrameCodec.json.decodeFromString(OtaCtrlFrame.serializer(), it.toString(Charsets.UTF_8)).cmd
                }
            assertThat(commands).contains("reboot")
        }

    @Test
    fun `disconnect restarts advertising for bonded reconnect and ping links again`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            val events = mutableListOf<BleEvent>()
            val job = launch(dispatchers.main) { client.events.collect { events += it } }
            linkPairing(client)
            assertThat(client.state.value).isEqualTo(CompanionLinkState.LINKED)
            val advertisesBefore = transport.startAdvertisingCount

            transport.dropConnection("gatt 19")
            advanceUntilIdle()
            assertThat(client.state.value).isEqualTo(CompanionLinkState.OFFLINE)
            assertThat(events.filterIsInstance<BleEvent.Disconnected>().single().reason).isEqualTo("gatt 19")
            assertThat(transport.startAdvertisingCount).isEqualTo(advertisesBefore + 1)
            assertThat(client.device.value).isNotNull() // привязка сохранена

            transport.sent.clear()
            transport.connect()
            transport.write(BleCharacteristic.CTRL_EVENTS, BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PING))
            advanceUntilIdle()
            assertThat(client.state.value).isEqualTo(CompanionLinkState.LINKED)
            val payloads = transport.streamDecoded(BleCharacteristic.CTRL_EVENTS, PotsyGatt.CTRL_MAX_PAYLOAD)
            assertThat(payloads.map { it[0].toInt() and 0xFF }).contains(PotsyGatt.Opcodes.PONG)
            job.cancel()
        }

    @Test
    fun `forget clears device closes transport and stops link`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            linkPairing(client)
            val closesBefore = transport.closeCount
            client.forget()
            advanceUntilIdle()
            assertThat(client.state.value).isEqualTo(CompanionLinkState.OFFLINE)
            assertThat(client.device.value).isNull()
            assertThat(transport.closeCount).isGreaterThan(closesBefore)
            assertThat(client.scanResults.value).isEmpty()
        }

    @Test
    fun `pairing window expires after 120 seconds and reports error`() =
        runTest {
            val dispatcher = UnconfinedTestDispatcher(testScheduler)
            val dispatchers = TestDispatchers(dispatcher)
            val client = newClient(dispatchers = dispatchers)
            val events = mutableListOf<BleEvent>()
            val job = launch(dispatcher) { client.events.collect { events += it } }

            client.startPairing()
            testScheduler.runCurrent()
            assertThat(client.state.value).isEqualTo(CompanionLinkState.PAIRING)

            clock.advance(PotsyGatt.PAIRING_WINDOW_SEC * 1000L + 1)
            testScheduler.advanceTimeBy(PotsyGatt.PAIRING_WINDOW_SEC * 1000L)
            testScheduler.runCurrent()
            testScheduler.runCurrent()

            assertThat(client.state.value).isEqualTo(CompanionLinkState.OFFLINE)
            assertThat(events.filterIsInstance<BleEvent.Error>().any { it.message.contains("истекло") }).isTrue()
            assertThat(transport.stopAdvertisingCount).isAtLeast(1)
            // После истечения окна код уже не принимается.
            assertThat(client.submitPairingCode(code)).isInstanceOf(AppResult.Error::class.java)
            job.cancel()
        }

    @Test
    fun `scan in peripheral mode advertises and keeps empty list with clear errors without bluetooth`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            assertThat(client.scan()).isEmpty()
            assertThat(transport.startAdvertisingCount).isEqualTo(1)
            assertThat(client.state.value).isEqualTo(CompanionLinkState.SCANNING)

            transport.supported = false
            val disabledClient = newClient(dispatchers = dispatchers)
            assertThat(disabledClient.scan()).isEmpty()
            assertThat(disabledClient.state.value).isEqualTo(CompanionLinkState.ERROR)
        }

    @Test
    fun `send ui state chat and sticker update preview and emit bounded frames`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            linkPairing(client)
            transport.sent.clear()

            client.sendUiState(CompanionScreenPreview(screen = "agent", title = "Агент", subtitle = "Слушаю"))
            client.sendChat("Привет", fromUser = true)
            client.sendStickerAlert(
                Sticker(id = "stk_1", type = StickerType.TASK, title = "Позвонить", subtitle = "Вечером")
            )
            advanceUntilIdle()

            val ui = transport.streamDecoded(BleCharacteristic.UI_STATE, PotsyGatt.JSON_MAX_PAYLOAD)
            assertThat(ui).hasSize(1)
            val chat = transport.streamDecoded(BleCharacteristic.CHAT_STREAM, PotsyGatt.JSON_MAX_PAYLOAD)
            assertThat(chat).hasSize(1)
            val sticker = transport.streamDecoded(BleCharacteristic.STICKER_ALERT, PotsyGatt.JSON_MAX_PAYLOAD)
            assertThat(sticker).hasSize(1)
            assertThat(client.lastPreview.value.lastChatText).isEqualTo("Привет")
            assertThat(client.lastPreview.value.screen).isEqualTo("stickers")
            assertThat(client.lastPreview.value.stickerBadge).isEqualTo(1)

            val events = mutableListOf<BleEvent>()
            val job = launch(dispatchers.main) { client.events.collect { events += it } }
            client.sendUiState(CompanionScreenPreview(title = "Ж".repeat(1100)))
            advanceUntilIdle()
            assertThat(events.filterIsInstance<BleEvent.Error>()).isNotEmpty()
            job.cancel()
        }

    @Test
    fun `async advertising failure resets advertising so retry starts advertising again`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            assertThat(client.startPairing()).isEqualTo(AppResult.Success(Unit))
            advanceUntilIdle()
            assertThat(transport.startAdvertisingCount).isEqualTo(1)
            assertThat(client.state.value).isEqualTo(CompanionLinkState.PAIRING)

            transport.failAdvertising()
            advanceUntilIdle()
            assertThat(client.state.value).isEqualTo(CompanionLinkState.ERROR)

            assertThat(client.startPairing()).isEqualTo(AppResult.Success(Unit))
            advanceUntilIdle()
            assertThat(transport.startAdvertisingCount).isEqualTo(2)
            assertThat(client.state.value).isEqualTo(CompanionLinkState.PAIRING)
        }

    @Test
    fun `pair waits for paired hello and returns paired device`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            var result: AppResult<CompanionDevice>? = null
            val job = launch(dispatchers.main) { result = client.pair("dev-1", code) }
            transport.connect()
            transport.write(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(PotsyGatt.Opcodes.PAIR_HELLO, PotsyCtrlCodec.encodePairHello(deviceId, code)),
            )
            advanceUntilIdle()

            assertThat(result).isInstanceOf(AppResult.Success::class.java)
            val device = (result as AppResult.Success).value
            assertThat(device.paired).isTrue()
            assertThat(device.id).isEqualTo("112233445566")
            assertThat(client.state.value).isEqualTo(CompanionLinkState.LINKED)
            job.cancel()
        }

    @Test
    fun `pair fails with error when device rejects code`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            var result: AppResult<CompanionDevice>? = null
            val job = launch(dispatchers.main) { result = client.pair("dev-1", code) }
            transport.connect()
            transport.write(
                BleCharacteristic.CTRL_EVENTS,
                BleFrameCodec.encodeCtrl(
                    PotsyGatt.Opcodes.PAIR_HELLO,
                    PotsyCtrlCodec.encodePairHello(deviceId, "000000"),
                ),
            )
            advanceUntilIdle()

            assertThat(result).isInstanceOf(AppResult.Error::class.java)
            assertThat((result as AppResult.Error).message).contains("отклонена")
            assertThat(client.device.value).isNull()
            job.cancel()
        }

    @Test
    fun `pair fails with error when device never confirms within pairing window`() =
        runTest {
            val dispatchers = TestDispatchers(UnconfinedTestDispatcher(testScheduler))
            val client = newClient(dispatchers = dispatchers)
            var result: AppResult<CompanionDevice>? = null
            val job = launch(dispatchers.main) { result = client.pair("dev-1", code) }
            advanceUntilIdle()

            assertThat(result).isInstanceOf(AppResult.Error::class.java)
            assertThat(client.device.value).isNull()
            assertThat(client.state.value).isNotEqualTo(CompanionLinkState.LINKED)
            job.cancel()
        }
}

private class RecordingTelephony : TelephonyGateway {
    val calls = mutableListOf<String>()
    private val _roleState = MutableStateFlow(TelephonyRoleState())
    private val _incoming = MutableStateFlow<CallSession?>(null)
    private val _active = MutableStateFlow<CallSession?>(null)
    private val _transcript = MutableStateFlow<List<CallTranscriptEntry>>(emptyList())
    private val _screening = MutableStateFlow<ScreeningDecision?>(null)
    private val _schedules = MutableStateFlow<List<ScheduledCall>>(emptyList())
    private val _secretary = MutableStateFlow(SecretarySettings())
    var prepareError: String? = null
    var confirmError: String? = null
    var preparedDrafts = mutableListOf<CallDraft>()
    var confirmedIds = mutableListOf<String>()
    var confirmResult: AppResult<CallSession>? = null

    fun setIncoming(call: CallSession?) {
        _incoming.value = call
    }

    fun setActive(call: CallSession?) {
        _active.value = call
    }

    override fun roleState(): StateFlow<TelephonyRoleState> = _roleState.asStateFlow()

    override fun callLog(): Flow<List<CallLogEntry>> = flowOf(emptyList())

    override fun contacts(query: String): Flow<List<Contact>> = flowOf(emptyList())

    override suspend fun prepareCall(draft: CallDraft): AppResult<CallSession> {
        preparedDrafts += draft
        prepareError?.let { return AppResult.Error(it) }
        return AppResult.Success(
            CallSession(
                id = "prepared_1",
                party = CallParty(draft.contactName, draft.phoneNumber),
                direction = CallDirection.OUTGOING,
                mode = draft.mode,
                goal = draft.goal,
            )
        )
    }

    override suspend fun confirmCall(id: String): AppResult<CallSession> {
        confirmedIds += id
        confirmError?.let { return AppResult.Error(it) }
        confirmResult?.let { return it }
        return AppResult.Success(
            CallSession(
                id = id,
                party = CallParty("Курьер"),
                direction = CallDirection.OUTGOING,
                mode = CallMode.SIM_SCREENING,
            )
        )
    }

    override suspend fun endCall(): AppResult<Unit> {
        calls += "end"
        return AppResult.Success(Unit)
    }

    override suspend fun intercept(): AppResult<Unit> {
        calls += "intercept"
        return AppResult.Success(Unit)
    }

    override suspend fun answerCall(id: String): AppResult<Unit> {
        calls += "answer:$id"
        return AppResult.Success(Unit)
    }

    override suspend fun declineCall(id: String): AppResult<Unit> {
        calls += "decline:$id"
        return AppResult.Success(Unit)
    }

    override suspend fun setHandsfree(enabled: Boolean): AppResult<Unit> {
        calls += "handsfree:$enabled"
        return AppResult.Success(Unit)
    }

    override suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit> = AppResult.Success(Unit)

    override suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String) = Unit

    override suspend fun setSecretarySettings(settings: SecretarySettings) = Unit

    override suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall> = AppResult.Success(request)

    override suspend fun cancelScheduledCall(id: String): AppResult<Unit> = AppResult.Success(Unit)

    override val incomingCall: StateFlow<CallSession?> = _incoming.asStateFlow()

    override val activeCall: StateFlow<CallSession?> = _active.asStateFlow()

    override val callTranscript: StateFlow<List<CallTranscriptEntry>> = _transcript.asStateFlow()

    override val screeningDecision: StateFlow<ScreeningDecision?> = _screening.asStateFlow()

    override val schedules: StateFlow<List<ScheduledCall>> = _schedules.asStateFlow()

    override val secretarySettings: StateFlow<SecretarySettings> = _secretary.asStateFlow()
}

class ProdCallActionDispatcherTest {
    private val clock = FixedClockProvider(1_800_000_000_000L)
    private val telephony = RecordingTelephony()
    private val incoming =
        CallSession(
            id = "in_1",
            party = CallParty("Курьер", "+7 999 000-11-22"),
            direction = CallDirection.INCOMING,
            mode = CallMode.SIM_SCREENING,
            state = CallState.RINGING,
        )
    private val active =
        CallSession(
            id = "act_1",
            party = CallParty("Мария, «Пряный»", "+7 495 120-20-20"),
            direction = CallDirection.INCOMING,
            mode = CallMode.SIM_SCREENING,
            state = CallState.ACTIVE_AGENT,
            handsfree = false,
        )

    private fun dispatcher(airGap: Boolean = false) =
        ProdCallActionDispatcher(telephony, airGap = { airGap }, clock = clock)

    @Test
    fun `answer decline end intercept map to telephony gateway`() = runTest {
        telephony.setIncoming(incoming)
        assertThat(dispatcher().handle(CallAction.ANSWER, incoming)).isEqualTo(AppResult.Success(Unit))
        assertThat(dispatcher().handle(CallAction.DECLINE, incoming)).isEqualTo(AppResult.Success(Unit))
        assertThat(dispatcher().handle(CallAction.END, active)).isEqualTo(AppResult.Success(Unit))
        assertThat(dispatcher().handle(CallAction.INTERCEPT, active)).isEqualTo(AppResult.Success(Unit))
        assertThat(telephony.calls).containsExactly("answer:in_1", "decline:in_1", "end", "intercept").inOrder()

        telephony.setIncoming(null)
        assertThat(dispatcher().handle(CallAction.ANSWER, null)).isInstanceOf(AppResult.Error::class.java)
        assertThat(dispatcher().handle(CallAction.DECLINE, null)).isInstanceOf(AppResult.Error::class.java)
    }

    @Test
    fun `speaker toggles handsfree from active call flags`() = runTest {
        assertThat(dispatcher().handle(CallAction.SPEAKER, active)).isInstanceOf(AppResult.Error::class.java)
        telephony.setActive(active)
        assertThat(dispatcher().handle(CallAction.SPEAKER, active)).isEqualTo(AppResult.Success(Unit))
        assertThat(telephony.calls).containsExactly("handsfree:true")

        telephony.calls.clear()
        telephony.setActive(active.copy(handsfree = true))
        assertThat(dispatcher().handle(CallAction.SPEAKER, active)).isEqualTo(AppResult.Success(Unit))
        assertThat(telephony.calls).containsExactly("handsfree:false")
    }

    @Test
    fun `callback blocked by air gap and otherwise dials last call party over sim`() = runTest {
        assertThat(dispatcher(airGap = true).handle(CallAction.CALLBACK, active)).isInstanceOf(AppResult.Error::class.java)
        assertThat(telephony.preparedDrafts).isEmpty()

        assertThat(dispatcher(airGap = false).handle(CallAction.CALLBACK, active)).isEqualTo(AppResult.Success(Unit))
        val draft = telephony.preparedDrafts.single()
        assertThat(draft.contactName).isEqualTo("Мария, «Пряный»")
        assertThat(draft.phoneNumber).isEqualTo("+7 495 120-20-20")
        assertThat(draft.mode).isEqualTo(CallMode.SIM_SCREENING)
        assertThat(telephony.confirmedIds).containsExactly("prepared_1")

        val noNumber = active.copy(party = CallParty("Мария", null))
        assertThat(dispatcher().handle(CallAction.CALLBACK, noNumber)).isInstanceOf(AppResult.Error::class.java)
        assertThat(dispatcher().handle(CallAction.CALLBACK, null)).isInstanceOf(AppResult.Error::class.java)

        telephony.confirmError = "Нет разрешения CALL_PHONE"
        val failed = dispatcher().handle(CallAction.CALLBACK, active)
        assertThat(failed).isInstanceOf(AppResult.Error::class.java)
        assertThat((failed as AppResult.Error).message).contains("CALL_PHONE")
    }
}
