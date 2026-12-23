package com.potslab.potsy.prod

import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.CalendarEventDraft
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.DailyDigest
import com.potslab.potsy.core.model.DigestPoint
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTool
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.QuoteCard
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TaskItem
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.TranscriptSegment
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import com.potslab.potsy.core.model.VaultDocument
import java.time.Instant
import java.time.ZoneOffset

/**
 * Компактные seed-данные prod-флора: адаптированная выборка из фикстур `:core:mock`.
 * Feature-модули не видят `:core:mock`, поэтому данные живут в prod-слое.
 */
internal object ProdSeed {
    const val BASE_EPOCH_MS = 1_797_832_800_000L
    const val HOUR_MS = 3_600_000L
    const val MINUTE_MS = 60_000L
    const val TODAY = "2026-12-21"
    const val DINNER_AT = 1_797_872_400_000L

    private fun waveform(seed: Float, size: Int = 32): List<Float> =
        List(size) { i ->
            val x = i.toFloat() / size
            (0.2f + 0.6f * kotlin.math.abs(kotlin.math.sin(x * 12.56f + seed))).coerceIn(0.05f, 1f)
        }

    private val alexey = SpeakerLabel("Алексей", SpeakerRole.USER)
    private val agent = SpeakerLabel("Агент", SpeakerRole.OTHER)
    private val admin = SpeakerLabel("Администратор", SpeakerRole.CONTACT)

    // ---------- Pulse ----------
    val recordings: List<RecordingSession> =
        listOf(
            RecordingSession(
                id = "rec_1",
                title = "Заказ столика в «Пряном»",
                source = RecordingSource.PHONE,
                route = AudioRoute.PHONE_MIC,
                startedAt = BASE_EPOCH_MS,
                durationMs = 12 * MINUTE_MS,
                summary = "Агент забронировал столик на двоих в ресторане «Пряный» на 20:00, подтвердил депозит и попросил стол у окна.",
                tags = listOf("звонки", "личное", "бронь"),
                waveform = waveform(0.4f),
                speakers = listOf(alexey, agent, admin),
                vaultPath = "Meetings/2026-12-21-restaurant.md",
                stickerCount = 2,
            ),
            RecordingSession(
                id = "rec_2",
                title = "Планёрка по продукту Potsy",
                source = RecordingSource.BT,
                route = AudioRoute.BT_HEADSET,
                startedAt = BASE_EPOCH_MS - 2 * HOUR_MS,
                durationMs = 48 * MINUTE_MS,
                summary = "Обсудили релиз 0.1.0: фокус на аватаре, BLE и AI Hub; демо для инвестора — к пятнице.",
                tags = listOf("работа", "продукт", "планёрка"),
                waveform = waveform(1.7f),
                speakers = listOf(alexey, SpeakerLabel("Марина", SpeakerRole.CONTACT)),
                vaultPath = "Meetings/2026-12-21-planning.md",
                stickerCount = 1,
            ),
            RecordingSession(
                id = "rec_3",
                title = "Идея голосового секретаря",
                source = RecordingSource.PHONE,
                route = AudioRoute.PHONE_MIC,
                startedAt = BASE_EPOCH_MS - 5 * HOUR_MS,
                durationMs = 6 * MINUTE_MS,
                summary = "Секретарь принимает входящие при режиме «Занят», записывает суть и присылает карточку с действиями.",
                tags = listOf("идеи", "продукт", "секретарь"),
                waveform = waveform(2.9f),
                speakers = listOf(alexey),
                vaultPath = "Ideas/Голосовой секретарь.md",
                stickerCount = 1,
            ),
        )

