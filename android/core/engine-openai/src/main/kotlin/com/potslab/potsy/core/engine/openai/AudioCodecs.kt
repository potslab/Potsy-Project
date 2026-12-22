package com.potslab.potsy.core.engine.openai

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.sqrt

data class DecodedPcm(
    val pcm: ByteArray,
    val sampleRate: Int,
)

/** Кодирование/декодирование WAV (PCM 16-bit LE). */
object WavCodec {
    private const val HEADER_SIZE = 44

    fun encodePcm16(pcm: ByteArray, sampleRate: Int, channels: Int = 1): ByteArray {
        val out = ByteArray(HEADER_SIZE + pcm.size)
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
        putIntLe(4, 36 + pcm.size)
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
        putIntLe(40, pcm.size)
        pcm.copyInto(out, HEADER_SIZE)
        return out
    }

    fun decode(bytes: ByteArray): DecodedPcm {
        require(bytes.size >= 12 && ascii(bytes, 0, 4) == "RIFF" && ascii(bytes, 8, 4) == "WAVE") {
            "Некорректный WAV: нет заголовка RIFF/WAVE"
        }
        var offset = 12
        var sampleRate = 0
        var bits = 0
        var dataOffset = -1
        var dataSize = 0
        while (offset + 8 <= bytes.size) {
            val id = ascii(bytes, offset, 4)
            val size = leInt(bytes, offset + 4)
            val content = offset + 8
            when (id) {
                "fmt " -> {
                    require(size >= 16 && content + 16 <= bytes.size) { "Некорректный WAV: chunk fmt" }
                    val audioFormat = leShort(bytes, content)
                    require(audioFormat == 1) { "Поддерживается только PCM WAV (audioFormat=$audioFormat)" }
                    sampleRate = leInt(bytes, content + 4)
                    bits = leShort(bytes, content + 14)
                    require(bits == 16) { "Поддерживается только 16-bit WAV (bitsPerSample=$bits)" }
                }
                "data" -> {
                    dataOffset = content
                    dataSize = minOf(size, (bytes.size - content).coerceAtLeast(0))
                }
            }
            offset = content + size + (size and 1)
        }
        require(dataOffset >= 0) { "Некорректный WAV: нет chunk data" }
        require(sampleRate > 0) { "Некорректный WAV: не указана частота дискретизации" }
        val pcm = bytes.copyOfRange(dataOffset, dataOffset + dataSize)
        return DecodedPcm(pcm, sampleRate)
    }

    private fun ascii(bytes: ByteArray, offset: Int, length: Int): String =
        String(bytes, offset, length, Charsets.US_ASCII)

    private fun leInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16) or
            ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun leShort(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)
}

/** Декодирование MP3 в PCM 16-bit LE только на Android (MediaExtractor + MediaCodec). */
object AndroidMp3Decoder {
    fun decode(bytes: ByteArray): DecodedPcm {
        if (!isAndroidRuntime()) {
            throw UnsupportedOperationException("Декодирование MP3 поддерживается только на Android")
        }
        val tempFile = File.createTempFile("potsy_tts_", ".mp3")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            tempFile.writeBytes(bytes)
            extractor.setDataSource(tempFile.absolutePath)
            var trackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val candidate = extractor.getTrackFormat(i)
                val mime = candidate.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    trackIndex = i
                    format = candidate
                    break
                }
            }
            if (trackIndex < 0 || format == null) throw IllegalStateException("MP3: аудиодорожка не найдена")
            extractor.selectTrack(trackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val info = MediaCodec.BufferInfo()
            val output = ByteArrayOutputStream()
            var sampleRate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var inputDone = false
            var outputDone = false
            val timeoutUs = 10_000L
            while (!outputDone) {
                if (!inputDone) {
                    val inputIndex = decoder.dequeueInputBuffer(timeoutUs)
                    if (inputIndex >= 0) {
                        val inputBuffer = decoder.getInputBuffer(inputIndex)!!
                        inputBuffer.clear()
                        val sampleSize = extractor.readSampleData(inputBuffer, 0)
                        if (sampleSize < 0) {
                            decoder.queueInputBuffer(inputIndex, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputDone = true
                        } else {
                            decoder.queueInputBuffer(inputIndex, 0, sampleSize, extractor.sampleTime, 0)
                            extractor.advance()
                        }
                    }
                }
                val outputIndex = decoder.dequeueOutputBuffer(info, timeoutUs)
                when {
                    outputIndex >= 0 -> {
                        val outputBuffer = decoder.getOutputBuffer(outputIndex)
                        if (outputBuffer != null && info.size > 0) {
                            val chunk = ByteArray(info.size)
                            outputBuffer.position(info.offset)
                            outputBuffer.limit(info.offset + info.size)
                            outputBuffer.get(chunk)
                            output.write(chunk)
                        }
                        decoder.releaseOutputBuffer(outputIndex, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                    }
                    outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outputFormat = decoder.outputFormat
                        if (outputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRate = outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                    }
                }
            }
            decoder.stop()
            return DecodedPcm(output.toByteArray(), sampleRate)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
            tempFile.delete()
        }
    }

    private fun isAndroidRuntime(): Boolean =
        try {
            Build.VERSION.SDK_INT > 0
        } catch (t: Throwable) {
            false
        }
}

/** Декодирование ответа TTS в PCM 16-bit LE (pcm | wav | mp3). */
object AudioDecoders {
    const val DEFAULT_PCM_SAMPLE_RATE = 24_000

    fun decode(bytes: ByteArray, contentType: String, format: String): DecodedPcm {
        val normalized = format.trim().lowercase().ifEmpty { formatFromContentType(contentType) }
        return when (normalized) {
            "pcm" -> DecodedPcm(bytes, DEFAULT_PCM_SAMPLE_RATE)
            "wav", "wave" -> WavCodec.decode(bytes)
            "mp3", "mpeg" -> AndroidMp3Decoder.decode(bytes)
            else -> throw IllegalArgumentException("Неподдерживаемый формат аудио TTS: $format")
        }
    }

    private fun formatFromContentType(contentType: String): String {
        val ct = contentType.lowercase()
        return when {
            ct.contains("wav") -> "wav"
            ct.contains("mpeg") || ct.contains("mp3") -> "mp3"
            else -> "pcm"
        }
    }
}

/** Простые операции над PCM 16-bit LE (оценка громкости для VAD). */
object PcmMath {
    fun rms16le(pcm: ByteArray): Float {
        val samples = pcm.size / 2
        if (samples == 0) return 0f
        var sumSquares = 0.0
        var i = 0
        while (i + 1 < pcm.size) {
            val sample = ((pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)).toShort().toInt()
            val normalized = sample / 32768.0
            sumSquares += normalized * normalized
            i += 2
        }
        return sqrt(sumSquares / samples).toFloat()
    }
}
