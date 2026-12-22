package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.McpClient
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AudioPipelineState
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.BleCharacteristic
import com.potslab.potsy.core.model.BleEvent
import com.potslab.potsy.core.model.CallAction
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.IndexStatus
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTool
import com.potslab.potsy.core.model.OtaCtrlFrame
import com.potslab.potsy.core.model.PotsyCtrlCodec
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.prod.ble.BlePermissionChecker
import com.potslab.potsy.prod.ble.CallActionHandler
import com.potslab.potsy.prod.ble.NotifyPump
import com.potslab.potsy.prod.ble.PairingCodeOutcome
import com.potslab.potsy.prod.ble.PairingMachine
import com.potslab.potsy.prod.ble.PotsyBleTransport
import com.potslab.potsy.prod.ble.PotsyLinkSession
import com.potslab.potsy.prod.ble.UnavailablePotsyBleTransport
import java.util.TimeZone
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Prod-RAG: движок не подключён (E2) — пустой индекс и пустой поиск без падений. */
class ProdRagEngine : RagEngine {

    private val _indexStatus = MutableStateFlow(IndexStatus(message = "RAG-движок не подключён"))
    override val indexStatus: StateFlow<IndexStatus> = _indexStatus.asStateFlow()

    override suspend fun indexVault(): Int = 0

    override suspend fun hybridSearch(query: String, k: Int): List<RagHit> = emptyList()
}

/** Prod-аудио: захват и STT-пайплайн — в E4; поток событий безопасно сообщает об этом. */
class ProdAudioPipelineService(
    dispatchers: DispatcherProvider = AppDispatchers,
) : AudioPipelineService {

    @Suppress("unused")
    private val dispatchers = dispatchers
    private val _state = MutableStateFlow(AudioPipelineState())
    private val _recentLevels = MutableStateFlow(AudioLevel.Silent)
    private val _events = MutableSharedFlow<CaptureEvent>(replay = 1, extraBufferCapacity = 8)

    override val state: StateFlow<AudioPipelineState> = _state.asStateFlow()

    override val recentLevels: StateFlow<AudioLevel> = _recentLevels.asStateFlow()

    override val events: Flow<CaptureEvent> = _events

    override fun startCapture(source: RecordingSource) {
        _events.tryEmit(CaptureEvent.Error("Аудио-пайплайн будет подключён в E4"))
    }

    override fun stopCapture() = Unit
}

/** Prod-MCP: реальный клиент вне скоупа E2 — явные ошибки при подключении/вызове. */
class ProdMcpClient : McpClient {

    private val _status = MutableStateFlow(ProdSeed.mcpStatuses)
    override val status: StateFlow<Map<String, McpServerStatus>> = _status.asStateFlow()

    override suspend fun connect(server: McpServerConfig): AppResult<Unit> =
        AppResult.Error("MCP-клиент не подключён в прототипе: ${server.name}")

    override suspend fun disconnect(serverId: String) = Unit

    override suspend fun listTools(server: McpServerConfig): List<McpTool> = server.tools

    override suspend fun callTool(server: McpServerConfig, tool: String, args: Map<String, String>): AppResult<String> =
        AppResult.Error("MCP-клиент не подключён в прототипе")
}

/**
 * Prod-компаньон (Potsy Link v1): телефон — GATT server (peripheral) с сервисом `…5e01`,
 * 7 характеристиками и CCCD; `BluetoothLeAdvertiser` рекламирует сервис Potsy. Входящие
 * `CTRL_EVENTS`/`CHAT_STREAM`/`STICKER_ALERT`/`OTA_CTRL`/`AUDIO_UPLINK` разбираются
 * [PotsyLinkSession], исходящие кадры режутся по `MTU-3` очередью [NotifyPump].
 * `CALL_ACTION` с устройства уходит через [CallActionHandler] (телефония/Air-Gap).
 */
