package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.McpClient
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AudioPipelineState
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.BleEvent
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
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.RagHit
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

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

/** Prod-инструменты устройства: определения из seed, выполнение недоступно до E3. */
class ProdDeviceTools : DeviceTools {

    override fun definitions(): List<ToolDefinition> = ProdSeed.toolDefinitions

    override suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult =
        ToolExecutionResult(
            ok = false,
            outputJson = """{"error":"tool_unavailable","name":"${name.replace("\"", "")}"}""",
            summary = "Инструмент «$name» недоступен в прототипе",
        )
}

/**
 * Prod-компаньон (BLE): реальный GATT-стек — в E5; до этого безопасная in-memory модель
 * с демо-устройством и превью экрана.
 */
class ProdCompanionBleClient(
    private val clock: ClockProvider,
) : CompanionBleClient {

    private val _state = MutableStateFlow(CompanionLinkState.LINKED)
    private val _device = MutableStateFlow<CompanionDevice?>(ProdSeed.companionDevice)
    private val _scanResults = MutableStateFlow(ProdSeed.scanDevices)
    private val _events = MutableSharedFlow<BleEvent>(replay = 1, extraBufferCapacity = 16)
    private val _preview = MutableStateFlow(ProdSeed.companionPreview)

    override val state: StateFlow<CompanionLinkState> = _state.asStateFlow()

    override val device: StateFlow<CompanionDevice?> = _device.asStateFlow()

    override val scanResults: StateFlow<List<CompanionDevice>> = _scanResults.asStateFlow()

    override val events: Flow<BleEvent> = _events

    override val lastPreview: StateFlow<CompanionScreenPreview> = _preview.asStateFlow()

    override suspend fun scan(): List<CompanionDevice> {
        _state.value = CompanionLinkState.SCANNING
        _scanResults.value = ProdSeed.scanDevices
        _state.value = if (_device.value != null) CompanionLinkState.LINKED else CompanionLinkState.OFFLINE
        return _scanResults.value
    }

    override suspend fun pair(deviceId: String, code: String): AppResult<CompanionDevice> {
        if (code.length != PotsyGatt.PAIRING_CODE_LENGTH || !code.all { it.isDigit() }) {
            return AppResult.Error("Неверный код привязки: нужны 6 цифр")
        }
        val candidate =
            _scanResults.value.firstOrNull { it.id == deviceId }
                ?: return AppResult.Error("Устройство не найдено: $deviceId")
        val paired = candidate.copy(paired = true, lastSeenAt = clock.nowMillis())
        _device.value = paired
        _state.value = CompanionLinkState.LINKED
        _preview.update { it.copy(link = CompanionLinkState.LINKED, batteryPct = paired.batteryPct) }
        _events.tryEmit(BleEvent.Connected(paired.id))
        return AppResult.Success(paired)
    }

    override suspend fun forget() {
        _device.value = null
        _state.value = CompanionLinkState.OFFLINE
        _preview.update { it.copy(link = CompanionLinkState.OFFLINE) }
        _events.tryEmit(BleEvent.Disconnected("forgotten"))
    }

    override fun sendUiState(preview: CompanionScreenPreview) {
        _preview.value = preview
    }

    override suspend fun sendChat(text: String, fromUser: Boolean) {
        _preview.update { it.copy(lastChatText = text) }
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
    }

    override suspend fun sendCallState(call: CallSession) {
        _preview.update {
            it.copy(
                screen = "call",
                avatar = if (call.state == CallState.ACTIVE_AGENT) AvatarState.CALL_ACTIVE else AvatarState.IDLE,
                callState = call.state,
                callParty = call.party.name,
                title = call.party.name,
                subtitle = call.goal ?: call.summary,
            )
        }
    }

    override suspend fun updateConfig(
        profile: CompanionButtonProfile,
        brightness: Int,
        screenTimeoutSec: Int,
        theme: String,
    ) {
        _device.update { device -> device?.copy(buttonProfile = profile) }
    }

    override suspend fun findDevice() {
        _device.update { device -> device?.copy(lastSeenAt = clock.nowMillis()) }
    }

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> =
        AppResult.Success(
            OtaCtrlFrame(
                cmd = OtaCtrlFrame.CMD_INFO_RESULT,
                fw = PotsyGatt.FIRMWARE_VERSION,
                slot = "ota_0",
                free = 1_340_000,
            )
        )

    override suspend fun rebootDevice(): AppResult<Unit> = AppResult.Success(Unit)
}

/** Prod-компаньон: обёртка над безопасным BLE-клиентом + конфиг кнопок/экрана. */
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
        ble.sendUiState(
            ble.lastPreview.value.copy(
                subtitle = "Яркость $nextBrightness/5 • экран ${nextTimeout}с",
            )
        )
    }

    override suspend fun findDevice() {
        ble.findDevice()
        ble.sendUiState(ble.lastPreview.value.copy(title = "Поиск устройства", subtitle = "Устройство отзывается…"))
    }

    override suspend fun requestOtaInfo(): AppResult<OtaCtrlFrame> = ble.requestOtaInfo()

    override suspend fun reboot() {
        ble.rebootDevice()
        ble.sendUiState(ble.lastPreview.value.copy(link = CompanionLinkState.OFFLINE))
    }
}
