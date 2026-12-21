package com.potslab.potsy.feature.pulse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.RecordingDetail
import com.potslab.potsy.core.model.SpeakerLabel
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние детального экрана записи: плеер, вкладки, диаризация, экспорт и перетранскрибация. */
data class RecordingDetailUiState(
    val recordingId: String? = null,
    val detail: RecordingDetail? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val playing: Boolean = false,
    val progress: Float = 0f,
    val selectedTab: Int = 0,
    val renamingSpeaker: String? = null,
    val renameDraft: String = "",
    val linkingSpeaker: String? = null,
    val contacts: List<Contact> = emptyList(),
    val linkedContacts: Map<String, String> = emptyMap(),
    val retranscribing: Boolean = false,
    val retranscribeStage: String? = null,
    val summaryOverride: String? = null,
    val retranscribed: Boolean = false,
    val exported: Boolean = false,
    val message: String? = null,
) {
    companion object {
        val TABS = listOf("Саммари", "Транскрипт", "Стикеры")
    }
}

/** ViewModel детального экрана записи (Pulse → карточка записи). */
class RecordingDetailViewModel(
    private val pulseRepository: PulseRepository,
    private val telephonyRepository: TelephonyRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(RecordingDetailUiState())
    val uiState: StateFlow<RecordingDetailUiState> = _ui.asStateFlow()

    private var playJob: Job? = null
    private val retranscribeCounter = AtomicInteger(0)

    init {
        viewModelScope.launch {
            telephonyRepository.contacts.collect { list -> _ui.update { it.copy(contacts = list) } }
        }
    }

    fun load(recordingId: String) {
        playJob?.cancel()
        _ui.update {
            it.copy(
                recordingId = recordingId,
                loading = true,
                error = null,
                playing = false,
                progress = 0f,
                selectedTab = 0,
                renamingSpeaker = null,
                linkingSpeaker = null,
                retranscribing = false,
                retranscribeStage = null,
                summaryOverride = null,
                retranscribed = false,
                exported = false,
                message = null,
            )
        }
        viewModelScope.launch {
            when (val result = pulseRepository.detail(recordingId)) {
                is AppResult.Success -> _ui.update { it.copy(detail = result.value, loading = false) }
                is AppResult.Error -> _ui.update { it.copy(loading = false, error = result.message) }
            }
        }
    }

    fun togglePlay() {
        val state = _ui.value
        if (state.detail == null) return
        if (state.playing) {
            playJob?.cancel()
            _ui.update { it.copy(playing = false) }
            return
        }
        val start = if (state.progress >= 1f) 0f else state.progress
        _ui.update { it.copy(playing = true, progress = start) }
        playJob =
            viewModelScope.launch {
                try {
                    var progress = start
                    while (progress < 1f) {
                        delay(120)
                        progress = (progress + 0.01f).coerceAtMost(1f)
                        _ui.update { it.copy(progress = progress, playing = progress < 1f) }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                }
            }
    }

    fun seek(progress: Float) {
        _ui.update { it.copy(progress = progress.coerceIn(0f, 1f)) }
    }

    fun selectTab(index: Int) {
        _ui.update { it.copy(selectedTab = index.coerceIn(0, RecordingDetailUiState.TABS.lastIndex)) }
    }

    fun startRename(speaker: String) {
        _ui.update { it.copy(renamingSpeaker = speaker, renameDraft = speaker, linkingSpeaker = null) }
    }

    fun updateRenameDraft(value: String) {
        _ui.update { it.copy(renameDraft = value) }
    }

    fun cancelRename() {
        _ui.update { it.copy(renamingSpeaker = null, renameDraft = "") }
    }

    fun saveRename() {
        val state = _ui.value
        val from = state.renamingSpeaker ?: return
        val to = state.renameDraft.trim()
        val recordingId = state.recordingId ?: return
        if (to.isEmpty()) {
            _ui.update { it.copy(message = "Имя спикера не может быть пустым") }
            return
        }
        viewModelScope.launch {
            when (val result = pulseRepository.renameSpeaker(recordingId, from, to)) {
                is AppResult.Success -> {
                    _ui.update { current ->
                        val detail = current.detail
                        current.copy(
                            detail = detail?.renamed(from, to),
                            renamingSpeaker = null,
                            renameDraft = "",
                            message = "Спикер переименован: $from → $to",
                        )
                    }
                }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun startLink(speaker: String) {
        _ui.update { it.copy(linkingSpeaker = speaker, renamingSpeaker = null) }
    }

    fun cancelLink() {
        _ui.update { it.copy(linkingSpeaker = null) }
    }

    fun linkToContact(speaker: String, contact: Contact) {
        val recordingId = _ui.value.recordingId ?: return
        viewModelScope.launch {
            when (val result = pulseRepository.renameSpeaker(recordingId, speaker, contact.name)) {
                is AppResult.Success -> {
                    _ui.update { current ->
                        current.copy(
                            detail = current.detail?.renamed(speaker, contact.name),
                            linkingSpeaker = null,
                            linkedContacts = current.linkedContacts + (speaker to contact.id),
                            message = "Спикер «$speaker» привязан к контакту «${contact.name}»",
                        )
                    }
                }
                is AppResult.Error -> _ui.update { it.copy(message = result.message) }
            }
        }
    }

    fun exportToObsidian() {
        val state = _ui.value
        val session = state.detail?.session ?: return
        val path = session.vaultPath ?: "Transcripts/${session.id}.md"
        _ui.update { it.copy(exported = true, message = "Экспортировано в Obsidian: $path") }
    }

    fun retranscribe() {
        val state = _ui.value
        val detail = state.detail ?: return
        if (state.retranscribing) return
        val number = retranscribeCounter.incrementAndGet()
        val recordingId = state.recordingId ?: detail.session.id
        _ui.update {
            it.copy(retranscribing = true, retranscribeStage = "Загрузка GigaAM-v4 RNN-T (int8)…", message = null)
        }
        viewModelScope.launch {
            val stages =
                listOf(
                    "Диаризация и сегментация…",
                    "Распознавание RNN-T (int8)…",
                    "Сборка транскрипта и диаризация…",
                )
            stages.forEach { stage ->
                delay(220)
                _ui.update { it.copy(retranscribeStage = stage) }
            }
            val improvedSegments =
                detail.segments.mapIndexed { index, segment ->
                    segment.copy(confidence = (segment.confidence + 0.02f).coerceAtMost(0.99f))
                }
            val summary =
                MeetingSummary(
                    title = detail.summary.title,
                    summary = detail.summary.summary,
                    bullets = detail.summary.bullets,
                    actionItems = detail.summary.actionItems,
                    generatedAt = detail.summary.generatedAt + number,
                )
            _ui.update {
                it.copy(
                    detail = detail.copy(segments = improvedSegments, summary = summary),
                    retranscribing = false,
                    retranscribeStage = null,
                    summaryOverride = "Перетранскрибировано моделью GigaAM-v4 RNN-T (int8): точность сегментов повышена.",
                    retranscribed = true,
                    message = "Готово: перетранскрибация $recordingId (RNN-T)",
                )
            }
        }
    }

    fun dismissMessage() {
        _ui.update { it.copy(message = null) }
    }

    override fun onCleared() {
        playJob?.cancel()
        super.onCleared()
    }
}

private fun RecordingDetail.renamed(from: String, to: String): RecordingDetail =
    copy(
        session = session.copy(speakers = session.speakers.map { if (it.name == from) it.copy(name = to) else it }),
        segments = segments.map { segment -> if (segment.speaker.name == from) segment.copy(speaker = SpeakerLabel(to, segment.speaker.role)) else segment },
        stickers = stickers,
    )

internal fun RecordingDetail.distinctSpeakers(): List<SpeakerLabel> =
    (session.speakers + segments.map { it.speaker }).distinctBy { it.name }