class ProdCompanionBleClient(
    private val clock: ClockProvider,
    private val dispatchers: DispatcherProvider = AppDispatchers,
    private val transport: PotsyBleTransport = UnavailablePotsyBleTransport(),
    private val permissions: BlePermissionChecker = BlePermissionChecker.ALLOWED,
    private val callActionHandler: CallActionHandler = CallActionHandler.NO_OP,
    private val batteryPctProvider: () -> Int = { 100 },
) : CompanionBleClient, PotsyBleTransport.Listener {

    private val _state = MutableStateFlow(CompanionLinkState.OFFLINE)
    private val _device = MutableStateFlow<CompanionDevice?>(null)
    private val _scanResults = MutableStateFlow<List<CompanionDevice>>(emptyList())
    private val _events = MutableSharedFlow<BleEvent>(replay = 1, extraBufferCapacity = 32)
    private val _preview =
        MutableStateFlow(
            CompanionScreenPreview(
                link = CompanionLinkState.OFFLINE,
                batteryPct = batteryPctProvider(),
            )
        )

    private val pump = NotifyPump()
    private val session = PotsyLinkSession(clock)
    private val scope by lazy { CoroutineScope(SupervisorJob() + dispatchers.main) }
    private var pumpStarted = false
    private val pumpSignal = Channel<Unit>(Channel.CONFLATED)

    private var sentSignal: CompletableDeferred<Boolean>? = null
    private var pendingOta: CompletableDeferred<BleEvent.OtaInfo>? = null
    private var pendingPair: CompletableDeferred<AppResult<CompanionDevice>>? = null
    private var pairingJob: Job? = null
    private var transportOpen = false
    private var advertising = false
    private var pairingMode = false
    private var wasLinked = false
    private var forgotten = false
    private val subscriptions = mutableSetOf<BleCharacteristic>()
    private var buttonProfile = CompanionButtonProfile.THREE_BUTTONS
    private var brightness = 3
    private var screenTimeoutSec = 30
    private var theme = "cyan"

    override val state: StateFlow<CompanionLinkState> = _state.asStateFlow()

    override val device: StateFlow<CompanionDevice?> = _device.asStateFlow()

    override val scanResults: StateFlow<List<CompanionDevice>> = _scanResults.asStateFlow()

    override val events: Flow<BleEvent> = _events

    override val lastPreview: StateFlow<CompanionScreenPreview> = _preview.asStateFlow()

    init {
        transport.listener = this
        session.onOutgoing = { message ->
            if (pump.enqueue(message.characteristic, message.payload)) {
                pumpSignal.trySend(Unit)
            } else {
                emitError("Не удалось поставить кадр ${message.characteristic.name} в очередь notify (лимит кадра)")
            }
        }
        session.onEvent = { event -> handleSessionEvent(event) }
        session.onCallAction = { action -> scope.launch { dispatchCallAction(action) } }
    }

    private fun ensurePumpWorker() {
        if (pumpStarted) return
        pumpStarted = true
        scope.launch { pumpWorker() }
    }

    // ------------------------------------------------------------------ контракт

    override suspend fun startPairing(): AppResult<Unit> =
        withContext(dispatchers.io) {
            val preflight = preflight()
            if (preflight is AppResult.Error) return@withContext preflight
            val opened = ensureOpenAndAdvertising()
            if (opened is AppResult.Error) return@withContext opened
            forgotten = false
            pairingMode = true
            session.startPairingWindow()
            setState(CompanionLinkState.PAIRING)
            schedulePairingExpiry()
            AppResult.Success(Unit)
        }

    override suspend fun submitPairingCode(code: String): AppResult<Unit> {
        if (!PotsyCtrlCodec.isSixDigits(code)) {
            return AppResult.Error("Неверный код привязки: нужны 6 цифр")
        }
        if (!pairingMode && !session.pairing.isWindowOpen(clock.nowMillis())) {
            return AppResult.Error("Режим привязки не активен — включите его")
        }
        return when (val outcome = session.submitPairingCode(code)) {
            PairingCodeOutcome.Armed, is PairingCodeOutcome.Accepted -> AppResult.Success(Unit)
            is PairingCodeOutcome.Rejected -> AppResult.Error("Неверный код привязки: устройство отклонило привязку")
            is PairingCodeOutcome.Error -> AppResult.Error(outcome.message)
        }
    }

    override fun stopPairing() {
        if (!pairingMode) return
        pairingMode = false
        pairingJob?.cancel()
        pairingJob = null
        session.stopPairingWindow()
        stopAdvertisingInternal()
        if (!session.linked) {
            runCatching { transport.close() }
            transportOpen = false
            setState(CompanionLinkState.OFFLINE)
        }
    }

    override suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice> {
        if (!PotsyCtrlCodec.isSixDigits(code)) {
            return AppResult.Error("Неверный код привязки: нужны 6 цифр")
        }
        if (!pairingMode) {
            val started = startPairing()
            if (started is AppResult.Error) return started
        }
        // Код локально принят, но привязка подтверждается только PAIR_HELLO от устройства:
        // ждём BleEvent.Paired (или отказ/таймаут окна), не возвращая фиктивный paired=false.
        val confirmation = CompletableDeferred<AppResult<CompanionDevice>>()
        pendingPair = confirmation
        try {
            val submitted = submitPairingCode(code)
            if (submitted is AppResult.Error) return submitted
            val linked = _device.value
            if (linked != null && session.linked && linked.paired) return AppResult.Success(linked)
            val confirmed = withTimeoutOrNull(PAIR_CONFIRM_TIMEOUT_MS) { confirmation.await() }
            return confirmed
                ?: AppResult.Error(
                    "Устройство $deviceId не подтвердило привязку за ${PotsyGatt.PAIRING_WINDOW_SEC} с — " +
                        "проверьте код и режим привязки на устройстве"
                )
        } finally {
            if (pendingPair === confirmation) pendingPair = null
        }
    }

    override suspend fun forget() {
        forgotten = true
        pairingMode = false
        pairingJob?.cancel()
        pairingJob = null
        session.resetAll()
        pump.clear()
        _device.value = null
        _scanResults.value = emptyList()
        runCatching { transport.disconnect() }
        stopAdvertisingInternal()
        runCatching { transport.close() }
        transportOpen = false
        setState(CompanionLinkState.OFFLINE)
        _events.tryEmit(BleEvent.Disconnected("forgotten"))
    }

    override fun sendUiState(preview: CompanionScreenPreview) {
        val normalized =
            preview.copy(
                link = _state.value,
                clockEpochSec = if (preview.clockEpochSec > 0) preview.clockEpochSec else clock.epochSeconds(),
            )
        _preview.value = normalized
        if (canSend()) session.sendUiState(normalized)
    }

    override suspend fun sendChat(text: String, fromUser: Boolean) {
        _preview.update { it.copy(lastChatText = text) }
        if (canSend()) session.sendChat(text, fromUser)
    }

    override suspend fun sendStickerAlert(sticker: Sticker) {
        _preview.update {
            it.copy(
                screen = "stickers",
                title = sticker.title,
                subtitle = sticker.subtitle,
                stickerBadge = it.stickerBadge + 1,
            )
        }
        if (canSend()) session.sendStickerAlert(sticker)
    }

    override suspend fun sendCallState(call: CallSession) {
        val avatar =
            when (call.state) {
                CallState.ACTIVE_AGENT, CallState.ACTIVE_USER -> AvatarState.CALL_ACTIVE
                else -> AvatarState.IDLE
            }
        val next =
            _preview.value.copy(
                screen = "call",
                avatar = avatar,
                callState = call.state,
                callParty = call.party.name,
                title = call.party.name,
                subtitle = call.goal?.takeIf { it.isNotBlank() } ?: call.summary.takeIf { it.isNotBlank() },
                transcriptLine = if (call.state == CallState.ACTIVE_AGENT) "Агент ведёт звонок…" else null,
                clockEpochSec = if (_preview.value.clockEpochSec > 0) _preview.value.clockEpochSec else clock.epochSeconds(),
            )
        _preview.value = next
        if (canSend()) session.sendCallState(call, next)
    }

    override suspend fun updateConfig(
        profile: CompanionButtonProfile,
        brightness: Int,
        screenTimeoutSec: Int,
        theme: String,
    ) {
        buttonProfile = profile
        this.brightness = brightness.coerceIn(1, 5)
        this.screenTimeoutSec = screenTimeoutSec.coerceIn(10, 120)
        this.theme = theme
        _device.update { it?.copy(buttonProfile = profile) }
        if (canSend()) {
            session.sendUiState(
                _preview.value.copy(
                    subtitle = "Яркость ${this.brightness}/5 • экран ${this.screenTimeoutSec}с",
                )
            )
        }
    }

    override suspend fun findDevice() {
        val preflight = preflight()
        if (preflight is AppResult.Error) return
        if (!session.linked) {
            ensureOpenAndAdvertising()
            if (!pairingMode) setState(CompanionLinkState.SCANNING)
            return
        }
        _device.update { it?.copy(lastSeenAt = clock.nowMillis()) }
        session.sendPing()
        session.sendTimeSync(tzOffsetMin = TimeZone.getDefault().getOffset(clock.nowMillis()) / 60_000)
    }

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> {
        if (!canSend()) return AppResult.Error("Устройство не подключено")
        val deferred = CompletableDeferred<BleEvent.OtaInfo>()
        pendingOta = deferred
        if (!session.requestOtaInfo()) {
            pendingOta = null
            return AppResult.Error("Не удалось поставить запрос OTA в очередь")
        }
        val info = withTimeoutOrNull(OTA_TIMEOUT_MS) { deferred.await() }
        pendingOta = null
        if (info == null) return AppResult.Error("Устройство не ответило на OTA info")
        return AppResult.Success(
            OtaCtrlFrame(
                cmd = OtaCtrlFrame.CMD_INFO_RESULT,
                fw = info.firmwareVersion,
                slot = info.slot,
                free = info.freeBytes,
            )
        )
    }

    override suspend fun rebootDevice(): AppResult<Unit> {
        if (!canSend()) return AppResult.Error("Устройство не подключено")
        return if (session.rebootDevice()) AppResult.Success(Unit) else AppResult.Error("Не удалось отправить reboot")
    }

    /** Роль peripheral: телефон не сканирует, а поднимает GATT server + рекламу Potsy. */
    override suspend fun scan(): List<CompanionDevice> {
        val preflight = preflight()
        if (preflight is AppResult.Error) return emptyList()
        if (!session.linked) {
            val opened = ensureOpenAndAdvertising()
            if (opened is AppResult.Error) return emptyList()
            if (!pairingMode) setState(CompanionLinkState.SCANNING)
        }
        _scanResults.value = emptyList()
        return emptyList()
    }

    // ------------------------------------------------------- транспортные колбэки

    override fun onClientConnected(address: String, rssi: Int?) {
        val current = _device.value
        val rssiValue = rssi?.takeIf { it in -127..0 } ?: current?.rssi ?: DEFAULT_RSSI
        if (current != null) {
            _device.value = current.copy(address = address, rssi = rssiValue)
        }
    }

    override fun onClientDisconnected(reason: String?) {
        session.onLinkDown()
        val hadLink = wasLinked
        wasLinked = false
        pump.clear()
        if (pairingMode && session.pairing.isWindowOpen(clock.nowMillis())) {
            setState(CompanionLinkState.PAIRING)
        } else {
            setState(CompanionLinkState.OFFLINE)
            // Bonded-устройство переподключается само: продолжаем рекламу (docs/08 §4.4 п.7).
            if (hadLink && !forgotten && transportOpen) ensureOpenAndAdvertising()
        }
        _events.tryEmit(BleEvent.Disconnected(reason))
    }

    override fun onWrite(characteristic: BleCharacteristic, value: ByteArray) {
        session.onWrite(characteristic, value)
    }

    override fun onDescriptorWrite(characteristic: BleCharacteristic, enabled: Boolean) {
        if (enabled) subscriptions += characteristic else subscriptions -= characteristic
    }

    override fun onMtuChanged(mtu: Int) {
        pump.setMtu(mtu)
    }

    override fun onNotificationSent(characteristic: BleCharacteristic, success: Boolean) {
        sentSignal?.complete(success)
    }

    override fun onError(message: String) {
        // Асинхронный отказ рекламы (`AdvertiseCallback.onStartFailure`) приходит сюда:
        // транспорт уже сбросил callback, поэтому разрешаем повторный `startAdvertising`.
        advertising = false
        val error = "BLE: $message"
        emitError(error)
        pendingPair?.complete(AppResult.Error(error))
        if (!session.linked) setState(CompanionLinkState.ERROR)
    }

    // ----------------------------------------------------------- внутреннее

    private fun preflight(): AppResult<Unit> {
        if (!transport.isSupported()) {
            return fail("Устройство не поддерживает Bluetooth LE")
        }
        val missing = permissions.missingPermissions()
        if (missing.isNotEmpty()) {
            val names = missing.joinToString(", ") { it.substringAfterLast('.') }
            return fail("Нет разрешений Bluetooth ($names) — разрешите доступ рядом с устройствами")
        }
        if (!transport.isEnabled()) {
            return fail("Bluetooth выключен — включите его в настройках и повторите")
        }
        return AppResult.Success(Unit)
    }

    private fun ensureOpenAndAdvertising(): AppResult<Unit> {
        if (!transportOpen) {
            val error = transport.open()
            if (error != null) return fail(error)
            transportOpen = true
        }
        if (!advertising) {
            val error = transport.startAdvertising()
            if (error != null) return fail(error)
            advertising = true
            ensurePumpWorker()
        }
        return AppResult.Success(Unit)
    }

    private fun canSend(): Boolean = transportOpen && session.linked

    private fun stopAdvertisingInternal() {
        if (!advertising) return
        runCatching { transport.stopAdvertising() }
        advertising = false
    }

    private fun setState(newState: CompanionLinkState) {
        _state.value = newState
        _preview.update { it.copy(link = newState) }
    }

    private fun fail(message: String): AppResult.Error {
        setState(CompanionLinkState.ERROR)
        _events.tryEmit(BleEvent.Error(message))
        return AppResult.Error(message)
    }

    private fun emitError(message: String) {
        _events.tryEmit(BleEvent.Error(message))
    }

    private fun schedulePairingExpiry() {
        pairingJob?.cancel()
        pairingJob =
            scope.launch {
                val deadline = session.pairing.windowOpenedAtMs + PotsyGatt.PAIRING_WINDOW_SEC * 1000L
                val remaining = deadline - clock.nowMillis()
                if (remaining > 0) delay(remaining)
                if (pairingMode && session.expirePairingIfNeeded(clock.nowMillis())) {
                    pairingMode = false
                    stopAdvertisingInternal()
                    if (!session.linked) {
                        runCatching { transport.close() }
                        transportOpen = false
                        setState(CompanionLinkState.OFFLINE)
                    }
                    _events.tryEmit(BleEvent.Error("Окно привязки истекло — включите режим привязки заново"))
                }
            }
    }

    private fun handleSessionEvent(event: BleEvent) {
        when (event) {
            is BleEvent.Paired -> {
                pairingMode = false
                pairingJob?.cancel()
                pairingJob = null
                stopAdvertisingInternal()
                val hex = event.deviceId.joinToString("") { "%02X".format(it) }
                val now = clock.nowMillis()
                val rssiValue = _device.value?.rssi ?: DEFAULT_RSSI
                val pairedDevice =
                    CompanionDevice(
                        id = hex,
                        name = "Potsy",
                        address = transport.addressOrNull().orEmpty(),
                        firmwareVersion = session.firmwareVersion,
                        batteryPct = _preview.value.batteryPct,
                        lastSeenAt = now,
                        buttonProfile = buttonProfile,
                        paired = true,
                        rssi = rssiValue,
                    )
                _device.value = pairedDevice
                wasLinked = true
                setState(CompanionLinkState.LINKED)
                pendingPair?.complete(AppResult.Success(pairedDevice))
            }
            is BleEvent.Connected -> {
                pairingMode = false
                val now = clock.nowMillis()
                val address = transport.addressOrNull().orEmpty()
                val current = _device.value
                _device.value =
                    if (current == null) {
                        CompanionDevice(
                            id = event.deviceId ?: session.deviceIdHex ?: "potsy",
                            name = "Potsy",
                            address = address,
                            firmwareVersion = session.firmwareVersion,
                            batteryPct = _preview.value.batteryPct,
                            lastSeenAt = now,
                            buttonProfile = buttonProfile,
                            paired = true,
                        )
                    } else {
                        current.copy(
                            lastSeenAt = now,
                            address = address.ifBlank { current.address },
                            firmwareVersion = session.firmwareVersion,
                        )
                    }
                wasLinked = true
                stopAdvertisingInternal()
                setState(CompanionLinkState.LINKED)
                // После привязки/переподключения телефон шлёт TIME_SYNC (docs/08 §4.4 п.6–7).
                session.sendTimeSync(tzOffsetMin = TimeZone.getDefault().getOffset(now) / 60_000)
            }
            is BleEvent.OtaInfo -> {
                pendingOta?.complete(event)
                if (event.firmwareVersion.isNotBlank()) {
                    _device.update { it?.copy(firmwareVersion = event.firmwareVersion) }
                    _preview.update { it.copy(firmwareVersion = event.firmwareVersion) }
                }
            }
            is BleEvent.Error -> {
                pendingPair?.complete(AppResult.Error(event.message))
                if (_state.value != CompanionLinkState.LINKED) setState(CompanionLinkState.ERROR)
            }
            else -> Unit
        }
        _events.tryEmit(event)
    }

    private suspend fun dispatchCallAction(action: CallAction) {
        val result =
            runCatching { callActionHandler.handle(action, session.lastCall) }
                .getOrElse { throwable ->
                    AppResult.Error("Ошибка обработки CALL_ACTION $action: ${throwable.message ?: "неизвестно"}")
                }
        if (result is AppResult.Error) emitError(result.message)
    }

    private suspend fun pumpWorker() {
        while (currentCoroutineContext().isActive) {
            val chunk = pump.poll()
            if (chunk == null) {
                pumpSignal.receive()
                continue
            }
            val deferred = CompletableDeferred<Boolean>()
            sentSignal = deferred
            val sent = runCatching { transport.notify(chunk.characteristic, chunk.bytes) }.getOrDefault(false)
            if (!sent) {
                sentSignal = null
                pump.onChunkSent(false)
                continue
            }
            val acknowledged = withTimeoutOrNull(NOTIFY_ACK_TIMEOUT_MS) { deferred.await() }
            sentSignal = null
            // Таймаут подтверждения не теряет уже ушедший чанк — двигаемся дальше.
            pump.onChunkSent(acknowledged ?: true)
        }
    }

    companion object {
        const val OTA_TIMEOUT_MS = 3_000L
        const val NOTIFY_ACK_TIMEOUT_MS = 500L
        const val PAIR_CONFIRM_TIMEOUT_MS = PotsyGatt.PAIRING_WINDOW_SEC * 1000L
        const val DEFAULT_RSSI = -54
    }
}