    val transcripts: Map<String, List<TranscriptSegment>> =
        mapOf(
            "rec_1" to
                listOf(
                    TranscriptSegment("seg_1_1", "rec_1", alexey, "Закажи, пожалуйста, столик в «Пряном» на вечер, на двоих.", 0, 4_200, 0.96f),
                    TranscriptSegment("seg_1_2", "rec_1", agent, "Звоню в ресторан «Пряный» и уточняю свободные окна на 20:00.", 4_800, 8_900, 0.93f),
                    TranscriptSegment("seg_1_3", "rec_1", admin, "Добрый вечер! На 20:00 есть столик у окна, депозит 1 000 рублей.", 9_500, 14_200, 0.91f),
                ),
            "rec_2" to
                listOf(
                    TranscriptSegment("seg_2_1", "rec_2", SpeakerLabel("Марина", SpeakerRole.CONTACT), "Главный риск релиза — успеть с аватаром и BLE.", 0, 6_500, 0.92f),
                    TranscriptSegment("seg_2_2", "rec_2", alexey, "Аватар, AI Hub и прошивка — приоритет P0.", 7_000, 12_400, 0.95f),
                ),
            "rec_3" to
                listOf(
                    TranscriptSegment("seg_3_1", "rec_3", alexey, "Входящий звонок при «Занят» примет агент-секретарь.", 0, 5_000, 0.94f),
                    TranscriptSegment("seg_3_2", "rec_3", alexey, "Он запишет саммари и пришлёт карточку на ESP32.", 5_500, 10_200, 0.92f),
                ),
        )

    val promises: List<PromiseItem> =
        listOf(
            PromiseItem("pr_1", "Отправить Илье макет AI Hub до среды", BASE_EPOCH_MS + 2 * 24 * HOUR_MS, contact = "Илья"),
            PromiseItem("pr_2", "Забронировать переговорку на демо в пятницу", BASE_EPOCH_MS + 4 * 24 * HOUR_MS, contact = "Марина"),
        )

    val stickers: List<Sticker> =
        listOf(
            Sticker(
                id = "stk_101",
                type = StickerType.CALL_DRAFT,
                status = StickerStatus.PENDING,
                title = "Позвонить в «Пряный»",
                subtitle = "Подтвердить бронь на 20:00",
                confidence = 0.87f,
                recordingId = "rec_1",
                createdAt = BASE_EPOCH_MS + 5 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS + 5 * MINUTE_MS,
                callDraft = CallDraft("call_draft_1", "Ресторан «Пряный»", "8 (495) 120-20-20", "Забронировать столик на двоих на 20:00", DINNER_AT),
            ),
            Sticker(
                id = "stk_102",
                type = StickerType.CALENDAR_EVENT,
                status = StickerStatus.PENDING,
                title = "Ужин в «Пряном»",
                subtitle = "Сегодня, 20:00, стол у окна",
                confidence = 0.91f,
                recordingId = "rec_1",
                createdAt = BASE_EPOCH_MS + 12 * MINUTE_MS,
                calendarEvent = CalendarEventDraft("cal_1", "Ужин в «Пряном»", DINNER_AT, DINNER_AT + 2 * HOUR_MS, "ул. Тверская, 12"),
            ),
            Sticker(
                id = "stk_103",
                type = StickerType.NOTE_IDEA,
                status = StickerStatus.ACCEPTED,
                title = "Секретарь на входящих",
                subtitle = "Идея: автоприём при «Занят»",
                confidence = 0.82f,
                recordingId = "rec_3",
                createdAt = BASE_EPOCH_MS - 4 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 3 * HOUR_MS,
                notePath = "Ideas/Голосовой секретарь.md",
            ),
            Sticker(
                id = "stk_105",
                type = StickerType.PROMISE,
                status = StickerStatus.PENDING,
                title = "Отправить Илье макет до среды",
                subtitle = "Обещание с планёрки",
                confidence = 0.89f,
                recordingId = "rec_2",
                createdAt = BASE_EPOCH_MS - 2 * HOUR_MS,
                promise = promises.first(),
            ),
            Sticker(
                id = "stk_106",
                type = StickerType.TASK,
                status = StickerStatus.PENDING,
                title = "Подготовить демо для инвестора",
                subtitle = "До пятницы, приоритет высокий",
                confidence = 0.84f,
                recordingId = "rec_2",
                createdAt = BASE_EPOCH_MS - 27 * HOUR_MS,
                task = TaskItem("task_1", "Подготовить демо для инвестора", BASE_EPOCH_MS + 4 * 24 * HOUR_MS, "high"),
            ),
            Sticker(
                id = "stk_107",
                type = StickerType.QUOTE,
                status = StickerStatus.PENDING,
                title = "«Лучший интерфейс — тот, который не мешает думать»",
                subtitle = "Фраза дня",
                confidence = 0.93f,
                recordingId = "rec_1",
                createdAt = BASE_EPOCH_MS - 30 * HOUR_MS,
                quote = QuoteCard("q_1", "Лучший интерфейс — тот, который не мешает думать.", "Алексей", "Прогулка"),
            ),
        )

