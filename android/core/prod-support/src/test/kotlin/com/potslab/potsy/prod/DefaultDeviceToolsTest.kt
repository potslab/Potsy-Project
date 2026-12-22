package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.ToolCategory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Before
import org.junit.Test

class DefaultDeviceToolsTest {

    private val clock = FixedClockProvider(1_000_000L)
    private val dispatchers = UnconfinedDispatchers()
    private lateinit var vault: ProdVaultRepository
    private lateinit var stickers: ProdStickerRepository
    private lateinit var telephony: FakeTelephonyGateway
    private lateinit var companion: ProdCompanionRepository
    private lateinit var settings: FakeSettingsRepository
    private lateinit var tools: DefaultDeviceTools

    @Before
    fun setUp() {
        vault = ProdVaultRepository(clock)
        stickers = ProdStickerRepository(clock)
        telephony = FakeTelephonyGateway()
        companion = ProdCompanionRepository(ProdCompanionBleClient(clock), clock)
        settings = FakeSettingsRepository()
        tools = DefaultDeviceTools(vault, stickers, telephony, companion, settings, clock)
    }

    @Test
    fun `definitions cover prototype tools with valid json schemas and permissions`() {
        val definitions = tools.definitions()
        assertThat(definitions.map { it.name }).containsAtLeast(
            "vault_search",
            "vault_read_note",
            "vault_write_note",
            "tasks_create",
            "phone_prepare_call",
            "contacts_search",
            "calendar_find_free_slots",
            "companion_status",
            "artifact_create",
            "now",
            "web_search",
        )
        definitions.forEach { definition ->
            val parsed = runCatching { Json.parseToJsonElement(definition.parametersJsonSchema).jsonObject }.getOrNull()
            assertThat(parsed).isNotNull()
            assertThat(parsed!!["type"]?.jsonPrimitive?.content).isEqualTo("object")
        }
        val phone = definitions.single { it.name == "phone_prepare_call" }
        assertThat(phone.category).isEqualTo(ToolCategory.TELEPHONY)
        assertThat(phone.permission).isEqualTo(PermissionLevel.ASK)
        val tasks = definitions.single { it.name == "tasks_create" }
        assertThat(tasks.category).isEqualTo(ToolCategory.TASKS)
        assertThat(tasks.permission).isEqualTo(PermissionLevel.ASK)
        val web = definitions.single { it.name == "web_search" }
        assertThat(web.category).isEqualTo(ToolCategory.WEB)
        assertThat(web.permission).isEqualTo(PermissionLevel.ASK)
    }

    @Test
    fun `now returns date time from clock`() = runBlocking {
        val result = tools.execute("now", emptyMap())
        assertThat(result.ok).isTrue()
        val json = Json.parseToJsonElement(result.outputJson).jsonObject
        assertThat(json["epochMs"]?.jsonPrimitive?.content).isEqualTo("1000000")
        assertThat(json["date"]?.jsonPrimitive?.content).isNotEmpty()
        assertThat(json["iso"]?.jsonPrimitive?.content).isNotEmpty()
    }

    @Test
    fun `vault search and read work on prototype vault`() = runBlocking {
        val search = tools.execute("vault_search", mapOf("query" to "столик"))
        assertThat(search.ok).isTrue()
        val hits = Json.parseToJsonElement(search.outputJson).jsonObject["hits"]!!.let { it as kotlinx.serialization.json.JsonArray }
        assertThat(hits).isNotEmpty()

        val path = "Daily/2026-12-21.md"
        val read = tools.execute("vault_read_note", mapOf("path" to path))
        assertThat(read.ok).isTrue()
        assertThat(Json.parseToJsonElement(read.outputJson).jsonObject["content"]?.jsonPrimitive?.content).isNotEmpty()
    }

