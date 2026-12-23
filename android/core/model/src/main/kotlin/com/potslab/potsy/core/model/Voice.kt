package com.potslab.potsy.core.model

/** Фаза голосового PTT-цикла: удержание → распознавание → ответ агента → озвучивание. */
enum class PttPhase { IDLE, LISTENING, THINKING, SPEAKING, ERROR }

/**
 * Состояние голосового PTT-контроллера (prod). В demo PTT остаётся mock-поведением ViewModel.
 * [voiceReady] — настроены ли STT и TTS в AI Hub; [notice]/[error] — только пользовательские строки.
 */
data class VoicePttState(
    val phase: PttPhase = PttPhase.IDLE,
    val voiceReady: Boolean = true,
    val notice: String? = null,
    val error: String? = null,
    val transcript: String? = null,
    val answer: String? = null,
) {
    val listening: Boolean get() = phase == PttPhase.LISTENING

    val speaking: Boolean get() = phase == PttPhase.SPEAKING
}
