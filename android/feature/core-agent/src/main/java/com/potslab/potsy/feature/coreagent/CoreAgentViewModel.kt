package com.potslab.potsy.feature.coreagent

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.contracts.MicPermissionGate
import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.PttPhase
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.VoicePttState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Предпросмотр звонка, подготовленный агентом и ждущий подтверждения пользователя. */
data class AgentCallPreview(
    val turnId: String,
    val confirmationId: String,
    val draft: CallDraft,
)

/** Состояние экрана Core (агент): чат, трейсы, артефакты, профиль, PTT. */
data class CoreAgentUiState(
    val messages: List<ChatMessage> = emptyList(),
    val traces: List<ToolTrace> = emptyList(),
    val artifacts: List<ArtifactCard> = emptyList(),
    val turns: List<AgentTurn> = emptyList(),
    val profile: RoutingProfile = RoutingProfile.HYBRID,
    val input: String = "",
    val availableChips: List<ContextChip> = DEFAULT_CHIPS,
    val selectedChipIds: Set<String> = emptySet(),
    val avatarState: AvatarState = AvatarState.IDLE,
    val pttActive: Boolean = false,
    /** Настроены ли STT и TTS в AI Hub (P0-2: при false PTT в доке disabled, показывается подсказка). */
    val voiceReady: Boolean = true,
    /** UI должен запросить системный диалог `RECORD_AUDIO` (пользователь нажал PTT). */
    val micPermissionPending: Boolean = false,
    /** Подсказка по разрешению микрофона для дока PTT (видна в любом пространстве, не только в Core). */
    val voiceDockNotice: String? = null,
    val sending: Boolean = false,
    val pendingCall: AgentCallPreview? = null,
    val collapsedTracePanels: Set<String> = emptySet(),
    val expandedTraceRows: Set<String> = emptySet(),
    val proposals: List<Sticker> = emptyList(),
    val error: String? = null,
    val statusNote: String? = null,
    val lastOpenedLink: String? = null,
    internal val localMessages: List<ChatMessage> = emptyList(),
    internal val localTraces: List<ToolTrace> = emptyList(),
    internal val localArtifacts: List<ArtifactCard> = emptyList(),
) {
    companion object {
        const val VOICE_PROMPT = "Закажи столик в «Пряном» на 20:00 на двоих"

        val DEFAULT_CHIPS: List<ContextChip> =
            listOf(
                ContextChip("chip_vault", "Vault", "Obsidian-заметки", "vault"),
                ContextChip("chip_rec", "Записи", "Транскрипты за сегодня", "memory"),
                ContextChip("chip_cal", "Календарь", "Свободные окна", "calendar"),
                ContextChip("chip_contacts", "Контакты", "Избранные", "contacts"),
                ContextChip("chip_esp", "ESP32", "Компаньон", "companion"),
            )

        /** Три профиля переключателя в шапке Core (air-gap / hybrid / cloud max). */
        val PROFILE_OPTIONS: List<RoutingProfile> =
            listOf(RoutingProfile.AIR_GAP, RoutingProfile.HYBRID, RoutingProfile.CLOUD_LOCAL)

        fun profileLabel(profile: RoutingProfile): String =
            when (profile) {
                RoutingProfile.AIR_GAP -> "Air-Gap Local"
                RoutingProfile.HYBRID -> "Гибридный"
                RoutingProfile.CLOUD_LOCAL -> "Cloud Max"
                RoutingProfile.LOCAL_CLOUD -> "Локально → облако"
            }

        /** Токены маршрутизации профиля (docs/01 §4.2). */
        fun profileEnabled(profile: RoutingProfile): Boolean = profile != RoutingProfile.AIR_GAP
    }
}

