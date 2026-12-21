package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

/** Состояние живого аватара (docs/02 §3.1). */
@Serializable
enum class AvatarState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    AMBIENT_REC,
    CALL_ACTIVE,
    OFFLINE_ERROR,
}

/** Уровни аудио ≤ 30 Гц: RMS + три FFT-полосы (low/mid/high), нормированные 0..1. */
@Serializable
data class AudioLevel(
    val rms: Float = 0f,
    val low: Float = 0f,
    val mid: Float = 0f,
    val high: Float = 0f,
) {
    companion object {
        val Silent = AudioLevel()
    }
}

/** Пять пространств Spatial Deck (docs/01 §3.9). */
@Serializable
enum class PotsySpace(val label: String) {
    PULSE("Pulse"),
    CORE("Core"),
    STICKERS("Stickers"),
    VAULT("Vault"),
    LINK("Link"),
}