    @Test
    fun `vault search and read validate arguments`() = runBlocking {
        val missing = tools.execute("vault_search", emptyMap())
        assertThat(missing.ok).isFalse()
        assertThat(missing.outputJson).contains("invalid_arguments")
        val badMode = tools.execute("vault_search", mapOf("query" to "x", "mode" to "bogus"))
        assertThat(badMode.ok).isFalse()
        val badLimit = tools.execute("vault_search", mapOf("query" to "x", "limit" to "99"))
        assertThat(badLimit.ok).isFalse()
        val missingNote = tools.execute("vault_read_note", mapOf("path" to "missing.md"))
        assertThat(missingNote.ok).isFalse()
        assertThat(missingNote.outputJson).contains("not_found")
    }

    @Test
    fun `tasks_create creates pending task sticker and note`() = runBlocking {
        val result =
            tools.execute(
                "tasks_create",
                mapOf(
                    "title" to "Проверить почту",
                    "due" to "2026-12-23T10:00:00+03:00",
                    "priority" to "high",
                ),
            )
        assertThat(result.ok).isTrue()
        val json = Json.parseToJsonElement(result.outputJson).jsonObject
        val stickerId = json["stickerId"]!!.jsonPrimitive.content
        val created = stickers.stickers.value.single { it.id == stickerId }
        assertThat(created.type).isEqualTo(StickerType.TASK)
        assertThat(created.status.name).isEqualTo("PENDING")
        assertThat(created.task?.priority).isEqualTo("high")
        assertThat(created.task?.dueAt).isNotNull()
        assertThat(vault.read("Tasks/Проверить почту.md")).isInstanceOf(
            com.potslab.potsy.core.common.AppResult.Success::class.java,
        )
    }

    @Test
    fun `tasks_create validates title due priority`() = runBlocking {
        assertThat(tools.execute("tasks_create", emptyMap()).ok).isFalse()
        assertThat(tools.execute("tasks_create", mapOf("title" to " ")).ok).isFalse()
        assertThat(tools.execute("tasks_create", mapOf("title" to "Задача", "due" to "завтра")).ok).isFalse()
        assertThat(tools.execute("tasks_create", mapOf("title" to "Задача", "priority" to "urgent")).ok).isFalse()
    }

    @Test
    fun `phone_prepare_call validates and returns pending confirmation preview`() = runBlocking {
        val ok =
            tools.execute(
                "phone_prepare_call",
                mapOf(
                    "contact" to "Ресторан",
                    "phone" to "+7 (495) 120-20-20",
                    "goal" to "Забронировать столик",
                    "maxDurationSec" to "180",
                ),
            )
        assertThat(ok.ok).isTrue()
        assertThat(ok.pendingConfirmation).isTrue()
        val json = Json.parseToJsonElement(ok.outputJson).jsonObject
        assertThat(json["contactName"]?.jsonPrimitive?.content).isEqualTo("Ресторан")
        assertThat(json["phoneNumber"]?.jsonPrimitive?.content).isEqualTo("+7 (495) 120-20-20")
        assertThat(json["maxDurationSec"]?.jsonPrimitive?.content).isEqualTo("180")

        assertThat(tools.execute("phone_prepare_call", mapOf("contact" to "X")).ok).isFalse()
        assertThat(tools.execute("phone_prepare_call", mapOf("goal" to "Цель")).ok).isFalse()
        assertThat(tools.execute("phone_prepare_call", mapOf("goal" to "Цель", "phone" to "abc")).ok).isFalse()
        assertThat(tools.execute("phone_prepare_call", mapOf("goal" to "Цель", "contact" to "X", "maxDurationSec" to "1")).ok).isFalse()
        // номер как `number` — допустимый синоним phone
        assertThat(tools.execute("phone_prepare_call", mapOf("goal" to "Цель", "number" to "+7 999 000-00-00")).ok).isTrue()
    }

    @Test
    fun `contacts_search queries telephony contacts`() = runBlocking {
        telephony.contactsList =
            listOf(
                com.potslab.potsy.core.model.Contact(id = "c1", name = "Анна", phoneNumber = "+7 900 111-22-33"),
                com.potslab.potsy.core.model.Contact(id = "c2", name = "Борис", phoneNumber = "+7 900 444-55-66"),
            )
        val result = tools.execute("contacts_search", mapOf("query" to "Анн"))
        assertThat(result.ok).isTrue()
        assertThat(result.outputJson).contains("Анна")
        assertThat(result.outputJson).doesNotContain("Борис")
        assertThat(tools.execute("contacts_search", emptyMap()).ok).isFalse()
    }

