package com.potslab.potsy.core.mock.agent

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.McpClient
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTool
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Демо-MCP-клиент: 2 сервера (filesystem, web-search) с инструментами. */
class MockMcpClient @Inject constructor(
    private val clock: ClockProvider,
) : McpClient {

    private val _status = MutableStateFlow(SystemFixtures.mcpStatuses)

    override val status: StateFlow<Map<String, McpServerStatus>> = _status.asStateFlow()

    override suspend fun connect(server: McpServerConfig): AppResult<Unit> {
        delay(80)
        val tools = toolsFor(server)
        _status.update {
            it + (server.id to McpServerStatus(server.id, connected = true, toolCount = tools.size, message = "подключён"))
        }
        return AppResult.Success(Unit)
    }

    override suspend fun disconnect(serverId: String) {
        delay(30)
        _status.update {
            val current = it[serverId]
            it + (serverId to McpServerStatus(serverId, connected = false, toolCount = current?.toolCount ?: 0, message = "отключён"))
        }
    }

    override suspend fun listTools(server: McpServerConfig): List<McpTool> {
        delay(40)
        return toolsFor(server)
    }

    override suspend fun callTool(
        server: McpServerConfig,
        tool: String,
        args: Map<String, String>,
    ): AppResult<String> {
        delay(90)
        if (_status.value[server.id]?.connected != true) {
            return AppResult.Error("MCP-сервер «${server.name}» не подключён")
        }
        val toolDef = toolsFor(server).firstOrNull { it.name == tool }
            ?: return AppResult.Error("Инструмент «$tool» не найден на сервере «${server.name}»")
        val argText = args.entries.joinToString(", ") { "${it.key}=${it.value.take(64)}" }
        val output =
            when (tool) {
                "read_file" -> """{"path":"${args["path"].orEmpty()}","content":"# Файл из MCP filesystem (демо)","ok":true}"""
                "list_directory" -> """{"path":"${args["path"].orEmpty()}","entries":["Daily","Meetings","Ideas","Tasks"]}"""
                "web_search" -> """{"query":"${args["query"].orEmpty()}","results":[{"title":"Potsy-Project","url":"https://example.org/potsy"}]}"""
                "fetch_page" -> """{"url":"${args["url"].orEmpty()}","status":200,"title":"Страница (демо)"}"""
                else -> """{"tool":"$tool","args":"${argText.replace("\"", "'")}","ok":true}"""
            }
        return AppResult.Success(output)
    }

    private fun toolsFor(server: McpServerConfig): List<McpTool> =
        server.tools.ifEmpty { SystemFixtures.mcpTools[server.id].orEmpty() }
}

/** Демо-инструменты устройства: 11 инструментов агента с категориями и уровнями доступа. */
class MockDeviceTools @Inject constructor(
    private val clock: ClockProvider,
) : DeviceTools {

    override fun definitions(): List<ToolDefinition> = SystemFixtures.toolDefinitions

    override suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult {
        delay(40)
        val definition = definitions().firstOrNull { it.name == name }
            ?: return ToolExecutionResult(
                ok = false,
                outputJson = """{"error":"unknown_tool","name":"$name"}""",
                summary = "Инструмент «$name» не зарегистрирован",
            )
        val query = args["query"].orEmpty().take(64)
        val path = args["path"].orEmpty().take(64)
        val output =
            when (name) {
                "search_transcripts" ->
                    """{"hits":[{"recordingId":"rec_1","title":"Заказ столика в «Пряном»","text":"Закажи столик на вечер"}],"query":"${query.replace("\"", "")}"}"""
                "vault_search" ->
                    """{"hits":[{"path":"Meetings/2026-12-21-restaurant.md","title":"Заказ столика в Пряном","score":0.91}],"query":"${query.replace("\"", "")}"}"""
                "vault_read_note" ->
                    """{"path":"${path.replace("\"", "")}","title":"Заказ столика в Пряном","content":"Столик на двоих на 20:00 у окна."}"""
                "calendar_find_free_slots" ->
                    """{"day":"${args["day"] ?: "2026-12-21"}","slots":["19:30-22:00"]}"""
                "calendar_create_event" ->
                    """{"created":true,"title":"${(args["title"] ?: "Событие").replace("\"", "")}"}"""
                "contacts_search" ->
                    """{"contacts":[{"name":"Мария, «Пряный»","phone":"+7 (495) 120-20-20"}]}"""
                "tasks_create" ->
                    """{"created":true,"title":"${(args["title"] ?: "Задача").replace("\"", "")}","ts":${clock.nowMillis()}}"""
                "phone_prepare_call" ->
                    """{"pendingConfirmation":true,"contact":"${(args["contact"] ?: "Ресторан «Пряный»").replace("\"", "")}","goal":"${(args["goal"] ?: "Забронировать столик").replace("\"", "")}"}"""
                "web_search" -> """{"query":"${query.replace("\"", "")}","results":2}"""
                "companion_ping" -> """{"device":"Potsy Cube","linked":true,"battery":74}"""
                "artifact_create" -> """{"created":true,"type":"${args["type"] ?: "PLAN"}","title":"${(args["title"] ?: "Артефакт").replace("\"", "")}"}"""
                else -> """{"ok":true}"""
            }
        return ToolExecutionResult(
            ok = true,
            outputJson = output,
            summary = "${definition.name}: выполнено (${definition.category.label})",
            pendingConfirmation = name == "phone_prepare_call",
        )
    }
}
