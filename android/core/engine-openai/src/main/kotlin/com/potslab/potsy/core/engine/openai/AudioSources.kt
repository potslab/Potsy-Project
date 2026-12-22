package com.potslab.potsy.core.engine.openai

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.net.URI
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow

/** Файл для multipart-запроса транскрибации. */
data class AudioFileData(
    val bytes: ByteArray,
    val fileName: String,
    val mimeType: String,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AudioFileData) return false
        return bytes.contentEquals(other.bytes) && fileName == other.fileName && mimeType == other.mimeType
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

fun interface AudioUriReader {
    suspend fun read(uri: String): AudioFileData?
}

/**
 * Чтение аудиофайла по `file://`/обычному пути (JVM-тесты) и `content://` (Android, через
 * переданный [contentResolverProvider]).
 */
class DefaultAudioUriReader(
    private val contentResolverProvider: (() -> ContentResolver?)? = null,
) : AudioUriReader {
    override suspend fun read(uri: String): AudioFileData? {
        val normalized = uri.trim()
        if (normalized.isEmpty()) return null
        if (normalized.startsWith("content://")) {
            val resolver = contentResolverProvider?.invoke() ?: return null
            val parsed = Uri.parse(normalized)
            val bytes = resolver.openInputStream(parsed)?.use { it.readBytes() } ?: return null
            val mime = resolver.getType(parsed) ?: guessMimeByName(normalized)
            val fileName = parsed.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
                ?: "audio.${extensionForMime(mime)}"
            return AudioFileData(bytes, fileName, mime)
        }
        val path = when {
            normalized.startsWith("file://") -> runCatching { URI(normalized).path }.getOrNull()
                ?: normalized.removePrefix("file://")
            else -> normalized
        }
        val file = File(path)
        if (!file.isFile) return null
        return AudioFileData(file.readBytes(), file.name, guessMimeByName(file.name))
    }

    companion object {
        fun guessMimeByName(name: String): String =
            when (name.substringAfterLast('.', "").lowercase()) {
                "wav" -> "audio/wav"
                "mp3" -> "audio/mpeg"
                "opus" -> "audio/opus"
                "ogg" -> "audio/ogg"
                "m4a" -> "audio/mp4"
                "flac" -> "audio/flac"
                else -> "audio/wav"
            }

        fun extensionForMime(mime: String): String =
            when {
                mime.contains("wav") -> "wav"
                mime.contains("mpeg") || mime.contains("mp3") -> "mp3"
                mime.contains("opus") -> "opus"
                mime.contains("ogg") -> "ogg"
                mime.contains("mp4") -> "m4a"
                else -> "bin"
            }
    }
}

/** Источник PCM-кадров 16 кГц mono 16-bit LE для потокового STT. */
interface PcmAudioSource {
    fun frames(): Flow<ByteArray>

    companion object {
        val Empty: PcmAudioSource = object : PcmAudioSource {
            override fun frames(): Flow<ByteArray> = emptyFlow()
        }
    }
}

/** Буферизованный источник PCM: продюсер кормит кадры через [feed] и завершает [end]. */
class ChannelPcmAudioSource(
    capacity: Int = Channel.UNLIMITED,
) : PcmAudioSource {
    private val channel = Channel<ByteArray>(capacity)

    override fun frames(): Flow<ByteArray> = channel.receiveAsFlow()

    suspend fun feed(pcm: ByteArray) {
        channel.send(pcm)
    }

    fun end() {
        channel.close()
    }
}
