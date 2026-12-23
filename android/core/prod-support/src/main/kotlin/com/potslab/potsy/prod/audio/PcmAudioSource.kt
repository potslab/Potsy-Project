package com.potslab.potsy.prod.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.Closeable

/** Источник PCM 16 кГц mono 16-bit LE (кадр 20 мс = 640 байт). */
interface PcmSource : Closeable {
    /**
     * Запускает захват на фоновом потоке. `null` — успех; иначе пользовательский текст ошибки
     * (нет разрешения, микрофон недоступен). [onFrame] вызывается с кадрами, [onError] — при
     * прерывании чтения.
     */
    fun start(onFrame: (ByteArray) -> Unit, onError: (String) -> Unit): String?

    /** Остановить чтение и освободить `AudioRecord`; повторный вызов безопасен. */
    fun stop()
}

fun interface PcmSourceFactory {
    fun create(): PcmSource
}

/**
 * Реальный захват с микрофона: `AudioRecord` 16 кГц mono PCM16, источник
 * `VOICE_RECOGNITION` (фоновая запись/диктовка). Проверяет `RECORD_AUDIO` до старта и
 * возвращает понятную ошибку вместо исключения.
 */
class AndroidPcmSource(
    private val context: Context,
) : PcmSource {

    @Volatile private var running = false
    private var record: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    override fun start(onFrame: (ByteArray) -> Unit, onError: (String) -> Unit): String? {
        if (running) return null
        val granted =
            context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!granted) return ERROR_NO_PERMISSION
        val minBuffer = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (minBuffer <= 0) return ERROR_INIT
        val bufferSize = maxOf(minBuffer, FRAME_BYTES * 4)
        val audioRecord = createRecord(bufferSize) ?: return ERROR_INIT
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            return ERROR_INIT
        }
        try {
            audioRecord.startRecording()
        } catch (e: Exception) {
            audioRecord.release()
            return ERROR_START
        }
        if (audioRecord.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            audioRecord.release()
            return ERROR_START
        }
        record = audioRecord
        running = true
        thread =
            Thread({
                val buffer = ByteArray(FRAME_BYTES)
                try {
                    while (running) {
                        val read = audioRecord.read(buffer, 0, buffer.size)
                        if (read > 0) {
                            onFrame(buffer.copyOf(read))
                        } else if (read < 0) {
                            if (running) onError(ERROR_READ)
                            break
                        }
                    }
                } catch (e: Exception) {
                    if (running) onError(ERROR_READ)
                }
            }, "potsy-audio-capture").apply {
                isDaemon = true
                start()
            }
        return null
    }

    @Suppress("DEPRECATION")
    private fun createRecord(bufferSize: Int): AudioRecord? =
        runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize,
            )
        }.getOrNull()

    override fun stop() {
        if (!running && record == null) return
        running = false
        val activeThread = thread
        thread = null
        if (activeThread != null && activeThread !== Thread.currentThread()) {
            runCatching { activeThread.join(THREAD_JOIN_MS) }
        }
        val activeRecord = record
        record = null
        if (activeRecord != null) {
            runCatching { activeRecord.stop() }
            runCatching { activeRecord.release() }
        }
    }

    override fun close() = stop()

    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_BYTES = 640 // 20 мс: 320 сэмплов × 2 байта
        const val ERROR_NO_PERMISSION = "Нет доступа к микрофону — разрешите доступ в настройках"
        const val ERROR_INIT = "Микрофон недоступен — закройте другие приложения записи"
        const val ERROR_START = "Не удалось начать запись — проверьте доступ к микрофону"
        const val ERROR_READ = "Запись прервана — проверьте доступ к микрофону"
        private const val THREAD_JOIN_MS = 300L
    }
}

/** Фабрика источников `AudioRecord` для prod DI. */
class AndroidPcmSourceFactory(
    private val context: Context,
) : PcmSourceFactory {
    override fun create(): PcmSource = AndroidPcmSource(context.applicationContext)
}

/** Runtime-проверка `RECORD_AUDIO` для prod (диалог запускает UI). */
class AndroidMicPermissionGate(
    private val context: Context,
) : com.potslab.potsy.core.contracts.MicPermissionGate {
    override fun hasRecordAudioPermission(): Boolean =
        context.applicationContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
}

/** Возвращает короткое пользовательское сообщение для ошибок захвата. */
fun recordingErrorMessage(raw: String?): String =
    when {
        raw.isNullOrBlank() -> AndroidPcmSource.ERROR_READ
        raw.contains("разрешен", ignoreCase = true) ||
            raw.contains("микрофон", ignoreCase = true) ||
            raw.contains("запись", ignoreCase = true) -> raw
        else -> AndroidPcmSource.ERROR_READ
    }
