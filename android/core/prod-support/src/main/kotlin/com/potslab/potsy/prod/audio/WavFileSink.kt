package com.potslab.potsy.prod.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Потоковая запись WAV (PCM 16-bit LE mono) без буферизации всей сессии в памяти:
 * пишет 44-байтный заголовок-заглушку, дописывает кадры и при закрытии патчит размеры RIFF/data.
 */
class WavFileSink(
    private val file: File,
    private val sampleRate: Int = AudioLevelAnalyzer.DEFAULT_SAMPLE_RATE,
    private val channels: Int = 1,
) : Closeable {
    private val raf: RandomAccessFile
    private var dataBytes = 0L
    private var closed = false

    init {
        file.parentFile?.mkdirs()
        raf = RandomAccessFile(file, "rw")
        raf.setLength(0)
        raf.write(ByteArray(HEADER_SIZE))
    }

    fun write(pcm: ByteArray) {
        if (closed || pcm.isEmpty()) return
        raf.seek(HEADER_SIZE + dataBytes)
        raf.write(pcm)
        dataBytes += pcm.size
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            raf.seek(0)
            raf.write(wavHeader(sampleRate, dataBytes, channels))
        } finally {
            raf.close()
        }
    }

    companion object {
        const val HEADER_SIZE = 44
    }
}

internal fun wavHeader(sampleRate: Int, dataBytes: Long, channels: Int = 1): ByteArray {
    val out = ByteArray(WavFileSink.HEADER_SIZE)
    val dataSize = dataBytes.coerceIn(0L, (Int.MAX_VALUE - 36).toLong()).toInt()
    fun putAscii(offset: Int, text: String) {
        text.forEachIndexed { i, c -> out[offset + i] = c.code.toByte() }
    }
    fun putIntLe(offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value shr 8) and 0xFF).toByte()
        out[offset + 2] = ((value shr 16) and 0xFF).toByte()
        out[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }
    fun putShortLe(offset: Int, value: Int) {
        out[offset] = (value and 0xFF).toByte()
        out[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }
    putAscii(0, "RIFF")
    putIntLe(4, 36 + dataSize)
    putAscii(8, "WAVE")
    putAscii(12, "fmt ")
    putIntLe(16, 16)
    putShortLe(20, 1)
    putShortLe(22, channels)
    putIntLe(24, sampleRate)
    putIntLe(28, sampleRate * channels * 2)
    putShortLe(32, channels * 2)
    putShortLe(34, 16)
    putAscii(36, "data")
    putIntLe(40, dataSize)
    return out
}
