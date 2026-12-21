package com.potslab.potsy.core.common

enum class LogLevel { DEBUG, INFO, WARN, ERROR }

data class LogEntry(
    val level: LogLevel,
    val tag: String,
    val message: String,
    val throwable: Throwable? = null,
)

interface AppLogger {
    fun d(tag: String, message: String)

    fun i(tag: String, message: String)

    fun w(tag: String, message: String, throwable: Throwable? = null)

    fun e(tag: String, message: String, throwable: Throwable? = null)
}

/**
 * Логгер с обязательной редакцией секретов: сообщение проходит через
 * [SecretPatterns.redact] до передачи в [sink].
 */
class DefaultAppLogger(
    private val sink: (LogEntry) -> Unit = { entry ->
        val suffix = entry.throwable?.let { ": ${it.message}" } ?: ""
        println("[${entry.level}] ${entry.tag}: ${entry.message}$suffix")
    },
) : AppLogger {
    override fun d(tag: String, message: String) {
        emit(LogLevel.DEBUG, tag, message, null)
    }

    override fun i(tag: String, message: String) {
        emit(LogLevel.INFO, tag, message, null)
    }

    override fun w(tag: String, message: String, throwable: Throwable?) {
        emit(LogLevel.WARN, tag, message, throwable)
    }

    override fun e(tag: String, message: String, throwable: Throwable?) {
        emit(LogLevel.ERROR, tag, message, throwable)
    }

    private fun emit(level: LogLevel, tag: String, message: String, throwable: Throwable?) {
        val safeMessage = SecretPatterns.redact(message)
        val safeThrowable =
            throwable?.let { t ->
                val safeText = SecretPatterns.redact(t.message ?: "")
                IllegalArgumentException("$safeText (${t::class.simpleName})").also { it.stackTrace = t.stackTrace }
            }
        sink(LogEntry(level, tag, safeMessage, safeThrowable))
    }
}
