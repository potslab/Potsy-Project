package com.potslab.potsy.prod

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.VaultRepository
import com.potslab.potsy.core.model.ArtifactType
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SearchMode
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TaskItem
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** Рабочие встроенные инструменты прототипа (docs/06 §4) с валидацией аргументов. */
class DefaultDeviceTools(
    private val vault: VaultRepository,
    private val stickers: StickerRepository,
    private val telephony: TelephonyGateway,
    private val companion: CompanionRepository,
    private val settings: SettingsRepository,
    private val clock: ClockProvider,
) : DeviceTools {

    private val counter = AtomicInteger(0)
    private val definitions = ProdToolDefinitions.all
    private val byName = ProdToolDefinitions.byName

    override fun definitions(): List<ToolDefinition> = definitions

    override suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult {
        val definition = byName[name]
            ?: return ToolExecutionResult(
                ok = false,
                outputJson = buildJsonObject {
                    put("error", "unknown_tool")
                    put("name", name)
                }.toString(),
                summary = "Инструмент «$name» не зарегистрирован",
            )
        @Suppress("UNUSED_VARIABLE") val known = definition
        return when (name) {
            "vault_search" -> vaultSearch(args)
            "vault_read_note" -> vaultReadNote(args)
            "vault_write_note" -> vaultWriteNote(args)
            "tasks_create" -> tasksCreate(args)
            "phone_prepare_call" -> phonePrepareCall(args)
            "contacts_search" -> contactsSearch(args)
            "calendar_find_free_slots" -> calendarFindFreeSlots(args)
            "companion_status", "companion_ping" -> companionStatus()
            "artifact_create" -> artifactCreate(args)
            "now" -> now()
            "web_search" -> webSearch(args)
            else -> notConnected(name)
        }
    }

    private suspend fun vaultSearch(args: Map<String, String>): ToolExecutionResult {
        val query = args["query"]?.trim().orEmpty()
        if (query.isEmpty() || query.length > 200) return invalid("query обязателен (1..200 символов)")
        val limit =
            optionalInt(args, "limit", default = 5, range = 1..20)
                ?: return invalid("limit вне диапазона 1..20")
        val mode =
            when (args["mode"]?.trim()?.lowercase().takeUnless { it.isNullOrEmpty() } ?: "hybrid") {
                "hybrid" -> SearchMode.HYBRID
                "full_text" -> SearchMode.FULL_TEXT
                "vector" -> SearchMode.VECTOR
                "title" -> SearchMode.TITLE
                else -> return invalid("mode должен быть hybrid|full_text|vector|title")
            }
        val hits = vault.search(query, mode).take(limit)
        val output = buildJsonObject {
            putJsonArray("hits") {
                hits.forEach { hit ->
                    addJsonObject {
                        put("path", hit.path)
                        put("title", hit.title)
                        put("score", hit.score.toDouble())
                        put("snippet", hit.snippet)
                        put("source", hit.source)
                    }
                }
            }
            put("query", query)
        }
        return ToolExecutionResult(
            ok = true,
            outputJson = output.toString(),
            summary = "Найдено заметок: ${hits.size} по запросу «${query.take(40)}»",
        )
    }

    private suspend fun vaultReadNote(args: Map<String, String>): ToolExecutionResult {
        val path = args["path"]?.trim().orEmpty()
        if (path.isEmpty() || path.length > 200) return invalid("path обязателен (1..200 символов)")
        return when (val res = vault.read(path)) {
            is AppResult.Success ->
                ToolExecutionResult(
                    ok = true,
                    outputJson = buildJsonObject {
                        put("path", res.value.path)
                        put("title", res.value.title)
                        put("content", res.value.content.take(12_000))
                    }.toString(),
                    summary = "Прочитана заметка «${res.value.title}»",
                )
            is AppResult.Error -> fail("not_found", res.message, res.message)
        }
    }

    private suspend fun vaultWriteNote(args: Map<String, String>): ToolExecutionResult {
        val path = args["path"]?.trim().orEmpty()
        if (!PATH_REGEX.matches(path)) return invalid("path должен быть <Folder>/<Имя>.md из разрешённых папок")
        val content = args["content"] ?: return invalid("content обязателен")
        if (content.length > 40_000) return invalid("content слишком длинный (максимум 40000)")
        val mode = args["mode"]?.trim()?.lowercase().orEmpty().ifEmpty { "create" }
        if (mode !in setOf("create", "append", "overwrite")) return invalid("mode должен быть create|append|overwrite")
        val title = args["title"]?.trim()?.takeIf { it.isNotEmpty() }?.take(120)
        val body =
            if (!title.isNullOrEmpty() && !content.trimStart().startsWith("#")) "# $title\n\n$content" else content
        val result =
            when (mode) {
                "create" -> vault.create(path, body)
                "append" ->
                    when (val existing = vault.read(path)) {
                        is AppResult.Success -> vault.write(path, existing.value.content.trimEnd() + "\n\n" + body)
                        is AppResult.Error -> vault.create(path, body)
                    }
                else -> vault.write(path, body)
            }
        return when (result) {
            is AppResult.Success ->
                ToolExecutionResult(
                    ok = true,
                    outputJson = buildJsonObject {
                        put("written", true)
                        put("path", path)
                        put("mode", mode)
                    }.toString(),
                    summary = "Заметка записана: $path",
                )
            is AppResult.Error -> fail("vault_error", result.message, result.message)
        }
    }

    private suspend fun tasksCreate(args: Map<String, String>): ToolExecutionResult {
        val title = args["title"]?.trim().orEmpty()
        if (title.isEmpty() || title.length > 160) return invalid("title обязателен (1..160 символов)")
        val dueRaw = args["due"]?.trim().orEmpty()
        val dueAt =
            if (dueRaw.isEmpty() || dueRaw.equals("null", ignoreCase = true)) {
                null
            } else {
                parseIsoMillis(dueRaw) ?: return invalid("due должен быть ISO-8601 или null")
            }
        val priority = args["priority"]?.trim()?.lowercase()?.takeUnless { it.isEmpty() } ?: "normal"
        if (priority !in setOf("low", "normal", "high")) return invalid("priority должен быть low|normal|high")
        val recordingId = args["recordingId"]?.trim()?.takeIf { it.isNotEmpty() }
        val now = clock.nowMillis()
        val seq = counter.incrementAndGet()
        val taskId = "task_${now}_$seq"
        val stickerId = "stk_task_${now}_$seq"
        val subtitle =
            buildList {
                add("приоритет: $priority")
                if (dueRaw.isNotEmpty() && !dueRaw.equals("null", ignoreCase = true)) add("до ${dueRaw.take(48)}")
            }.joinToString(", ")
        val safeName = title.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), " ").trim().take(60).ifBlank { "task" }
        val notePath = "Tasks/$safeName.md"
        val sticker =
            Sticker(
                id = stickerId,
                type = StickerType.TASK,
                status = StickerStatus.PENDING,
                title = title,
                subtitle = subtitle,
                confidence = 0.9f,
                recordingId = recordingId,
                createdAt = now,
                updatedAt = now,
                task = TaskItem(id = taskId, title = title, dueAt = dueAt, priority = priority, done = false),
                notePath = notePath,
            )
        when (val created = stickers.create(sticker)) {
            is AppResult.Error -> return fail("sticker_error", created.message, created.message)
            is AppResult.Success -> Unit
        }
        // Заметка Tasks/ — вспомогательная: ошибка записи не отменяет созданную задачу.
        runCatching {
            val noteText =
                buildString {
                    appendLine("# $title")
                    appendLine()
                    appendLine("- Статус: PENDING")
                    appendLine("- Приоритет: $priority")
                    if (dueRaw.isNotEmpty() && !dueRaw.equals("null", ignoreCase = true)) appendLine("- Срок: $dueRaw")
                    if (recordingId != null) appendLine("- Запись: $recordingId")
                }
            vault.create(notePath, noteText)
        }
        val output = buildJsonObject {
            put("created", true)
            put("title", title)
            put("subtitle", subtitle)
            put("taskId", taskId)
            put("stickerId", stickerId)
            put("ts", now)
            put("priority", priority)
            put("notePath", notePath)
            if (dueAt != null) put("dueAt", dueAt)
            if (dueRaw.isNotEmpty() && !dueRaw.equals("null", ignoreCase = true)) put("due", dueRaw)
        }
        return ToolExecutionResult(
            ok = true,
            outputJson = output.toString(),
            summary = "Создана задача: $title",
        )
    }

    private fun phonePrepareCall(args: Map<String, String>): ToolExecutionResult {
        val contact = args["contact"]?.trim().orEmpty()
        val phone = (args["phone"] ?: args["number"])?.trim()?.takeIf { it.isNotEmpty() }
        val goal = args["goal"]?.trim().orEmpty()
        if (goal.isEmpty() || goal.length > 300) return invalid("goal обязателен (1..300 символов)")
        if (contact.isEmpty() && phone == null) return invalid("Нужен contact или phone/number")
        if (contact.length > 120) return invalid("contact слишком длинный (максимум 120)")
        if (phone != null && !PHONE_REGEX.matches(phone)) return invalid("Некорректный номер телефона")
        val maxDuration =
            optionalInt(args, "maxDurationSec", default = 120, range = 15..3600)
                ?: return invalid("maxDurationSec вне диапазона 15..3600")
        val atRaw = args["at"]?.trim().orEmpty()
        val scheduledAt =
            if (atRaw.isEmpty() || atRaw.equals("null", ignoreCase = true)) {
                null
            } else {
                parseIsoMillis(atRaw) ?: return invalid("at должен быть ISO-8601 или null")
            }
        val contactName = contact.ifEmpty { phone ?: "" }
        val draftId = "call_draft_${clock.nowMillis()}_${counter.incrementAndGet()}"
        val output = buildJsonObject {
            put("pendingConfirmation", true)
            put("draftId", draftId)
            put("contactName", contactName)
            if (phone != null) put("phoneNumber", phone)
            put("goal", goal)
            if (scheduledAt != null) put("scheduledAt", scheduledAt)
            put("maxDurationSec", maxDuration)
        }
        return ToolExecutionResult(
            ok = true,
            outputJson = output.toString(),
            summary = "Звонок подготовлен и ждёт подтверждения: $contactName — ${goal.take(80)}",
            pendingConfirmation = true,
        )
    }

    private suspend fun contactsSearch(args: Map<String, String>): ToolExecutionResult {
        val query = args["query"]?.trim().orEmpty()
        if (query.isEmpty() || query.length > 100) return invalid("query обязателен (1..100 символов)")
        val limit =
            optionalInt(args, "limit", default = 5, range = 1..10)
                ?: return invalid("limit вне диапазона 1..10")
        val contacts = telephony.contacts(query).first().take(limit)
        val output = buildJsonObject {
            putJsonArray("contacts") {
                contacts.forEach { contact ->
                    addJsonObject {
                        put("name", contact.name)
                        put("phone", contact.phoneNumber)
                        put("contactId", contact.id)
                        contact.organization?.let { put("organization", it) }
                    }
                }
            }
        }
        return ToolExecutionResult(
            ok = true,
            outputJson = output.toString(),
            summary = "Найдено контактов: ${contacts.size} по запросу «${query.take(40)}»",
        )
    }

    private fun calendarFindFreeSlots(args: Map<String, String>): ToolExecutionResult {
        val day = args["day"]?.trim().orEmpty()
        if (!DAY_REGEX.matches(day)) return invalid("day обязателен в формате YYYY-MM-DD")
        runCatching { LocalDate.parse(day) }.getOrElse { return invalid("day не является корректной датой") }
        val duration =
            optionalInt(args, "duration_min", default = 60, range = 15..720)
                ?: return invalid("duration_min вне диапазона 15..720")
        val earliest = args["earliest"]?.trim()?.takeUnless { it.isEmpty() } ?: "09:00"
        val latest = args["latest"]?.trim()?.takeUnless { it.isEmpty() } ?: "21:00"
        val start = parseClock(earliest) ?: return invalid("earliest должен быть HH:mm")
        val end = parseClock(latest) ?: return invalid("latest должен быть HH:mm")
        if (start >= end) return invalid("earliest должен быть раньше latest")
        val slots = mutableListOf<String>()
        var cursor = start
        while (cursor + duration <= end && slots.size < MAX_SLOTS) {
            slots += "${formatClock(cursor)}-${formatClock(cursor + duration)}"
            cursor += duration
        }
        val output = buildJsonObject {
            put("day", day)
            put("durationMin", duration)
            putJsonArray("slots") { slots.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
        }
        val summary =
            if (slots.isEmpty()) "Свободных окон на $day нет"
            else "Свободно окон: ${slots.size} на $day (${slots.first()})"
        return ToolExecutionResult(ok = true, outputJson = output.toString(), summary = summary)
    }

    private fun companionStatus(): ToolExecutionResult {
        val link = companion.linkState.value
        val device = companion.device.value
        val preview = companion.preview.value
        val linked = link == CompanionLinkState.LINKED
        val battery = device?.batteryPct ?: preview.batteryPct
        val firmware = device?.firmwareVersion ?: preview.firmwareVersion
        val output = buildJsonObject {
            put("linked", linked)
            put("link", link.name)
            device?.let {
                put("device", it.name)
                put("deviceId", it.id)
                put("address", it.address)
                put("rssi", it.rssi)
                put("lastSeenAt", it.lastSeenAt)
            }
            put("battery", battery)
            put("firmware", firmware)
        }
        val summary =
            if (linked) "Компаньон связан: ${device?.name ?: "устройство"}, батарея $battery%"
            else "Компаньон не связан (${link.name})"
        return ToolExecutionResult(ok = true, outputJson = output.toString(), summary = summary)
    }

    private fun artifactCreate(args: Map<String, String>): ToolExecutionResult {
        val typeRaw = args["type"]?.trim().orEmpty()
        val type =
            ArtifactType.entries.firstOrNull { it.name.equals(typeRaw, ignoreCase = true) }
                ?: return invalid("type должен быть одним из: ${ArtifactType.entries.joinToString { it.name }}")
        val title = args["title"]?.trim().orEmpty()
        if (title.isEmpty() || title.length > 120) return invalid("title обязателен (1..120 символов)")
        val markdown = args["markdown"] ?: return invalid("markdown обязателен")
        if (markdown.isBlank() || markdown.length > 20_000) return invalid("markdown обязателен (максимум 20000 символов)")
        val subtitle = args["subtitle"]?.trim().orEmpty()
        if (subtitle.length > 200) return invalid("subtitle слишком длинный (максимум 200)")
        val artifactId = "art_${clock.nowMillis()}_${counter.incrementAndGet()}"
        val output = buildJsonObject {
            put("created", true)
            put("type", type.name)
            put("title", title)
            put("subtitle", subtitle)
            put("markdown", markdown)
            put("artifactId", artifactId)
        }
        return ToolExecutionResult(
            ok = true,
            outputJson = output.toString(),
            summary = "Создан артефакт: $title",
        )
    }

    private fun now(): ToolExecutionResult {
        val nowMs = clock.nowMillis()
        val zone = ZoneId.systemDefault()
        val zoned = Instant.ofEpochMilli(nowMs).atZone(zone)
        val date = zoned.toLocalDate().toString()
        val time = zoned.toLocalTime().withNano(0).toString()
        val iso = zoned.format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
        val output = buildJsonObject {
            put("date", date)
            put("time", time)
            put("timezone", zone.id)
            put("offset", zoned.offset.id)
            put("iso", iso)
            put("epochMs", nowMs)
        }
        return ToolExecutionResult(
            ok = true,
            outputJson = output.toString(),
            summary = "Сейчас $date $time ($iso, ${zone.id})",
        )
    }

    private fun webSearch(args: Map<String, String>): ToolExecutionResult {
        val query = args["query"]?.trim().orEmpty()
        if (query.isEmpty() || query.length > 200) return invalid("query обязателен (1..200 символов)")
        optionalInt(args, "limit", default = 5, range = 1..10)
            ?: return invalid("limit вне диапазона 1..10")
        val airGap =
            settings.privacy.value.airGap ||
                settings.routingPolicy.value.profile == RoutingProfile.AIR_GAP
        if (airGap) {
            return fail("blocked_by_air_gap", "Веб-поиск запрещён в Air-Gap", "Веб-поиск заблокирован Air-Gap")
        }
        return notConnected("web_search")
    }

    private fun notConnected(name: String): ToolExecutionResult =
        ToolExecutionResult(
            ok = false,
            outputJson = buildJsonObject {
                put("error", "tool_unavailable")
                put("name", name)
                put("message", "Инструмент «$name» не подключён в прототипе")
            }.toString(),
            summary = "Инструмент «$name» не подключён в прототипе",
        )

    private fun invalid(message: String): ToolExecutionResult =
        ToolExecutionResult(
            ok = false,
            outputJson = buildJsonObject {
                put("error", "invalid_arguments")
                put("message", message)
            }.toString(),
            summary = "Некорректные аргументы: $message",
        )

    private fun fail(error: String, message: String, summary: String): ToolExecutionResult =
        ToolExecutionResult(
            ok = false,
            outputJson = buildJsonObject {
                put("error", error)
                put("message", message)
            }.toString(),
            summary = summary,
        )

    private fun optionalInt(args: Map<String, String>, key: String, default: Int, range: IntRange): Int? {
        val raw = args[key]?.trim()
        if (raw.isNullOrEmpty()) return default
        val value = raw.toIntOrNull() ?: return null
        return value.takeIf { it in range }
    }

    private fun parseIsoMillis(raw: String): Long? {
        val trimmed = raw.trim()
        runCatching { return OffsetDateTime.parse(trimmed).toInstant().toEpochMilli() }
        runCatching { return Instant.parse(trimmed).toEpochMilli() }
        runCatching {
            return LocalDate.parse(trimmed).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        }
        return null
    }

    private fun parseClock(raw: String): Int? {
        if (!CLOCK_REGEX.matches(raw)) return null
        val (h, m) = raw.split(":").map { it.toInt() }
        if (h !in 0..23 || m !in 0..59) return null
        return h * 60 + m
    }

    private fun formatClock(minutes: Int): String = "%02d:%02d".format(minutes / 60, minutes % 60)

    private companion object {
        const val MAX_SLOTS = 12
        val PATH_REGEX = Regex("^(Daily|Transcripts|Meetings|Ideas|Promises|Tasks|Audio)/[^/]+\\.md$")
        val DAY_REGEX = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        val CLOCK_REGEX = Regex("^\\d{2}:\\d{2}$")
        val PHONE_REGEX = Regex("^[+0-9()\\-\\s]{5,20}$")
    }
}
