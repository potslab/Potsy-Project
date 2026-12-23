package com.potslab.potsy.feature.pulse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.MicPermissionGate
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.DailyDigest
import com.potslab.potsy.core.model.DigestPoint
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.PulseFeed
import com.potslab.potsy.core.model.QuoteCard
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние пространства Pulse: виджеты дня, предлагаемые действия, лента записей. */
data class PulseUiState(
    val feed: PulseFeed? = null,
    val recordings: List<RecordingSession> = emptyList(),
    val digest: DailyDigest? = null,
    val digestPoints: List<DigestPoint> = emptyList(),
    val promises: List<PromiseItem> = emptyList(),
    val phrase: QuoteCard? = null,
    val pendingStickers: List<Sticker> = emptyList(),
    val pendingCount: Int = 0,
    val widgetPage: Int = 0,
    val exportedPhrase: Boolean = false,
    val message: String? = null,
    /** Идёт ли фоновый захват (PotsyAudioService/DefaultAudioPipelineService в prod, mock в demo). */
    val captureRunning: Boolean = false,
    val captureSource: RecordingSource? = null,
    val captureElapsedMs: Long = 0,
    val captureNotice: String? = null,
    val captureError: String? = null,
    /** UI должен запросить системный диалог `RECORD_AUDIO`. */
    val micPermissionPending: Boolean = false,
) {
    companion object {
        const val WIDGET_COUNT = 4
    }
}

/** ViewModel Pulse: наблюдает ленту и стикеры, принимает/отклоняет предложения, оценивает тезисы. */
class PulseViewModel(
    private val pulseRepository: PulseRepository,
    private val stickerRepository: StickerRepository,
    private val audioPipeline: AudioPipelineService? = null,
    private val micPermission: MicPermissionGate? = null,
) : ViewModel() {

    private val _ui = MutableStateFlow(PulseUiState())
    val uiState: StateFlow<PulseUiState> = _ui.asStateFlow()

    init {
        if (audioPipeline != null) {
            viewModelScope.launch {
                audioPipeline.state.collect { capture ->
                    _ui.update {
                        it.copy(
                            captureRunning = capture.running,
                            captureSource = capture.source,
                            captureElapsedMs = capture.elapsedMs,
                        )
                    }
                }
            }
            viewModelScope.launch {
                audioPipeline.events.collect { event -> handleCaptureEvent(event) }
            }
        }
        viewModelScope.launch {
            pulseRepository.feed.collect { feed ->
                _ui.update { state ->
                    state.copy(
                        feed = feed,
                        recordings = feed.recordings,
                        digest = feed.digest,
                        digestPoints = feed.digest.keyPoints,
                        promises = feed.promises.ifEmpty { feed.digest.promises },
                        phrase = feed.phraseOfDay,
                    )
                }
            }
        }
        viewModelScope.launch {
            stickerRepository.stickers.collect { list ->
                _ui.update { state ->
                    state.copy(
                        pendingStickers = list.filter { it.status == StickerStatus.PENDING },
                        pendingCount = list.count { it.status == StickerStatus.PENDING },
                    )
                }
            }
        }
        viewModelScope.launch {
            stickerRepository.pendingCount.collect { count ->
                _ui.update { it.copy(pendingCount = count) }
            }
        }
    }

    fun selectWidget(page: Int) {
        _ui.update { it.copy(widgetPage = page.coerceIn(0, PulseUiState.WIDGET_COUNT - 1)) }
    }

    fun acceptSticker(id: String) {
        viewModelScope.launch {
            val title = _ui.value.pendingStickers.firstOrNull { it.id == id }?.title.orEmpty()
            val result = stickerRepository.accept(id)
            _ui.update {
                it.copy(
                    message =
                        if (result is com.potslab.potsy.core.common.AppResult.Success) "Принято: $title"
                        else "Не удалось принять стикер",
                )
            }
        }
    }

    fun declineSticker(id: String) {
        viewModelScope.launch {
            val title = _ui.value.pendingStickers.firstOrNull { it.id == id }?.title.orEmpty()
            val result = stickerRepository.decline(id)
            _ui.update {
                it.copy(
                    message =
                        if (result is com.potslab.potsy.core.common.AppResult.Success) "Отклонено: $title"
                        else "Не удалось отклонить стикер",
                )
            }
        }
    }

    fun acceptAllVisible() {
        viewModelScope.launch {
            val pending = _ui.value.pendingStickers
            pending.forEach { stickerRepository.accept(it.id) }
            _ui.update { it.copy(message = "Принято стикеров: ${pending.size}") }
        }
    }

    fun togglePromise(id: String) {
        viewModelScope.launch { pulseRepository.togglePromise(id) }
    }

    fun ratePoint(pointId: String, rating: Int) {
        viewModelScope.launch {
            val current = _ui.value.digestPoints.firstOrNull { it.id == pointId }?.rating ?: 0
            val next = if (current == rating) 0 else rating
            pulseRepository.rateDigestPoint(pointId, next)
        }
    }

    fun exportPhrase() {
        val phrase = _ui.value.phrase ?: return
        _ui.update {
            it.copy(
                exportedPhrase = true,
                message = "Карточка «Фраза дня» сохранена: Quotes/${phrase.id}.png",
            )
        }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }

    /** Кнопка «Записать»/«Стоп» в Pulse: старт/остановка захвата с микрофона телефона. */
    fun onToggleCapture() {
        val pipeline = audioPipeline ?: return
        if (pipeline.state.value.running) {
            pipeline.stopCapture()
            return
        }
        if (micPermission != null && !micPermission.hasRecordAudioPermission()) {
            _ui.update { it.copy(micPermissionPending = true, captureError = null) }
            return
        }
        startPhoneCapture(pipeline)
    }

    /** Результат системного диалога `RECORD_AUDIO`, запрошенного из UI по кнопке «Записать». */
    fun onMicPermissionResult(granted: Boolean) {
        _ui.update { it.copy(micPermissionPending = false) }
        if (!granted) {
            _ui.update { it.copy(captureError = MIC_PERMISSION_DENIED) }
            return
        }
        val pipeline = audioPipeline ?: return
        _ui.update { it.copy(captureError = null) }
        if (!pipeline.state.value.running) startPhoneCapture(pipeline)
    }

    fun clearCaptureError() {
        _ui.update { it.copy(captureError = null) }
    }

    private fun startPhoneCapture(pipeline: AudioPipelineService) {
        _ui.update { it.copy(captureError = null) }
        pipeline.startCapture(RecordingSource.PHONE)
    }

    private fun handleCaptureEvent(event: CaptureEvent) {
        when (event) {
            is CaptureEvent.Started -> _ui.update { it.copy(captureNotice = "Идёт запись…", captureError = null) }
            is CaptureEvent.Level -> Unit
            is CaptureEvent.Segment -> Unit
            is CaptureEvent.VaultSaved -> _ui.update { it.copy(captureNotice = "Запись сохранена") }
            is CaptureEvent.Stopped -> _ui.update { state ->
                state.copy(
                    captureNotice = if (state.captureNotice == "Запись сохранена") state.captureNotice else "Запись остановлена",
                )
            }
            is CaptureEvent.Error -> _ui.update { it.copy(captureError = event.message, captureNotice = null) }
        }
    }

    internal companion object {
        const val MIC_PERMISSION_DENIED = "Нет доступа к микрофону — разрешите доступ в настройках приложения"
    }
}
