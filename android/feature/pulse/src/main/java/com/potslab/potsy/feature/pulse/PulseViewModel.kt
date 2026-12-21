package com.potslab.potsy.feature.pulse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.model.DailyDigest
import com.potslab.potsy.core.model.DigestPoint
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.PulseFeed
import com.potslab.potsy.core.model.QuoteCard
import com.potslab.potsy.core.model.RecordingSession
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
) {
    companion object {
        const val WIDGET_COUNT = 4
    }
}

/** ViewModel Pulse: наблюдает ленту и стикеры, принимает/отклоняет предложения, оценивает тезисы. */
class PulseViewModel(
    private val pulseRepository: PulseRepository,
    private val stickerRepository: StickerRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(PulseUiState())
    val uiState: StateFlow<PulseUiState> = _ui.asStateFlow()

    init {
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
}