    val phraseOfDay: QuoteCard =
        QuoteCard("q_1", "Лучший интерфейс — тот, который не мешает думать.", "Алексей", "Прогулка 20 декабря")

    val dailyDigest: DailyDigest =
        DailyDigest(
            date = TODAY,
            recordingMinutes = 66,
            conversations = 3,
            streakDays = 12,
            keyPoints =
                listOf(
                    DigestPoint("kp_1", "Столик в «Пряном» забронирован на 20:00", rating = 1),
                    DigestPoint("kp_2", "Релиз 0.1.0: аватар, AI Hub и прошивка — приоритет P0", rating = 1),
                    DigestPoint("kp_3", "Макет AI Hub от Ильи — до среды", rating = 0),
                ),
            focusTomorrow = "Забронировать переговорку на демо и собрать APK 0.1.0",
            promises = promises,
            phraseOfDay = phraseOfDay,
            newStickersCount = stickers.count { it.status == StickerStatus.PENDING },
            recordingsCount = recordings.size,
        )

    fun summaries(): Map<String, MeetingSummary> =
        recordings.associate { rec ->
            rec.id to
                MeetingSummary(
                    title = rec.title,
                    summary = rec.summary,
                    bullets = transcripts[rec.id].orEmpty().map { "${it.speaker.name}: ${it.text}" },
                    actionItems = stickers.filter { it.recordingId == rec.id && it.type == StickerType.TASK }.map { it.title },
                    generatedAt = rec.startedAt + rec.durationMs,
                )
        }

    // ---------- Vault ----------
    private const val TZ_OFFSET_MIN = 180
    private val WIKILINK = Regex("""\[\[([^\]|#]+)(?:[#|][^\]]*)?]]""")

    private fun isoDate(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(TZ_OFFSET_MIN * 60)).toLocalDate().toString()

    private fun note(
        path: String,
        title: String,
        tags: List<String>,
        body: String,
        updatedAt: Long = BASE_EPOCH_MS,
    ): VaultDocument {
        val frontmatter =
            linkedMapOf(
                "title" to title,
                "tags" to tags.joinToString(", "),
                "updated" to isoDate(updatedAt),
            )
        val content =
            buildString {
                appendLine("---")
                frontmatter.forEach { (k, v) -> appendLine("$k: $v") }
                appendLine("---")
                appendLine()
                appendLine("# $title")
                appendLine()
                appendLine(body.trim())
                appendLine()
            }
        val links = WIKILINK.findAll(body).map { it.groupValues[1].trim() }.distinct().toList()
        return VaultDocument(path, title, content, frontmatter, links, updatedAt, tags)
    }

