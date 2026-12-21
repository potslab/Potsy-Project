package com.potslab.potsy.core.common

import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Шина уровней аудио ≤ 30 Гц: источник (запись/PTT/TTS) публикует [AudioLevel],
 * аватар и индикаторы подписываются на [audioLevel]. [simulate] — демо-симулятор речи.
 */
class AudioLevelBus(
    private val dispatchers: DispatcherProvider = AppDispatchers,
) {
    private val _audioLevel = MutableStateFlow(AudioLevel.Silent)

    val audioLevel: StateFlow<AudioLevel> = _audioLevel.asStateFlow()

    fun publish(level: AudioLevel) {
        _audioLevel.value = level.sanitized()
    }

    /**
     * Публикует синтетические FFT-полосы с частотой ~30 Гц до отмены [scope].
     * [listener] получает каждый опубликованный уровень (для UI-симулятора и тестов).
     */
    fun simulate(
        scope: CoroutineScope,
        state: AvatarState = AvatarState.LISTENING,
        listener: ((AudioLevel) -> Unit)? = null,
        intervalMs: Long = 33L,
    ): Job =
        scope.launch(dispatchers.default) {
            var tick = 0L
            while (isActive) {
                val level = syntheticLevel(state, tick)
                _audioLevel.value = level
                listener?.invoke(level)
                tick++
                delay(intervalMs)
            }
        }

    fun reset() {
        _audioLevel.value = AudioLevel.Silent
    }

    companion object {
        /** Детерминированная «речь»: сумма синусоид, привязанная к состоянию аватара. */
        fun syntheticLevel(state: AvatarState, tick: Long): AudioLevel {
            val t = tick / 30.0
            val envelope = 0.55 + 0.45 * sin(2 * PI * 0.7 * t)
            fun wave(freq: Double, phase: Double): Float =
                ((sin(2 * PI * freq * t + phase) + 1.0) / 2.0).toFloat().coerceIn(0f, 1f)
            val low = wave(1.3, 0.0) * envelope.toFloat()
            val mid = wave(2.9, 0.8) * envelope.toFloat()
            val high = wave(5.1, 1.7) * envelope.toFloat()
            return when (state) {
                AvatarState.LISTENING ->
                    AudioLevel(
                        rms = (0.35f + 0.45f * abs(sin(2 * PI * 1.1 * t)).toFloat()).coerceIn(0f, 1f),
                        low = (0.25f + 0.65f * low).coerceIn(0f, 1f),
                        mid = (0.15f + 0.55f * mid).coerceIn(0f, 1f),
                        high = (0.05f + 0.35f * high).coerceIn(0f, 1f),
                    )
                AvatarState.SPEAKING ->
                    AudioLevel(
                        rms = (0.4f + 0.4f * abs(sin(2 * PI * 1.6 * t)).toFloat()).coerceIn(0f, 1f),
                        low = (0.15f + 0.4f * low).coerceIn(0f, 1f),
                        mid = (0.35f + 0.6f * mid).coerceIn(0f, 1f),
                        high = (0.25f + 0.6f * high).coerceIn(0f, 1f),
                    )
                AvatarState.AMBIENT_REC ->
                    AudioLevel(
                        rms = (0.12f + 0.18f * abs(sin(2 * PI * 0.5 * t)).toFloat()).coerceIn(0f, 1f),
                        low = (0.2f + 0.5f * low).coerceIn(0f, 1f),
                        mid = (0.05f + 0.2f * mid).coerceIn(0f, 1f),
                        high = (0.02f + 0.1f * high).coerceIn(0f, 1f),
                    )
                AvatarState.CALL_ACTIVE ->
                    AudioLevel(
                        rms = (0.3f + 0.4f * abs(sin(2 * PI * 1.0 * t)).toFloat()).coerceIn(0f, 1f),
                        low = (0.3f + 0.5f * low).coerceIn(0f, 1f),
                        mid = (0.3f + 0.5f * mid).coerceIn(0f, 1f),
                        high = (0.15f + 0.4f * high).coerceIn(0f, 1f),
                    )
                AvatarState.IDLE, AvatarState.THINKING, AvatarState.OFFLINE_ERROR ->
                    AudioLevel(
                        rms = (0.04f + 0.08f * abs(sin(2 * PI * 0.4 * t)).toFloat()).coerceIn(0f, 1f),
                        low = 0.1f + 0.1f * low,
                        mid = 0.05f + 0.05f * mid,
                        high = 0.02f + 0.03f * high,
                    )
            }
        }
    }
}

private fun AudioLevel.sanitized(): AudioLevel =
    AudioLevel(
        rms = rms.coerceIn(0f, 1f),
        low = low.coerceIn(0f, 1f),
        mid = mid.coerceIn(0f, 1f),
        high = high.coerceIn(0f, 1f),
    )
