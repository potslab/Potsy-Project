package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.PttState
import kotlinx.coroutines.flow.StateFlow

/**
 * Голосовой PTT-пайплайн prod: захват PCM 16 кГц → VAD/уровни → STT → агент → TTS → воспроизведение.
 * В demo контроллер не используется (PTT остаётся mock-поведением `CoreAgentViewModel`).
 */
interface VoicePttController {
    val state: StateFlow<PttState>

    /** Уровни входного микрофона (LISTENING) или исходящего TTS (SPEAKING), ≤ 30 Гц. */
    val levels: StateFlow<AudioLevel>

    /** Перепроверить готовность STT/TTS (после смены настроек в AI Hub). */
    fun refresh() {}

    /** Пользователь нажал и удерживает PTT. */
    fun press()

    /** Пользователь отпустил PTT: распознавание → агент → озвучивание. */
    fun release()

    /** Отменить текущий цикл (запись/распознавание/ответ/озвучивание). */
    fun cancel()
}