    val vaultDocuments: List<VaultDocument> =
        listOf(
            note(
                path = "Daily/2026-12-21.md",
                title = "Итоги дня 21 декабря",
                tags = listOf("daily", "итоги"),
                updatedAt = BASE_EPOCH_MS + 5 * HOUR_MS,
                body =
                    """
                    Сегодня записи и 66 минут аудио. Главное — [[Заказ столика в Пряном]] и [[Планёрка по продукту Potsy]].
                    Идея дня: [[Голосовой секретарь]].
                    """.trimIndent(),
            ),
            note(
                path = "Meetings/2026-12-21-restaurant.md",
                title = "Заказ столика в Пряном",
                tags = listOf("встреча", "бронь"),
                updatedAt = BASE_EPOCH_MS + 15 * MINUTE_MS,
                body =
                    """
                    Ресторан «Пряный», ул. Тверская, 12. Столик на двоих на 20:00, стол у окна, депозит 1 000 ₽.
                    Подробности: [[Транскрипт: звонок в «Пряный»]]. Итоги: [[Итоги дня 21 декабря]].
                    """.trimIndent(),
            ),
            note(
                path = "Transcripts/2026-12-21-restaurant.md",
                title = "Транскрипт: звонок в «Пряный»",
                tags = listOf("transcript", "звонки"),
                updatedAt = BASE_EPOCH_MS + 10 * MINUTE_MS,
                body =
                    """
                    Алексей: Закажи столик в «Пряном» на вечер, на двоих.
                    Администратор: На 20:00 есть столик у окна, депозит 1 000 рублей.
                    Итог: [[Заказ столика в Пряном]].
                    """.trimIndent(),
            ),
            note(
                path = "Ideas/Голосовой секретарь.md",
                title = "Голосовой секретарь",
                tags = listOf("идеи", "продукт"),
                updatedAt = BASE_EPOCH_MS - 3 * HOUR_MS,
                body =
                    """
                    Входящий звонок при «Занят» принимает агент-секретарь и присылает карточку на ESP32.
                    См. [[Итоги дня 21 декабря]].
                    """.trimIndent(),
            ),
        )

    // ---------- System / settings ----------
    val defaultPermissions: Map<ToolCategory, PermissionLevel> =
        mapOf(
            ToolCategory.MEMORY to PermissionLevel.AUTO_READ,
            ToolCategory.VAULT to PermissionLevel.ASK,
            ToolCategory.CALENDAR to PermissionLevel.ASK,
            ToolCategory.CONTACTS to PermissionLevel.ASK,
            ToolCategory.TASKS to PermissionLevel.ASK,
            ToolCategory.TELEPHONY to PermissionLevel.ASK,
            ToolCategory.WEB to PermissionLevel.OFF,
            ToolCategory.COMPANION to PermissionLevel.AUTO_READ,
            ToolCategory.ARTIFACTS to PermissionLevel.AUTO,
        )

    val privacy: PrivacySettings =
        PrivacySettings(
            airGap = false,
            encryptDatabase = true,
            autoDeleteAudioDays = 30,
            shareDiagnostics = false,
            allowCloudFallback = true,
            batteryOptimizationExempt = false,
            localMcpServerEnabled = true,
            localMcpPort = 8765,
        )

    val routingPolicy: RoutingPolicy =
        RoutingPolicy(
            profile = RoutingProfile.LOCAL_CLOUD,
            allowCloud = true,
            fallbackToCloud = true,
            cloudProviderId = "openai",
        )

    private val mcpTools: Map<String, List<McpTool>> =
        mapOf(
            "filesystem" to
                listOf(
                    McpTool("read_file", "Прочитать файл из разрешённой папки", """{"type":"object","properties":{"path":{"type":"string"}}}"""),
                    McpTool("list_directory", "Список файлов в папке", """{"type":"object","properties":{"path":{"type":"string"}}}"""),
                ),
            "web-search" to
                listOf(
                    McpTool("web_search", "Поиск в вебе", """{"type":"object","properties":{"query":{"type":"string"}}}"""),
                    McpTool("fetch_page", "Загрузить страницу по URL", """{"type":"object","properties":{"url":{"type":"string"}}}"""),
                ),
        )

    val mcpServers: List<McpServerConfig> =
        listOf(
            McpServerConfig(
                id = "filesystem",
                name = "filesystem",
                url = "http://127.0.0.1:4100/mcp",
                transport = McpTransport.STREAMABLE_HTTP,
                enabled = true,
                tools = mcpTools.getValue("filesystem"),
                lastConnectedAt = BASE_EPOCH_MS,
            ),
            McpServerConfig(
                id = "web-search",
                name = "web-search",
                url = "https://mcp.potsy.example/search",
                transport = McpTransport.SSE,
                enabled = false,
                tools = mcpTools.getValue("web-search"),
            ),
        )

