package com.potslab.potsy.prod.audio

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.engine.openai.PcmMath
import com.potslab.potsy.core.model.VadSettings
import kotlin.math.PI
import kotlin.math.sin
import org.junit.Test

class AudioAnalysisTest {

    private val sampleRate = 16_000
    private val frameSamples = 320 // 20 мс
    private val frameMs = 20L

    private fun toneFrame(amplitude: Double, freqHz: Double = 440.0, phaseSamples: Int = 0, gain: Double = 1.0): ByteArray {
        val out = ByteArray(frameSamples * 2)
        for (i in 0 until frameSamples) {
            val t = (i + phaseSamples).toDouble() / sampleRate
            val value = (sin(2 * PI * freqHz * t) * amplitude * 32767.0 * gain).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return out
    }

    private fun silenceFrame(): ByteArray = ByteArray(frameSamples * 2)

    private fun noiseFrame(amplitude: Double): ByteArray {
        val rng = java.util.Random(42)
        val out = ByteArray(frameSamples * 2)
        for (i in 0 until frameSamples) {
            val value = ((rng.nextDouble() * 2 - 1) * amplitude * 32767.0).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (value and 0xFF).toByte()
            out[i * 2 + 1] = ((value shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun `analyzer returns silent levels for silence and detects mid band for 1kHz tone`() {
        val analyzer = AudioLevelAnalyzer(sampleRate)
        val silent = analyzer.analyze(silenceFrame())
        assertThat(silent.rms).isWithin(0.001f).of(0f)
        assertThat(silent.low).isWithin(0.001f).of(0f)
        assertThat(silent.mid).isWithin(0.001f).of(0f)
        assertThat(silent.high).isWithin(0.001f).of(0f)

        analyzer.reset()
        var level = analyzer.analyze(toneFrame(0.5, 1000.0))
        repeat(4) { level = analyzer.analyze(toneFrame(0.5, 1000.0)) }
        assertThat(level.rms).isGreaterThan(0.4f)
        assertThat(level.mid).isGreaterThan(0.2f)
        assertThat(level.mid).isGreaterThan(level.low * 3f)
        assertThat(level.mid).isGreaterThan(level.high * 3f)
    }

    @Test
    fun `analyzer separates low and high bands`() {
        val low = AudioLevelAnalyzer(sampleRate).let { a ->
            var level = a.analyze(toneFrame(0.5, 120.0))
            repeat(4) { level = a.analyze(toneFrame(0.5, 120.0)) }
            level
        }
        val high = AudioLevelAnalyzer(sampleRate).let { a ->
            var level = a.analyze(toneFrame(0.5, 3500.0))
            repeat(4) { level = a.analyze(toneFrame(0.5, 3500.0)) }
            level
        }
        assertThat(low.low).isGreaterThan(low.mid)
        assertThat(high.high).isGreaterThan(high.mid)
    }

    @Test
    fun `vad ignores silence and noise, detects speech segment`() {
        val segmenter = VadSegmenter(VadSettings(threshold = 0.52f, minSpeechMs = 250, silencePauseMs = 800, mergeGapMs = 400, sensitivity = 0.6f))
        var t = 0L
        repeat(10) {
            val result = segmenter.process(silenceFrame(), t)
            assertThat(result.speech).isFalse()
            t += frameMs
        }
        repeat(10) {
            val result = segmenter.process(noiseFrame(0.004), t)
            assertThat(result.speech).isFalse()
            t += frameMs
        }
        assertThat(segmenter.flush()).isEmpty()

        val finalized = mutableListOf<VadSegment>()
        repeat(20) { // 400 мс речи
            finalized += segmenter.process(toneFrame(0.6, 440.0, phaseSamples = it * frameSamples), t).finalized
            t += frameMs
        }
        repeat(50) { // 1000 мс тишины — закрывает сегмент
            finalized += segmenter.process(silenceFrame(), t).finalized
            t += frameMs
        }
        assertThat(finalized).hasSize(1)
        assertThat(finalized.first().startMs).isEqualTo(400L)
        assertThat(finalized.first().speechMs).isEqualTo(400L)
        assertThat(finalized.first().endMs).isEqualTo(800L)
        assertThat(segmenter.flush()).isEmpty()
    }

    @Test
    fun `vad drops speech shorter than minSpeechMs`() {
        val segmenter = VadSegmenter(VadSettings(threshold = 0.5f, minSpeechMs = 250, silencePauseMs = 800, mergeGapMs = 400, sensitivity = 0.5f))
        var t = 0L
        val out = mutableListOf<VadSegment>()
        repeat(5) { // 100 мс — короче 250 мс
            out += segmenter.process(toneFrame(0.6, 440.0, phaseSamples = it * frameSamples), t).finalized
            t += frameMs
        }
        repeat(50) {
            out += segmenter.process(silenceFrame(), t).finalized
            t += frameMs
        }
        out += segmenter.flush()
        assertThat(out).isEmpty()
    }

    @Test
    fun `vad splits on long pause and merges on short pause`() {
        val splitter = VadSegmenter(VadSettings(threshold = 0.5f, minSpeechMs = 200, silencePauseMs = 400, mergeGapMs = 200, sensitivity = 0.5f))
        var t = 0L
        val split = mutableListOf<VadSegment>()
        repeat(15) { split += splitter.process(toneFrame(0.6, 440.0, phaseSamples = it * frameSamples), t).finalized; t += frameMs }
        repeat(30) { split += splitter.process(silenceFrame(), t).finalized; t += frameMs } // 600 мс > 400
        repeat(15) { split += splitter.process(toneFrame(0.6, 440.0, phaseSamples = it * frameSamples), t).finalized; t += frameMs }
        split += splitter.flush()
        assertThat(split).hasSize(2)

        val merger = VadSegmenter(VadSettings(threshold = 0.5f, minSpeechMs = 200, silencePauseMs = 200, mergeGapMs = 400, sensitivity = 0.5f))
        t = 0L
        val merged = mutableListOf<VadSegment>()
        repeat(15) { merged += merger.process(toneFrame(0.6, 440.0, phaseSamples = it * frameSamples), t).finalized; t += frameMs }
        repeat(12) { merged += merger.process(silenceFrame(), t).finalized; t += frameMs } // 240 мс: закрывает (≥200), но ≤ mergeGap
        repeat(15) { merged += merger.process(toneFrame(0.6, 440.0, phaseSamples = it * frameSamples), t).finalized; t += frameMs }
        merged += merger.flush()
        assertThat(merged).hasSize(1)
        assertThat(merged.first().speechMs).isEqualTo(600L)
    }

    @Test
    fun `vad level is throttled-level audio level with speech flag`() {
        val segmenter = VadSegmenter(VadSettings())
        val result = segmenter.process(toneFrame(0.5, 1000.0), 0L)
        assertThat(result.speech).isTrue()
        assertThat(result.level.rms).isGreaterThan(0.1f)
    }

    @Test
    fun `pcm math rms matches raw amplitude scale`() {
        val frame = toneFrame(0.5, 1000.0)
        assertThat(PcmMath.rms16le(frame)).isWithin(0.01f).of(0.353f)
    }
}
