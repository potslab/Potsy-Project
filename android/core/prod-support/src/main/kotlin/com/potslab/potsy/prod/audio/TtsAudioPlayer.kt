package com.potslab.potsy.prod.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.potslab.potsy.core.model.AudioLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Воспроизведение PCM 16-bit LE ответа агента (TTS) с уровнями для аватара. */
interface TtsAudioPlayer {
    /**
     * Проиграть [pcm] с частотой [sampleRate]; по мере воспроизведения вызывает [onLevel]
     * (≤ 30 Гц). Блокирующая до конца воспроизведения или остановки.
     */
    suspend fun play(pcm: ByteArray, sampleRate: Int, onLevel: (AudioLevel) -> Unit)

    /** Прервать воспроизведение (вызывается из другого потока). */
    fun stop()
}

/** `AudioTrack` (USAGE_ASSISTANT/CONTENT_TYPE_SPEECH, моно PCM16) для озвучивания ответа. */
class AndroidTtsAudioPlayer : TtsAudioPlayer {

    @Volatile private var track: AudioTrack? = null
    @Volatile private var stopped = false

    override suspend fun play(pcm: ByteArray, sampleRate: Int, onLevel: (AudioLevel) -> Unit) {
        if (pcm.isEmpty()) return
        withContext(Dispatchers.IO) {
            val minBuffer = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (minBuffer <= 0) return@withContext
            val audioTrack =
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(maxOf(minBuffer, sampleRate * 2 / 4))
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            stopped = false
            track = audioTrack
            try {
                audioTrack.play()
                val analyzer = AudioLevelAnalyzer(sampleRate)
                val bytesPerLevel = (sampleRate * 2 / 30).coerceAtLeast(640)
                var offset = 0
                while (offset < pcm.size && !stopped) {
                    val end = minOf(offset + bytesPerLevel, pcm.size)
                    val slice = pcm.copyOfRange(offset, end)
                    val written = audioTrack.write(slice, 0, slice.size, AudioTrack.WRITE_BLOCKING)
                    if (written < 0) break
                    onLevel(analyzer.analyze(slice))
                    offset = end
                }
            } catch (e: IllegalArgumentException) {
                // Устройство вывода недоступно — вызывающий покажет понятную ошибку.
            } finally {
                runCatching { audioTrack.stop() }
                runCatching { audioTrack.flush() }
                runCatching { audioTrack.release() }
                if (track === audioTrack) track = null
            }
        }
    }

    override fun stop() {
        stopped = true
        track?.let { t ->
            runCatching { t.pause() }
            runCatching { t.flush() }
        }
    }
}