    val mcpStatuses: Map<String, McpServerStatus> =
        mapOf(
            "filesystem" to McpServerStatus("filesystem", connected = true, toolCount = 2, message = "подключён"),
            "web-search" to McpServerStatus("web-search", connected = false, toolCount = 2, message = "выключен"),
        )

    val toolDefinitions: List<ToolDefinition> =
        listOf(
            ToolDefinition("search_transcripts", "Поиск по транскриптам записей", ToolCategory.MEMORY, PermissionLevel.AUTO_READ),
            ToolDefinition("vault_search", "Поиск по заметкам Vault", ToolCategory.VAULT, PermissionLevel.AUTO_READ),
            ToolDefinition("vault_read_note", "Прочитать заметку Vault по пути", ToolCategory.VAULT, PermissionLevel.AUTO_READ),
            ToolDefinition("calendar_find_free_slots", "Найти свободные окна в календаре", ToolCategory.CALENDAR, PermissionLevel.ASK),
            ToolDefinition("calendar_create_event", "Создать событие в календаре", ToolCategory.CALENDAR, PermissionLevel.ASK),
            ToolDefinition("contacts_search", "Поиск контакта", ToolCategory.CONTACTS, PermissionLevel.AUTO_READ),
            ToolDefinition("tasks_create", "Создать задачу из стикера", ToolCategory.TASKS, PermissionLevel.ASK),
            ToolDefinition("phone_prepare_call", "Подготовить звонок (требует подтверждения)", ToolCategory.TELEPHONY, PermissionLevel.ASK),
            ToolDefinition("web_search", "Веб-поиск через MCP", ToolCategory.WEB, PermissionLevel.ASK),
            ToolDefinition("companion_ping", "Найти устройство ESP32-S3", ToolCategory.COMPANION, PermissionLevel.AUTO_READ),
            ToolDefinition("artifact_create", "Создать артефакт (таблица, план, документ)", ToolCategory.ARTIFACTS, PermissionLevel.AUTO),
        )

    val companionDevice: CompanionDevice =
        CompanionDevice(
            id = "cube-01",
            name = "Potsy Cube",
            address = "AA:BB:CC:DD:EE:01",
            firmwareVersion = PotsyGatt.FIRMWARE_VERSION,
            batteryPct = 74,
            bufferBytes = 12 * 1024,
            lastSeenAt = BASE_EPOCH_MS,
            buttonProfile = CompanionButtonProfile.THREE_BUTTONS,
            paired = true,
            rssi = -54,
        )

    val scanDevices: List<CompanionDevice> =
        listOf(
            companionDevice,
            CompanionDevice(
                id = "zheng-01",
                name = "Potsy Zhengchen",
                address = "AA:BB:CC:DD:EE:02",
                firmwareVersion = PotsyGatt.FIRMWARE_VERSION,
                batteryPct = 91,
                lastSeenAt = BASE_EPOCH_MS - 60_000,
                paired = false,
                rssi = -67,
            ),
        )

    val companionPreview: CompanionScreenPreview =
        CompanionScreenPreview(
            screen = "idle",
            avatar = AvatarState.IDLE,
            link = CompanionLinkState.LINKED,
            batteryPct = 74,
            firmwareVersion = PotsyGatt.FIRMWARE_VERSION,
            clockEpochSec = BASE_EPOCH_MS / 1000,
            tzOffsetMin = 180,
            title = "Сегодня",
            subtitle = "3 записи • 66 мин",
            stickerBadge = 5,
            unreadBadge = 1,
            lastChatText = "Столик на 20:00 в «Пряном» подтверждён.",
        )

    // ---------- AI Hub ----------
    val providers: List<OpenAiProvider> =
        listOf(
            OpenAiProvider(
                id = "openai",
                name = "OpenAI",
                baseUrl = "https://api.openai.com/v1",
                timeoutSec = 60,
            ),
            OpenAiProvider(
                id = "openrouter",
                name = "OpenRouter",
                baseUrl = "https://openrouter.ai/api/v1",
                headers = mapOf("HTTP-Referer" to "https://potsy.local"),
                timeoutSec = 90,
            ),
            OpenAiProvider(
                id = "lmstudio",
                name = "LM Studio (локально)",
                baseUrl = "http://192.168.1.10:1234/v1",
                timeoutSec = 30,
            ),
        )