/** ViewModel пространства Core: потоковый чат агента, трейс инструментов, звонки и PTT. */
class CoreAgentViewModel(
    private val repository: AgentRepository,
    private val orchestrator: AgentOrchestrator,
    private val aiHub: AiHubRepository,
    private val stickerRepository: StickerRepository,
    private val voicePtt: VoicePttController? = null,
    private val micPermission: MicPermissionGate? = null,
) : ViewModel() {

    private val realVoice: Boolean = voicePtt != null && !voicePtt.simulated

    private val _ui =
        MutableStateFlow(
            CoreAgentUiState(
                profile = aiHub.routingProfile.value,
                // В prod до первого ответа контроллера PTT выключен (настройки STT/TTS ещё не проверены).
                voiceReady = !realVoice,
            )
        )
    val uiState: StateFlow<CoreAgentUiState> = _ui.asStateFlow()

    private var repoMessages: List<ChatMessage> = emptyList()
    private var repoTraces: List<ToolTrace> = emptyList()
    private var repoArtifacts: List<ArtifactCard> = emptyList()

    /** Удерживается ли кнопка PTT прямо сейчас (системный диалог отменяет жест → release). */
    private var pttHeld: Boolean = false

    init {
        viewModelScope.launch {
            repository.messages.collect { list ->
                repoMessages = list
                _ui.update { state ->
                    state.copy(messages = mergeMessages(list, state.localMessages))
                }
            }
        }
        viewModelScope.launch {
            repository.traces.collect { list ->
                repoTraces = list
                _ui.update { state -> state.copy(traces = mergeTraces(list, state.localTraces)) }
            }
        }
        viewModelScope.launch {
            repository.artifacts.collect { list ->
                repoArtifacts = list
                _ui.update { state ->
                    state.copy(artifacts = (list + state.localArtifacts).distinctBy { it.id })
                }
            }
        }
        viewModelScope.launch {
            repository.turns.collect { list -> _ui.update { it.copy(turns = list) } }
        }
        viewModelScope.launch {
            aiHub.routingProfile.collect { profile -> _ui.update { it.copy(profile = profile) } }
        }
        if (realVoice && voicePtt != null) {
            val controller = voicePtt
            viewModelScope.launch { controller.state.collect { voice -> applyVoiceState(voice) } }
            // Смена настроек в AI Hub (STT/TTS/профиль) перепроверяет готовность голоса.
            viewModelScope.launch { aiHub.sttSettings.collect { controller.refresh() } }
            viewModelScope.launch { aiHub.ttsSettings.collect { controller.refresh() } }
            viewModelScope.launch { aiHub.routingProfile.collect { controller.refresh() } }
        }
    }

    fun updateInput(text: String) {
        _ui.update { it.copy(input = text, error = null) }
    }

    fun toggleChip(id: String) {
        _ui.update { state ->
            val next = if (id in state.selectedChipIds) state.selectedChipIds - id else state.selectedChipIds + id
            state.copy(selectedChipIds = next)
        }
    }

    fun selectProfile(profile: RoutingProfile) {
        _ui.update { it.copy(profile = profile) }
        viewModelScope.launch { aiHub.setRoutingProfile(profile) }
    }

    fun toggleTracePanel(turnId: String) {
        _ui.update { state ->
            val next =
                if (turnId in state.collapsedTracePanels) state.collapsedTracePanels - turnId
                else state.collapsedTracePanels + turnId
            state.copy(collapsedTracePanels = next)
        }
    }

    fun toggleTraceRow(traceId: String) {
        _ui.update { state ->
            val next =
                if (traceId in state.expandedTraceRows) state.expandedTraceRows - traceId
                else state.expandedTraceRows + traceId
            state.copy(expandedTraceRows = next)
        }
    }

    fun send(textOverride: String? = null) {
        val state = _ui.value
        val text = (textOverride ?: state.input).trim()
        if (text.isEmpty() || state.sending) return
        val chips = state.availableChips.filter { it.id in state.selectedChipIds }
        _ui.update {
            it.copy(
                input = "",
                sending = true,
                error = null,
                pendingCall = null,
                avatarState = AvatarState.THINKING,
                statusNote = null,
            )
        }
        viewModelScope.launch {
            collectTurn(orchestrator.send(text, chips))
        }
    }

    /** Голосовой вопрос по записи (кнопка «Спросить агента» в деталях записи). */
    fun askAbout(recordingId: String) {
        if (_ui.value.sending) return
        _ui.update {
            it.copy(sending = true, error = null, pendingCall = null, avatarState = AvatarState.THINKING)
        }
        viewModelScope.launch { collectTurn(orchestrator.askAbout(recordingId)) }
    }

    fun confirmCall() {
        val pending = _ui.value.pendingCall ?: return
        if (_ui.value.sending) return
        _ui.update {
            it.copy(
                sending = true,
                pendingCall = null,
                avatarState = AvatarState.THINKING,
                statusNote = "Подтверждаю звонок…",
            )
        }
        viewModelScope.launch { collectTurn(orchestrator.confirmTool(pending.confirmationId)) }
    }

    fun cancelCall() {
        val pending = _ui.value.pendingCall ?: return
        orchestrator.cancelTurn(pending.turnId)
        _ui.update {
            it.copy(pendingCall = null, statusNote = "Звонок отменён, ничего не отправлено")
        }
    }

    fun onPttStart() {
        pttHeld = true
        if (realVoice && voicePtt != null) {
            _ui.update { it.copy(voiceDockNotice = null) }
            if (!_ui.value.voiceReady) {
                voicePtt.refresh()
                val hint = voicePtt.state.value.notice ?: VOICE_NOT_CONFIGURED
                _ui.update { it.copy(statusNote = hint) }
                return
            }
            if (micPermission != null && !micPermission.hasRecordAudioPermission()) {
                _ui.update { it.copy(micPermissionPending = true, error = null, statusNote = null) }
                return
            }
            _ui.update { it.copy(statusNote = null) }
            voicePtt.press()
            return
        }
        if (_ui.value.pttActive) return
        _ui.update {
            it.copy(pttActive = true, avatarState = AvatarState.LISTENING, statusNote = "Запись голоса…")
        }
    }

    /**
     * Результат системного диалога `RECORD_AUDIO`, запрошенного из UI по нажатию PTT.
     * Системный диалог отменяет жест удержания (release приходит раньше ответа), поэтому
     * запись стартует только при реально удерживаемой кнопке — иначе показываем подсказку.
     */
    fun onMicPermissionResult(granted: Boolean) {
        _ui.update { it.copy(micPermissionPending = false) }
        if (!granted) {
            _ui.update { it.copy(error = MIC_PERMISSION_DENIED, statusNote = null, voiceDockNotice = MIC_PERMISSION_DENIED) }
            return
        }
        val controller = voicePtt
        if (realVoice && controller != null) {
            if (!_ui.value.voiceReady) {
                controller.refresh()
                _ui.update { it.copy(statusNote = VOICE_NOT_CONFIGURED, voiceDockNotice = VOICE_NOT_CONFIGURED) }
                return
            }
            if (pttHeld) {
                _ui.update { it.copy(error = null, statusNote = null, voiceDockNotice = null) }
                controller.press()
            } else {
                _ui.update { it.copy(error = null, statusNote = MIC_PERMISSION_GRANTED, voiceDockNotice = MIC_PERMISSION_GRANTED) }
            }
        }
    }

    fun onPttRelease() {
        pttHeld = false
        if (realVoice && voicePtt != null) {
            voicePtt.release()
            return
        }
        if (!_ui.value.pttActive) return
        _ui.update {
            it.copy(pttActive = false, avatarState = AvatarState.THINKING, statusNote = "Распознаю речь…")
        }
        send(CoreAgentUiState.VOICE_PROMPT)
    }

    override fun onCleared() {
        if (realVoice && voicePtt != null && voicePtt.state.value.phase != PttPhase.IDLE) {
            voicePtt.cancel()
        }
        super.onCleared()
    }

    private fun applyVoiceState(voice: VoicePttState) {
        _ui.update { state ->
            when (voice.phase) {
                PttPhase.LISTENING ->
                    state.copy(
                        voiceReady = true,
                        pttActive = true,
                        avatarState = AvatarState.LISTENING,
                        statusNote = voice.notice ?: "Слушаю…",
                        error = null,
                    )
                PttPhase.THINKING ->
                    state.copy(
                        voiceReady = true,
                        pttActive = false,
                        avatarState = AvatarState.THINKING,
                        statusNote = voice.notice ?: "Думаю…",
                        error = null,
                    )
                PttPhase.SPEAKING ->
                    state.copy(
                        voiceReady = true,
                        pttActive = false,
                        avatarState = AvatarState.SPEAKING,
                        statusNote = voice.notice ?: "Отвечаю…",
                        error = null,
                    )
                PttPhase.ERROR ->
                    state.copy(
                        voiceReady = voice.voiceReady,
                        pttActive = false,
                        avatarState = AvatarState.OFFLINE_ERROR,
                        statusNote = null,
                        error = voice.error ?: "Не удалось выполнить голосовой запрос",
                    )
                PttPhase.IDLE ->
                    state.copy(
                        voiceReady = voice.voiceReady,
                        pttActive = false,
                        avatarState = if (state.sending) AvatarState.THINKING else AvatarState.IDLE,
                        statusNote = voice.notice,
                        error = voice.error,
                    )
            }
        }
    }

    internal companion object {
        const val VOICE_NOT_CONFIGURED = "Настройте STT и TTS в AI Hub"
        const val MIC_PERMISSION_DENIED = "Нет доступа к микрофону — разрешите доступ в настройках приложения"
        const val MIC_PERMISSION_GRANTED = "Доступ к микрофону получен — удерживайте кнопку микрофона"
    }

    fun acceptProposal(sticker: Sticker) {
        viewModelScope.launch {
            val created = stickerRepository.create(sticker.copy(status = StickerStatus.PENDING))
            if (created is com.potslab.potsy.core.common.AppResult.Success) {
                _ui.update { state ->
                    state.copy(
                        proposals = state.proposals.filterNot { it.id == sticker.id },
                        statusNote = "Стикер добавлен: ${sticker.title}",
                    )
                }
            } else {
                val message = (created as? com.potslab.potsy.core.common.AppResult.Error)?.message
                if (message != null && message.startsWith("Стикер уже существует")) {
                    // Инструмент tasks_create уже сохранил стикер в репозитории — предложение выполнено.
                    _ui.update { state ->
                        state.copy(
                            proposals = state.proposals.filterNot { it.id == sticker.id },
                            statusNote = "Стикер уже в списке: ${sticker.title}",
                        )
                    }
                } else {
                    _ui.update { it.copy(error = message ?: "Не удалось создать стикер") }
                }
            }
        }
    }

    fun dismissProposal(id: String) {
        _ui.update { state -> state.copy(proposals = state.proposals.filterNot { it.id == id }) }
    }

    fun openLink(target: String) {
        _ui.update { it.copy(lastOpenedLink = target) }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
            _ui.update {
                it.copy(
                    localMessages = emptyList(),
                    localTraces = emptyList(),
                    localArtifacts = emptyList(),
                    proposals = emptyList(),
                    pendingCall = null,
                    messages = emptyList(),
                    traces = emptyList(),
                    artifacts = emptyList(),
                    error = null,
                    statusNote = "История очищена",
                )
            }
        }
    }

    private suspend fun collectTurn(flow: Flow<AgentEvent>) {
        var sawDone = false
        try {
            flow.collect { event -> handleEvent(event) { sawDone = true } }
        } catch (cancelled: CancellationException) {
            // Оркестратор отменил сбор хода (cancelTurn): сбрасываем sending, иначе UI залипнет.
            _ui.update { state ->
                state.copy(
                    sending = false,
                    avatarState = if (state.error != null) AvatarState.OFFLINE_ERROR else AvatarState.IDLE,
                )
            }
            throw cancelled
        } catch (error: Throwable) {
            _ui.update {
                it.copy(
                    error = error.message ?: "Ошибка агента",
                    sending = false,
                    avatarState = AvatarState.OFFLINE_ERROR,
                )
            }
            return
        }
        _ui.update { state ->
            state.copy(
                sending = false,
                avatarState =
                    when {
                        state.error != null -> AvatarState.OFFLINE_ERROR
                        state.pendingCall != null -> AvatarState.IDLE
                        else -> AvatarState.IDLE
                    },
                statusNote = if (!sawDone && state.error == null) "Ход завершён" else state.statusNote,
            )
        }
    }

    private fun handleEvent(event: AgentEvent, onDone: () -> Unit) {
        when (event) {
            is AgentEvent.Delta -> {
                upsertLocalMessage(event.turnId, event.text, append = true, streaming = true, source = null)
                _ui.update { it.copy(avatarState = AvatarState.SPEAKING) }
            }
            is AgentEvent.ToolStarted -> {
                val trace =
                    ToolTrace(
                        id = event.traceId,
                        turnId = event.turnId,
                        name = event.name,
                        summary = "выполняется…",
                        status = ToolCallStatus.RUNNING,
                        startedAt = System.currentTimeMillis(),
                        durationMs = 0,
                        argumentsJson = event.argumentsJson,
                        resultPreview = "",
                    )
                _ui.update { state ->
                    val local = state.localTraces.filterNot { it.id == trace.id } + trace
                    state.copy(localTraces = local, traces = mergeTraces(repoTraces, local))
                }
            }
            is AgentEvent.ToolFinished -> {
                _ui.update { state ->
                    val existing = state.localTraces.firstOrNull { it.id == event.traceId }
                    val updated =
                        (existing ?: ToolTrace(event.traceId, event.turnId, event.name, "", event.status, 0, event.durationMs))
                            .copy(
                                status = event.status,
                                durationMs = event.durationMs,
                                resultPreview = event.resultPreview,
                                summary =
                                    event.pendingConfirmation?.description ?: event.resultPreview.ifBlank { event.name },
                            )
                    val local = state.localTraces.map { if (it.id == updated.id) updated else it } +
                        if (existing == null) listOf(updated) else emptyList()
                    state.copy(localTraces = local, traces = mergeTraces(repoTraces, local))
                }
            }
            is AgentEvent.Artifact -> {
                _ui.update { state ->
                    val local = state.localArtifacts.filterNot { it.id == event.card.id } + event.card
                    state.copy(localArtifacts = local, artifacts = (repoArtifacts + local).distinctBy { it.id })
                }
            }
            is AgentEvent.CallPreview -> {
                _ui.update {
                    it.copy(
                        pendingCall = AgentCallPreview(event.turnId, event.confirmationId, event.draft),
                        statusNote = "Звонок подготовлен — подтвердите",
                    )
                }
            }
            is AgentEvent.StickerProposal -> {
                _ui.update { state ->
                    state.copy(proposals = state.proposals.filterNot { it.id == event.sticker.id } + event.sticker)
                }
            }
            is AgentEvent.Done -> {
                val text = event.fullText.ifBlank { _ui.value.localMessages.lastOrNull { it.turnId == event.turnId }?.text.orEmpty() }
                upsertLocalMessage(event.turnId, text, append = false, streaming = false, source = event.source)
                onDone()
            }
            is AgentEvent.Error -> {
                _ui.update {
                    it.copy(error = event.message, sending = false, avatarState = AvatarState.OFFLINE_ERROR)
                }
            }
        }
    }

    private fun upsertLocalMessage(
        turnId: String,
        chunk: String,
        append: Boolean,
        streaming: Boolean,
        source: AgentSource?,
    ) {
        _ui.update { state ->
            val id = "local_$turnId"
            val existing = state.localMessages.firstOrNull { it.id == id }
            val text = if (append) (existing?.text.orEmpty() + chunk) else chunk
            val fallbackTimestamp =
                maxOf(System.currentTimeMillis(), (repoMessages.maxOfOrNull { it.timestamp } ?: 0L) + 1L)
            val message =
                ChatMessage(
                    id = id,
                    role = ChatRole.ASSISTANT,
                    text = text,
                    timestamp = existing?.timestamp ?: fallbackTimestamp,
                    source = source ?: existing?.source,
                    turnId = turnId,
                    isStreaming = streaming,
                )
            val local = state.localMessages.filterNot { it.id == id } + message
            state.copy(
                localMessages = local,
                messages = mergeMessages(repoMessages, local),
            )
        }
    }

    private fun mergeMessages(repo: List<ChatMessage>, local: List<ChatMessage>): List<ChatMessage> {
        val localIds = local.map { it.id }.toSet()
        return (repo.filterNot { it.id in localIds } + local).sortedBy { it.timestamp }
    }

    private fun mergeTraces(repo: List<ToolTrace>, local: List<ToolTrace>): List<ToolTrace> {
        val localIds = local.map { it.id }.toSet()
        return (repo.filterNot { it.id in localIds } + local).sortedBy { it.startedAt }
    }
}