/** Prod-компаньон: обёртка над реальным BLE-клиентом + конфиг кнопок/экрана. */
class ProdCompanionRepository(
    private val ble: ProdCompanionBleClient,
    private val clock: ClockProvider,
) : CompanionRepository {

    private val _buttonProfile = MutableStateFlow(CompanionButtonProfile.THREE_BUTTONS)
    private val _brightness = MutableStateFlow(3)
    private val _screenTimeoutSec = MutableStateFlow(30)

    override val linkState: StateFlow<CompanionLinkState> = ble.state

    override val device: StateFlow<CompanionDevice?> = ble.device

    override val scanResults: StateFlow<List<CompanionDevice>> = ble.scanResults

    override val preview: StateFlow<CompanionScreenPreview> = ble.lastPreview

    override val buttonProfile: StateFlow<CompanionButtonProfile> = _buttonProfile.asStateFlow()

    override val brightness: StateFlow<Int> = _brightness.asStateFlow()

    override val screenTimeoutSec: StateFlow<Int> = _screenTimeoutSec.asStateFlow()

    override val events: Flow<BleEvent> = ble.events

    override suspend fun startScan() {
        ble.scan()
    }

    override suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice> =
        ble.pair(deviceId, code)

    override suspend fun forget() = ble.forget()

    override suspend fun updateConfig(
        profile: CompanionButtonProfile?,
        brightness: Int?,
        screenTimeoutSec: Int?,
    ) {
        val nextProfile = profile ?: _buttonProfile.value
        val nextBrightness = brightness ?: _brightness.value
        val nextTimeout = screenTimeoutSec ?: _screenTimeoutSec.value
        _buttonProfile.value = nextProfile
        _brightness.value = nextBrightness
        _screenTimeoutSec.value = nextTimeout
        ble.updateConfig(nextProfile, nextBrightness, nextTimeout, "cyan")
    }

    override suspend fun findDevice() {
        ble.findDevice()
    }

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> = ble.requestOtaInfo()

    override suspend fun reboot() {
        ble.rebootDevice()
    }
}
