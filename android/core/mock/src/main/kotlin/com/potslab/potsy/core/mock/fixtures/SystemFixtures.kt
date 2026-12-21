package com.potslab.potsy.core.mock.fixtures

import com.potslab.potsy.core.mock.fixtures.MockFixtures.BASE_EPOCH_MS
import com.potslab.potsy.core.mock.fixtures.MockFixtures.HOUR_MS
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallParty
import com.potslab.potsy.core.model.CallSession
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionDevice
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.CompanionScreenPreview
import com.potslab.potsy.core.model.Contact
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTool
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PotsyGatt
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.SecretarySettings
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.TelephonyRoleState
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition

/** Телефония, компаньон ESP32, MCP, приватность и инструменты (docs/01 §3.7). */
object SystemFixtures {
    val contacts: List<Contact> =
        listOf(
            Contact("c_1", "Мария, «Пряный»", "+7 (495) 120-20-20", "Ресторан «Пряный»", "Столик у окна, депозит 1000 ₽"),
            Contact("c_2", "Курьер Игорь", "+7 (926) 000-11-22", "Доставка", "Доставка сегодня 18:00–20:00"),
            Contact("c_3", "Марина", "+7 (903) 111-22-33", "Potsy", "Продукт"),
            Contact("c_4", "Илья", "+7 (903) 444-55-66", "Potsy", "Дизайн"),
            Contact("c_5", "Олег", "+7 (905) 777-88-99", "Инвестор", "Демо на следующей неделе"),
        )

    val restaurantParty = CallParty("Ресторан «Пряный»", "+7 (495) 120-20-20", "c_1")
    val courierParty = CallParty("Курьер (доставка)", "+7 (926) 000-11-22", "c_2")

    val secretarySettings: SecretarySettings =
        SecretarySettings(
            busyAutoAnswerEnabled = true,
            greetingTemplate = "Здравствуйте! Я ассистент Алексея. Чем могу помочь?",
            maxDurationSec = 120,
            createStickers = true,
            notifyCompanion = true,
        )

    /** Входящий SIM-звонок, который перехватывает секретарь. */
    val incomingCourierCall: CallSession =
        CallSession(
            id = "call_in_courier",
            party = courierParty,
            direction = CallDirection.INCOMING,
            mode = CallMode.SIM_SCREENING,
            state = CallState.RINGING,
            startedAt = BASE_EPOCH_MS + 6 * HOUR_MS,
            goal = "Уточнить время доставки",
            summary = "Курьер, уточняет время доставки: сегодня с 18:00 до 20:00.",
            isSecretary = true,
            recorded = false,
        )

    /** Активный SIP-звонок агента в ресторан. */
    val activeRestaurantCall: CallSession =
        CallSession(
            id = "call_out_restaurant",
            party = restaurantParty,
            direction = CallDirection.OUTGOING,
            mode = CallMode.SIP_VOIP,
            state = CallState.ACTIVE_AGENT,
            startedAt = BASE_EPOCH_MS + 10 * 60_000,
            goal = "Забронировать столик на двоих на 20:00",
            summary = "Столик на 20:00 у окна подтверждён, депозит 1 000 ₽.",
            handsfree = true,
            audioRoute = AudioRoute.ESP32_HANDSFREE,
            agentGreeting = "Здравствуйте! Хочу забронировать столик на двоих на 20:00.",
            durationMs = 42_000,
        )

    val restaurantTranscript: List<CallTranscriptEntry> =
        listOf(
            CallTranscriptEntry("ct_1", "call_out_restaurant", "Агент", SpeakerRole.OTHER, "Здравствуйте! Хочу забронировать столик на двоих на 20:00.", 0, 3_500),
            CallTranscriptEntry("ct_2", "call_out_restaurant", "Администратор", SpeakerRole.CONTACT, "Добрый вечер! На 20:00 есть стол у окна, депозит 1 000 рублей.", 4_000, 8_500),
            CallTranscriptEntry("ct_3", "call_out_restaurant", "Агент", SpeakerRole.OTHER, "Отлично, бронирую. Депозит оплачу по ссылке.", 9_000, 12_000),
            CallTranscriptEntry("ct_4", "call_out_restaurant", "Администратор", SpeakerRole.CONTACT, "Бронь подтверждена, ждём вас в 20:00.", 12_500, 15_500),
        )