    val liteRtCatalog: List<LiteRtModelInfo> =
        listOf(
            LiteRtModelInfo("qwen3-1.7b", "Qwen3 1.7B", "1.7B", 1_100, 2_400, "int4", true, "litert-community/Qwen3-1.7B", "Qwen3-1.7B-int4.litertlm"),
            LiteRtModelInfo("gemma3-1b", "Gemma-3 1B", "1B", 760, 1_800, "int4", true, "litert-community/Gemma-3-1B-it", "Gemma-3-1B-it-int4.litertlm"),
            LiteRtModelInfo("qwen3-4b", "Qwen3 4B", "4B", 2_500, 4_600, "int4", true, "litert-community/Qwen3-4B", "Qwen3-4B-int4.litertlm"),
            LiteRtModelInfo("phi4-mini", "Phi-4-mini", "3.8B", 2_200, 4_200, "int4", true, "litert-community/Phi-4-mini-instruct", "Phi-4-mini-int4.litertlm"),
        )

    val gigaAmCatalog: List<GigaAmVariant> =
        listOf(
            GigaAmVariant("gigaam-v4-ctc-int8", "GigaAM-v4 CTC E2E (int8)", "CTC", 210, "быстрый фон", installed = true),
            GigaAmVariant("gigaam-v4-rntt-int8", "GigaAM-v4 RNN-T E2E (int8)", "RNN_T", 350, "повышенная точность"),
            GigaAmVariant("gigaam-multilingual-v2", "GigaAM Multilingual v2", "MULTILINGUAL", 480, "RU + EN"),
        )

    val piperCatalog: List<PiperVoice> =
        listOf(
            PiperVoice("ru_irina_medium", "Ирина", "ru", "medium", 63, description = "Тёплый женский голос", installed = true),
            PiperVoice("ru_dmitri_medium", "Дмитрий", "ru", "medium", 60, description = "Спокойный мужской голос"),
            PiperVoice("ru_denis_high", "Денис", "ru", "high", 108, description = "Выразительный голос"),
            PiperVoice("en_amy_medium", "Amy", "en", "medium", 63, description = "Английский голос"),
            PiperVoice("en_lessac_high", "Lessac", "en", "high", 109, description = "Английский высокой точности"),
        )

    val mainLlmConfig: LlmProviderConfig =
        LlmProviderConfig(
            providerId = "local",
            providerName = "LiteRT-LM",
            model = "qwen3-1.7b",
            localModelId = "qwen3-1.7b",
            routingProfile = RoutingProfile.LOCAL_CLOUD,
            systemPrompt = "Ты — Potsy, локальный персональный ассистент. Отвечай кратко и по делу.",
        )

    val backgroundLlmConfig: LlmProviderConfig =
        LlmProviderConfig(
            providerId = "local",
            providerName = "LiteRT-LM",
            model = "gemma3-1b",
            localModelId = "gemma3-1b",
            temperature = 0.2f,
            maxTokens = 512,
            routingProfile = RoutingProfile.AIR_GAP,
            systemPrompt = "Сформируй саммари встречи и предложи стикеры действий в JSON.",
        )

    val sttSettings: SttSettings =
        SttSettings(
            variantId = "gigaam-v4-ctc-int8",
            streaming = true,
            chunkMs = 1000,
            vadEnabled = true,
            silencePauseMs = 800,
            diarization = true,
            myVoiceSampleRecorded = true,
        )

    val ttsSettings: TtsSettings = TtsSettings(voiceId = "ru_irina_medium", speed = 1.0f, pauseMs = 150)

    val vadSettings: VadSettings =
        VadSettings(threshold = 0.52f, minSpeechMs = 250, silencePauseMs = 800, mergeGapMs = 400, sensitivity = 0.6f)
}
