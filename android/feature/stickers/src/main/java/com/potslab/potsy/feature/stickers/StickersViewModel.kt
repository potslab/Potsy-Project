package com.potslab.potsy.feature.stickers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Состояние пространства Stickers: фильтры, список по статусу, редактор стикера. */
data class StickersUiState(
    val all: List<Sticker> = emptyList(),
    val statusFilter: StickerStatus = StickerStatus.PENDING,
    val typeFilter: StickerType? = null,
    val editing: Sticker? = null,
    val editTitle: String = "",
    val editSubtitle: String = "",
    val message: String? = null,
) {
    val visible: List<Sticker>
        get() =
            all.filter { sticker ->
                sticker.status == statusFilter && (typeFilter == null || sticker.type == typeFilter)
            }

    val counts: Map<StickerStatus, Int>
        get() = StickerStatus.entries.associateWith { status -> all.count { it.status == status } }

    val typeCounts: Map<StickerType, Int>
        get() = StickerType.entries.associateWith { type -> all.count { it.type == type } }

    companion object {
        val STATUS_TABS = listOf("Новые", "Принятые", "Отклонённые", "Архив")
        val STATUS_ORDER = listOf(StickerStatus.PENDING, StickerStatus.ACCEPTED, StickerStatus.DECLINED, StickerStatus.ARCHIVED)
    }
}

/**
 * ViewModel Stickers: приём/отклонение/архив с необратимым переходом статуса,
 * фильтр по 7 типам, редактирование заголовка/подробностей перед принятием.
 */
class StickersViewModel(
    private val repository: StickerRepository,
) : ViewModel() {

    private val _ui = MutableStateFlow(StickersUiState())
    val uiState: StateFlow<StickersUiState> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            repository.stickers.collect { list ->
                _ui.update { state ->
                    val refreshed = state.editing?.let { editing -> list.firstOrNull { it.id == editing.id } ?: editing }
                    state.copy(all = list, editing = refreshed)
                }
            }
        }
    }

    fun setStatusFilter(status: StickerStatus) {
        _ui.update { it.copy(statusFilter = status) }
    }

    fun setStatusTab(index: Int) {
        val status = StickersUiState.STATUS_ORDER.getOrNull(index) ?: return
        setStatusFilter(status)
    }

    fun setTypeFilter(type: StickerType?) {
        _ui.update { it.copy(typeFilter = type) }
    }

    fun accept(id: String) {
        val title = _ui.value.all.firstOrNull { it.id == id }?.title.orEmpty()
        viewModelScope.launch {
            when (repository.accept(id)) {
                is AppResult.Success -> _ui.update { it.copy(message = "Принято: $title", editing = null) }
                is AppResult.Error -> _ui.update { it.copy(message = "Не удалось принять: $title") }
            }
        }
    }

    fun decline(id: String) {
        val title = _ui.value.all.firstOrNull { it.id == id }?.title.orEmpty()
        viewModelScope.launch {
            when (repository.decline(id)) {
                is AppResult.Success -> _ui.update { it.copy(message = "Отклонено: $title", editing = null) }
                is AppResult.Error -> _ui.update { it.copy(message = "Не удалось отклонить: $title") }
            }
        }
    }

    fun archive(id: String) {
        val title = _ui.value.all.firstOrNull { it.id == id }?.title.orEmpty()
        viewModelScope.launch {
            when (repository.archive(id)) {
                is AppResult.Success -> _ui.update { it.copy(message = "В архиве: $title", editing = null) }
                is AppResult.Error -> _ui.update { it.copy(message = "Не удалось архивировать: $title") }
            }
        }
    }

    fun restore(id: String) {
        val sticker = _ui.value.all.firstOrNull { it.id == id } ?: return
        viewModelScope.launch {
            when (repository.update(sticker.copy(status = StickerStatus.PENDING))) {
                is AppResult.Success -> _ui.update { it.copy(message = "Возвращён в новые: ${sticker.title}") }
                is AppResult.Error -> _ui.update { it.copy(message = "Не удалось вернуть стикер") }
            }
        }
    }

    fun openEdit(id: String) {
        val sticker = _ui.value.all.firstOrNull { it.id == id } ?: return
        _ui.update {
            it.copy(
                editing = sticker,
                editTitle = sticker.title,
                editSubtitle = sticker.subtitle,
            )
        }
    }

    fun openEditByTitle(title: String) {
        val sticker = _ui.value.all.firstOrNull { it.title == title } ?: return
        openEdit(sticker.id)
    }

    fun updateEditTitle(value: String) {
        _ui.update { it.copy(editTitle = value) }
    }

    fun updateEditSubtitle(value: String) {
        _ui.update { it.copy(editSubtitle = value) }
    }

    fun closeEdit() {
        _ui.update { it.copy(editing = null) }
    }

    fun saveEdit(acceptAfter: Boolean = true) {
        val state = _ui.value
        val editing = state.editing ?: return
        val title = state.editTitle.trim()
        if (title.isEmpty()) {
            _ui.update { it.copy(message = "Заголовок не может быть пустым") }
            return
        }
        val updated =
            editing.copy(
                title = title,
                subtitle = state.editSubtitle.trim(),
                status = if (acceptAfter && editing.status == StickerStatus.PENDING) StickerStatus.ACCEPTED else editing.status,
                draft = editing.draft.copy(title = title, subtitle = state.editSubtitle.trim()),
            )
        viewModelScope.launch {
            when (repository.update(updated)) {
                is AppResult.Success ->
                    _ui.update {
                        it.copy(
                            editing = null,
                            message = if (acceptAfter) "Сохранено и принято: $title" else "Сохранено: $title",
                        )
                    }
                is AppResult.Error -> _ui.update { it.copy(message = "Не удалось сохранить стикер") }
            }
        }
    }

    fun clearMessage() {
        _ui.update { it.copy(message = null) }
    }
}
