package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.VoicePttState
import kotlinx.coroutines.flow.StateFlow

/**
 * Голосовой PTT-пайплайн prod: захват PCM 16 кГц → VAD/уровни → STT → агент → TTS → воспроизведение.
 * В demo контроллер не используется (PTT остаётся mock-поведением `CoreAgentViewModel`).
 */
interface VoicePttController {
    val state: StateFlow<VoicePttState>

    /** Уровни входного микрофона (LISTENING) или исходящего TTS (SPEAKING), ≤ 30 Гц. */
    val levels: StateFlow<AudioLevel>

    /** false у demo-заглушки: оболочка сохраняет прежнее mock-поведение PTT. */
    val simulated: Boolean get() = false

    /** Перепроверить готовность STT/TTS (после смены настроек в AI Hub). */
    fun refresh() {}

    /** Пользователь нажал и удерживает PTT. */
    fun press()

    /** Пользователь отпустил PTT: распознавание → агент → озвучивание. */
    fun release()

    /** Отменить текущий цикл (запись/распознавание/ответ/озвучивание). */
    fun cancel()
}

/**
 * Проверка runtime-разрешения `RECORD_AUDIO`. Системный диалог запрашивает UI по действию
 * пользователя (PTT/запись); в demo разрешение не требуется (mock-поведение).
 */
fun interface MicPermissionGate {
    fun hasRecordAudioPermission(): Boolean
}