    val courierTranscript: List<CallTranscriptEntry> =
        listOf(
            CallTranscriptEntry("ct_c1", "call_in_courier", "Секретарь", SpeakerRole.OTHER, "Здравствуйте! Я ассистент Алексея. Чем могу помочь?", 0, 2_500),
            CallTranscriptEntry("ct_c2", "call_in_courier", "Курьер Игорь", SpeakerRole.CONTACT, "Добрый день, доставка сегодня с 18:00 до 20:00, удобно?", 3_000, 6_500),
            CallTranscriptEntry("ct_c3", "call_in_courier", "Секретарь", SpeakerRole.OTHER, "Да, удобно. Запишу: доставка до 20:00, звоните заранее.", 7_000, 10_500),
            CallTranscriptEntry("ct_c4", "call_in_courier", "Курьер Игорь", SpeakerRole.CONTACT, "Хорошо, буду в 19:30.", 11_000, 13_000),
        )

    val callLog: List<CallLogEntry> =
        listOf(
            CallLogEntry(
                id = "log_1",
                party = restaurantParty,
                direction = CallDirection.OUTGOING,
                mode = CallMode.SIP_VOIP,
                state = CallState.ENDED,
                startedAt = BASE_EPOCH_MS,
                durationMs = 12 * MockFixtures.MINUTE_MS,
                summary = "Столик на 20:00 подтверждён, депозит 1 000 ₽.",
                stickerIds = listOf("stk_101", "stk_102"),
            ),
            CallLogEntry(
                id = "log_2",
                party = courierParty,
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.ENDED,
                startedAt = BASE_EPOCH_MS - 24 * HOUR_MS,
                durationMs = 3 * MockFixtures.MINUTE_MS,
                summary = "Курьер уточнил доставку: сегодня 18:00–20:00.",
                stickerIds = listOf("stk_109"),
                recorded = false,
            ),
            CallLogEntry(
                id = "log_3",
                party = CallParty("Мария, «Пряный»", "+7 (495) 120-20-20"),
                direction = CallDirection.INCOMING,
                mode = CallMode.SIM_SCREENING,
                state = CallState.ENDED,
                startedAt = BASE_EPOCH_MS - 28 * HOUR_MS,
                durationMs = 2 * MockFixtures.MINUTE_MS,
                summary = "Подтверждение брони, секретарь записал суть.",
                recorded = false,
            ),
            CallLogEntry(
                id = "log_4",
                party = CallParty("Марина", "+7 (903) 111-22-33"),
                direction = CallDirection.OUTGOING,
                mode = CallMode.PLUGIN,
                state = CallState.ENDED,
                startedAt = BASE_EPOCH_MS - 30 * HOUR_MS,
                durationMs = 8 * MockFixtures.MINUTE_MS,
                summary = "Обсудили планёрку и макет AI Hub.",
            ),
        )

    val scheduledCalls: List<ScheduledCall> =
        listOf(
            ScheduledCall(
                id = "sch_1",
                contactName = "Клиника «Здоровье»",
                phoneNumber = "+7 (495) 555-01-02",
                goal = "Подтвердить запись к стоматологу на 22 декабря в 11:00",
                scheduledAt = BASE_EPOCH_MS + 24 * HOUR_MS + 2 * HOUR_MS,
                mode = CallMode.SIP_VOIP,
            ),
            ScheduledCall(
                id = "sch_2",
                contactName = "Ресторан «Пряный»",
                phoneNumber = "+7 (495) 120-20-20",
                goal = "Напомнить о брони на 20:00 и уточнить стол у окна",
                scheduledAt = BASE_EPOCH_MS + 10 * HOUR_MS,
                mode = CallMode.SIP_VOIP,
            ),
        )

    val roleState: TelephonyRoleState =
        TelephonyRoleState(
            hasCallScreeningRole = true,
            hasDialerRole = false,
            hasContactsPermission = true,
            hasCallLogPermission = true,
            hasRecordAudioPermission = true,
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
                bufferBytes = 9 * 1024,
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
            clockEpochSec = BASE_EPOCH_MS / 1000 + 4 * 3600,
            tzOffsetMin = 180,
            title = "Сегодня",
            subtitle = "7 записей • 148 мин",
            stickerBadge = 6,
            unreadBadge = 1,
            lastChatText = "Столик на 20:00 в «Пряном» подтверждён.",
        )

