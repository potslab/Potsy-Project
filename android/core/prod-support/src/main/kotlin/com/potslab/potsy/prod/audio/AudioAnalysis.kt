package com.potslab.potsy.prod.audio

import com.potslab.potsy.core.engine.openai.PcmMath
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.VadSettings
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Анализатор PCM 16 кГц mono 16-bit LE → [AudioLevel] (RMS + три FFT-полосы low/mid/high, 0..1).
 * Полосы считаются через алгоритм Гёрцеля по бинам окна Ханна; сглаживание — EMA (α = 0.5).
 * Уровни кадров 20 мс (640 байт); полоса low 60–250 Гц, mid 250–2000 Гц, high 2000–6000 Гц.
 */
class AudioLevelAnalyzer(
    private val sampleRate: Int = DEFAULT_SAMPLE_RATE,
) {
    private var previous: AudioLevel = AudioLevel.Silent

    fun reset() {
        previous = AudioLevel.Silent
    }

    fun analyze(pcm: ByteArray): AudioLevel {
        val samples = pcm.size / 2
        if (samples < 4) return smooth(AudioLevel.Silent)
        val raw = rawLevel(pcm, samples)
        return smooth(raw)
    }

    private fun rawLevel(pcm: ByteArray, samples: Int): AudioLevel {
        val window = hannWindow(samples)
        val scale = 4f / samples
        val low = bandLevel(pcm, samples, window, 60f, 250f) * scale
        val mid = bandLevel(pcm, samples, window, 250f, 2000f) * scale
        val high = bandLevel(pcm, samples, window, 2000f, 6000f) * scale
        val rms = (PcmMath.rms16le(pcm) * DISPLAY_RMS_GAIN).coerceIn(0f, 1f)
        return AudioLevel(
            rms = rms,
            low = low.coerceIn(0f, 1f),
            mid = mid.coerceIn(0f, 1f),
            high = high.coerceIn(0f, 1f),
        )
    }

    private fun smooth(raw: AudioLevel): AudioLevel {
        val mixed =
            AudioLevel(
                rms = previous.rms * EMA_PREV + raw.rms * EMA_NEW,
                low = previous.low * EMA_PREV + raw.low * EMA_NEW,
                mid = previous.mid * EMA_PREV + raw.mid * EMA_NEW,
                high = previous.high * EMA_PREV + raw.high * EMA_NEW,
            )
        previous = mixed
        return mixed
    }

    private fun bandLevel(pcm: ByteArray, samples: Int, window: FloatArray, startHz: Float, endHz: Float): Float {
        val nyquistBin = samples / 2 - 1
        val startBin = max(1, ceil(startHz * samples / sampleRate).toInt())
        val endBin = min(nyquistBin, floor(endHz * samples / sampleRate).toInt())
        if (endBin < startBin) return 0f
        var energy = 0.0
        for (bin in startBin..endBin) {
            val coeff = 2.0 * cos(2.0 * Math.PI * bin / samples)
            var s1 = 0.0
            var s2 = 0.0
            var i = 0
            var sampleIndex = 0
            while (i + 1 < pcm.size) {
                val sample = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toDouble() / 32768.0
                val value = sample * window[sampleIndex]
                val s0 = value + coeff * s1 - s2
                s2 = s1
                s1 = s0
                i += 2
                sampleIndex++
            }
            val power = (s1 * s1 + s2 * s2 - coeff * s1 * s2).coerceAtLeast(0.0)
            energy += power
        }
        return sqrt(energy).toFloat()
    }

    private fun hannWindow(samples: Int): FloatArray {
        if (samples <= 1) return FloatArray(samples) { 1f }
        return FloatArray(samples) { n ->
            (0.5 * (1.0 - cos(2.0 * Math.PI * n / (samples - 1)))).toFloat()
        }
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 16_000
        private const val DISPLAY_RMS_GAIN = 2.5f
        private const val EMA_PREV = 0.5f
        private const val EMA_NEW = 0.5f
    }
}

/** Закрытый VAD-сегмент (без PCM: распознавание идёт по полному WAV сессии). */
data class VadSegment(
    val startMs: Long,
    val endMs: Long,
    val speechMs: Long,
    val peakRms: Float,
)

data class VadFrameResult(
    val level: AudioLevel,
    val speech: Boolean,
    val finalized: List<VadSegment>,
)

