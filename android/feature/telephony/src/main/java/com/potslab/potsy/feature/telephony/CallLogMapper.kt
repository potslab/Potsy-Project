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

/**
 * Слияние журнала приложения (`call_sessions`, id `log_*`) с системным `CallLog.Calls`
 * (id `sys_*`): один и тот же SIM-звонок не дублируется. Совпадение — тот же номер
 * (нормализованный) в окне [DEDUPE_WINDOW_MS]; чтобы не потерять длительность из
 * системного журнала, она подставляется в запись приложения, если там 0.
 */
object CallLogDeduper {
    const val DEDUPE_WINDOW_MS = 120_000L

    fun merge(appEntries: List<CallLogEntry>, systemEntries: List<CallLogEntry>): List<CallLogEntry> {
        val result = appEntries.map { app ->
            val match = systemEntries.firstOrNull { sys -> sameCall(app, sys) }
            if (app.durationMs == 0L && match != null && match.durationMs > 0L) app.copy(durationMs = match.durationMs) else app
        }
        val unmatchedSystem = systemEntries.filter { sys -> appEntries.none { app -> sameCall(app, sys) } }
        return (result + unmatchedSystem).distinctBy { it.id }.sortedByDescending { it.startedAt }
    }

    private fun sameCall(app: CallLogEntry, system: CallLogEntry): Boolean {
        if (app.mode != CallMode.SIM_SCREENING || system.mode != CallMode.SIM_SCREENING) return false
        if (!PhoneNumberNormalizer.same(app.party.number, system.party.number)) return false
        return kotlin.math.abs(app.startedAt - system.startedAt) <= DEDUPE_WINDOW_MS
    }
}
