package com.potslab.potsy.core.common

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

object Formatters {
    private val clockFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val dateFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy", Locale.ROOT)
    private val dateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT)

    /** Короткий таймкод: `m:ss` или `h:mm:ss`. */
    fun formatDuration(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0) / 1000)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    /** Человеческая длительность по-русски: «1 ч 12 мин», «5 мин», «42 с». */
    fun formatDurationHuman(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0) / 1000)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 && m > 0 -> "$h ч $m мин"
            h > 0 -> "$h ч"
            m > 0 -> "$m мин"
            else -> "$s с"
        }
    }

    /** Полный таймкод транскрипта `HH:MM:SS`. */
    fun formatTimecode(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0) / 1000)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return String.format(Locale.ROOT, "%02d:%02d:%02d", h, m, s)
    }

    fun formatBytes(bytes: Long): String {
        val absBytes = abs(bytes)
        return when {
            absBytes < 1024 -> "$bytes Б"
            absBytes < 1024 * 1024 -> String.format(Locale.ROOT, "%.1f КБ", bytes / 1024.0)
            absBytes < 1024 * 1024 * 1024 -> String.format(Locale.ROOT, "%.1f МБ", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.ROOT, "%.2f ГБ", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun formatClock(epochSec: Long, tzOffsetMin: Int = 180): String =
        Instant.ofEpochSecond(epochSec).atOffset(ZoneOffset.ofTotalSeconds(tzOffsetMin * 60)).format(clockFormatter)

    fun formatDate(epochMs: Long, tzOffsetMin: Int = 180): String =
        Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(tzOffsetMin * 60)).format(dateFormatter)

    fun formatDateTime(epochMs: Long, tzOffsetMin: Int = 180): String =
        Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(tzOffsetMin * 60)).format(dateTimeFormatter)

    fun formatRelative(epochMs: Long, nowMs: Long): String {
        val diff = nowMs - epochMs
        val minutes = (diff / 60_000.0).roundToInt()
        return when {
            diff < 0 -> "в будущем"
            minutes < 1 -> "только что"
            minutes < 60 -> "$minutes мин назад"
            minutes < 24 * 60 -> "${minutes / 60} ч назад"
            minutes < 48 * 60 -> "вчера"
            else -> "${minutes / (24 * 60)} дн назад"
        }
    }
}