/**
 * Энергетический VAD: RMS кадра (20 мс) сравнивается с порогом из [VadSettings].
 * Шкала `threshold` (0..1) UI отображается в RMS: `threshold × 0.25`, чувствительность
 * понижает порог (0 → ×1.3, 1 → ×0.7). Тишина ≥ `silencePauseMs` закрывает сегмент,
 * речь короче `minSpeechMs` отбрасывается, пауза ≤ `mergeGapMs` склеивает сегменты.
 */
class VadSegmenter(
    private val settings: VadSettings = VadSettings(),
    private val analyzer: AudioLevelAnalyzer = AudioLevelAnalyzer(),
    private val sampleRate: Int = AudioLevelAnalyzer.DEFAULT_SAMPLE_RATE,
) {
    private val thresholdRms = effectiveThresholdRms(settings).toDouble()
    private var activeStartMs = -1L
    private var activeLastSpeechEndMs = -1L
    private var activeSpeechMs = 0L
    private var activePeakRms = 0f
    private var silenceMs = 0L
    private var pending: VadSegment? = null

    fun process(frame: ByteArray, frameStartMs: Long): VadFrameResult {
        val level = analyzer.analyze(frame)
        val samples = frame.size / 2
        if (samples <= 0) return VadFrameResult(level, speech = false, finalized = emptyList())
        val frameMs = (samples * 1000L / sampleRate).coerceAtLeast(1L)
        val frameEndMs = frameStartMs + frameMs
        val rms = PcmMath.rms16le(frame)
        val speech = rms >= thresholdRms
        val finalized = ArrayList<VadSegment>()
        if (activeStartMs < 0L) {
            if (speech) {
                val previous = pending
                if (previous != null && frameStartMs - previous.endMs <= settings.mergeGapMs) {
                    activeStartMs = previous.startMs
                    activeSpeechMs = previous.speechMs + frameMs
                    activePeakRms = max(previous.peakRms, rms)
                    pending = null
                } else {
                    if (previous != null) {
                        finalized += previous
                        pending = null
                    }
                    activeStartMs = frameStartMs
                    activeSpeechMs = frameMs
                    activePeakRms = rms
                }
                activeLastSpeechEndMs = frameEndMs
                silenceMs = 0L
            }
        } else if (speech) {
            activeSpeechMs += frameMs
            activeLastSpeechEndMs = frameEndMs
            activePeakRms = max(activePeakRms, rms)
            silenceMs = 0L
        } else {
            silenceMs += frameMs
            if (silenceMs >= settings.silencePauseMs) {
                closeActive(finalized)
            }
        }
        return VadFrameResult(level, speech, finalized)
    }

    /** Завершить сессию: выдать незакрытый сегмент и ожидающий склейки. */
    fun flush(): List<VadSegment> {
        val out = ArrayList<VadSegment>()
        closeActive(out)
        pending?.let { out += it }
        pending = null
        return out
    }

    private fun closeActive(out: MutableList<VadSegment>) {
        val start = activeStartMs
        if (start >= 0L && activeSpeechMs >= settings.minSpeechMs) {
            val segment = VadSegment(start, activeLastSpeechEndMs, activeSpeechMs, activePeakRms)
            val previous = pending
            if (previous != null && start - previous.endMs <= settings.mergeGapMs) {
                pending =
                    VadSegment(
                        startMs = previous.startMs,
                        endMs = segment.endMs,
                        speechMs = previous.speechMs + segment.speechMs,
                        peakRms = max(previous.peakRms, segment.peakRms),
                    )
            } else {
                if (previous != null) out += previous
                pending = segment
            }
            // Пауза закрытия уже больше mergeGapMs — скапливать нельзя: следующий сегмент
            // с таким зазором склеен быть не может. При равных/перекрывающихся порогах
            // держим сегмент до следующей речи или flush.
            if (settings.silencePauseMs > settings.mergeGapMs) {
                pending?.let { out += it }
                pending = null
            }
        }
        activeStartMs = -1L
        activeLastSpeechEndMs = -1L
        activeSpeechMs = 0L
        activePeakRms = 0f
        silenceMs = 0L
    }
}

internal fun effectiveThresholdRms(settings: VadSettings): Float {
    val base = settings.threshold.coerceIn(0f, 1f) * RMS_SCALE
    val sensitivityFactor = 1.3f - settings.sensitivity.coerceIn(0f, 1f) * 0.6f
    return (base * sensitivityFactor).coerceIn(0.005f, 0.9f)
}

private const val RMS_SCALE = 0.25f
