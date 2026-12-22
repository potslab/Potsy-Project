package com.potslab.potsy.feature.telephony

import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallState

/** Строка системного `CallLog.Calls` без зависимости от Android-курсора. */
data class CallLogRow(
    val id: Long,
    val number: String?,
    val cachedName: String?,
    val type: Int,
    val date: Long,
    val durationSec: Long,
)

/**
 * Маппинг системного журнала звонков в доменные `CallLogEntry`.
 * Типы совпадают с `android.provider.CallLog.Calls` (INCOMING=1, OUTGOING=2, MISSED=3,
 * VOICEMAIL=4, REJECTED=5, BLOCKED=6), но заданы константами, чтобы маппер
 * тестировался на JVM без Android.
 */
object CallLogMapper {
    const val TYPE_INCOMING = 1
    const val TYPE_OUTGOING = 2
    const val TYPE_MISSED = 3
    const val TYPE_VOICEMAIL = 4
    const val TYPE_REJECTED = 5
    const val TYPE_BLOCKED = 6

    private val HIDDEN_NUMBERS = setOf("private", "unknown", "-1", "-2", "anonymous")

    fun map(row: CallLogRow): CallLogEntry {
        val number = row.number?.trim()?.takeIf { it.isNotEmpty() && it.lowercase() !in HIDDEN_NUMBERS }
        val name = row.cachedName?.trim()?.takeIf { it.isNotEmpty() } ?: number ?: "Неизвестный номер"
        val direction = if (row.type == TYPE_OUTGOING) CallDirection.OUTGOING else CallDirection.INCOMING
        val summary =
            when (row.type) {
                TYPE_MISSED -> "Пропущенный звонок (SIM)"
                TYPE_REJECTED -> "Звонок отклонён (SIM)"
                TYPE_BLOCKED -> "Звонок заблокирован фильтром (SIM)"
                TYPE_VOICEMAIL -> "Голосовая почта"
                else -> ""
            }
        return CallLogEntry(
            id = "sys_${row.id}",
            party = CallParty(name = name, number = number),
            direction = direction,
            mode = CallMode.SIM_SCREENING,
            state = CallState.ENDED,
            startedAt = row.date,
            durationMs = row.durationSec.coerceAtLeast(0) * 1_000L,
            summary = summary,
            stickerIds = emptyList(),
            recorded = false,
        )
    }

    fun mapAll(rows: List<CallLogRow>): List<CallLogEntry> = rows.map(::map)
}