    val mcpTools: Map<String, List<McpTool>> =
        mapOf(
            "filesystem" to
                listOf(
                    McpTool(
                        "read_file",
                        "Прочитать файл из разрешённой папки",
                        """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}""",
                    ),
                    McpTool(
                        "list_directory",
                        "Список файлов в папке",
                        """{"type":"object","properties":{"path":{"type":"string"}}}""",
                    ),
                ),
            "web-search" to
                listOf(
                    McpTool(
                        "web_search",
                        "Поиск в вебе",
                        """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
                    ),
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
            ToolDefinition("search_transcripts", "Поиск по транскриптам записей", ToolCategory.MEMORY, PermissionLevel.AUTO_READ, """{"type":"object","properties":{"query":{"type":"string"},"limit":{"type":"integer"}}}"""),
            ToolDefinition("vault_search", "Поиск по заметкам Vault (FTS5 + векторы)", ToolCategory.VAULT, PermissionLevel.AUTO_READ, """{"type":"object","properties":{"query":{"type":"string"}}}"""),
            ToolDefinition("vault_read_note", "Прочитать заметку Vault по пути", ToolCategory.VAULT, PermissionLevel.AUTO_READ, """{"type":"object","properties":{"path":{"type":"string"}},"required":["path"]}"""),
            ToolDefinition("calendar_find_free_slots", "Найти свободные окна в календаре", ToolCategory.CALENDAR, PermissionLevel.ASK, """{"type":"object","properties":{"day":{"type":"string"},"duration_min":{"type":"integer"}}}"""),
            ToolDefinition("calendar_create_event", "Создать событие в календаре", ToolCategory.CALENDAR, PermissionLevel.ASK, """{"type":"object","properties":{"title":{"type":"string"},"start":{"type":"string"}}}"""),
            ToolDefinition("contacts_search", "Поиск контакта", ToolCategory.CONTACTS, PermissionLevel.AUTO_READ, """{"type":"object","properties":{"query":{"type":"string"}}}"""),
            ToolDefinition("tasks_create", "Создать задачу из стикера", ToolCategory.TASKS, PermissionLevel.ASK, """{"type":"object","properties":{"title":{"type":"string"},"due":{"type":"string"}}}"""),
            ToolDefinition("phone_prepare_call", "Подготовить звонок (требует подтверждения)", ToolCategory.TELEPHONY, PermissionLevel.ASK, """{"type":"object","properties":{"contact":{"type":"string"},"goal":{"type":"string"},"at":{"type":"string"}}}"""),
            ToolDefinition("web_search", "Веб-поиск через MCP", ToolCategory.WEB, PermissionLevel.ASK, """{"type":"object","properties":{"query":{"type":"string"}}}"""),
            ToolDefinition("companion_ping", "Найти устройство ESP32-S3", ToolCategory.COMPANION, PermissionLevel.AUTO_READ, """{"type":"object"}"""),
            ToolDefinition("artifact_create", "Создать артефакт (таблица, план, документ)", ToolCategory.ARTIFACTS, PermissionLevel.AUTO, """{"type":"object","properties":{"type":{"type":"string"},"title":{"type":"string"},"markdown":{"type":"string"}}}"""),
        )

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

    val privacySettings: PrivacySettings =
        PrivacySettings(
            airGap = false,
            encryptDatabase = true,
            autoDeleteAudioDays = 30,
            shareDiagnostics = false,
            allowCloudFallback = false,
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

    val networkLog: List<NetworkLogEntry> =
        listOf(
            NetworkLogEntry("nl_1", BASE_EPOCH_MS - 10 * 60_000, "api.openai.com", "POST", "/v1/chat/completions", "OpenAI", 1_200, 4_096, false, "Агент: черновик ответа"),
            NetworkLogEntry("nl_2", BASE_EPOCH_MS - 25 * 60_000, "huggingface.co", "GET", "/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B-int4.litertlm", "Hugging Face", 0, 0, false, "Загрузка модели"),
            NetworkLogEntry("nl_3", BASE_EPOCH_MS - 2 * HOUR_MS, "api.openai.com", "POST", "/v1/embeddings", "OpenAI", 512, 0, true, "Заблокировано Air-Gap"),
            NetworkLogEntry("nl_4", BASE_EPOCH_MS - 3 * HOUR_MS, "192.168.1.10:1234", "GET", "/v1/models", "LM Studio", 0, 880, false, "Каталог локального провайдера"),
        )
}