    @Test
    fun `calendar free slots returns slots and validates window`() = runBlocking {
        val result =
            tools.execute(
                "calendar_find_free_slots",
                mapOf("day" to "2026-12-23", "duration_min" to "60", "earliest" to "09:00", "latest" to "12:00"),
            )
        assertThat(result.ok).isTrue()
        val slots = Json.parseToJsonElement(result.outputJson).jsonObject["slots"] as kotlinx.serialization.json.JsonArray
        assertThat(slots.map { it.jsonPrimitive.content }).containsExactly("09:00-10:00", "10:00-11:00", "11:00-12:00").inOrder()

        assertThat(tools.execute("calendar_find_free_slots", mapOf("day" to "23.12.2026")).ok).isFalse()
        assertThat(tools.execute("calendar_find_free_slots", mapOf("day" to "2026-12-23", "earliest" to "12:00", "latest" to "09:00")).ok).isFalse()
        assertThat(tools.execute("calendar_find_free_slots", mapOf("day" to "2026-12-23", "duration_min" to "5")).ok).isFalse()
    }

    @Test
    fun `companion status reports link battery and device`() = runBlocking {
        val result = tools.execute("companion_status", emptyMap())
        assertThat(result.ok).isTrue()
        val json = Json.parseToJsonElement(result.outputJson).jsonObject
        // Prod BLE без запущенного GATT-сервера/привязки: устройство не связано.
        assertThat(json["linked"]?.jsonPrimitive?.content).isEqualTo("false")
        assertThat(json["device"]).isNull()
        assertThat(json["battery"]?.jsonPrimitive?.content).isEqualTo("100")
        val ping = tools.execute("companion_ping", emptyMap())
        assertThat(ping.ok).isTrue()
    }

    @Test
    fun `artifact_create validates type title markdown`() = runBlocking {
        val result =
            tools.execute(
                "artifact_create",
                mapOf("type" to "PLAN", "title" to "План поездки", "subtitle" to "3 дня", "markdown" to "## План\n1. Дом"),
            )
        assertThat(result.ok).isTrue()
        val json = Json.parseToJsonElement(result.outputJson).jsonObject
        assertThat(json["type"]?.jsonPrimitive?.content).isEqualTo("PLAN")
        assertThat(json["artifactId"]?.jsonPrimitive?.content).isNotEmpty()
        assertThat(tools.execute("artifact_create", mapOf("type" to "BAD", "title" to "X", "markdown" to "Y")).ok).isFalse()
        assertThat(tools.execute("artifact_create", mapOf("type" to "PLAN", "title" to "", "markdown" to "Y")).ok).isFalse()
        assertThat(tools.execute("artifact_create", mapOf("type" to "PLAN", "title" to "X", "markdown" to " ")).ok).isFalse()
    }

    @Test
    fun `web_search is blocked in air gap and unavailable otherwise`() = runBlocking {
        val allowed = tools.execute("web_search", mapOf("query" to "погода"))
        assertThat(allowed.ok).isFalse()
        assertThat(allowed.outputJson).contains("tool_unavailable")

        settings.setAirGap(true)
        val blocked = tools.execute("web_search", mapOf("query" to "погода"))
        assertThat(blocked.ok).isFalse()
        assertThat(blocked.outputJson).contains("blocked_by_air_gap")
        assertThat(blocked.summary).contains("Air-Gap")
    }

    @Test
    fun `unavailable and unknown tools return explicit failure without throwing`() = runBlocking {
        val transcripts = tools.execute("search_transcripts", mapOf("query" to "тест"))
        assertThat(transcripts.ok).isFalse()
        assertThat(transcripts.outputJson).contains("tool_unavailable")
        val unknown = tools.execute("does_not_exist", emptyMap())
        assertThat(unknown.ok).isFalse()
        assertThat(unknown.outputJson).contains("unknown_tool")
    }
}
