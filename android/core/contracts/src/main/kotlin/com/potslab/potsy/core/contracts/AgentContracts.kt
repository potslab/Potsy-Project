package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.ContextChip
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.McpTool
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ToolDefinition
import com.potslab.potsy.core.model.ToolExecutionResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Оркестратор агента: ReAct/Function Calling, подтверждения, артефакты. */
interface AgentOrchestrator {
    fun send(text: String, chips: List<ContextChip> = emptyList()): Flow<AgentEvent>

    fun confirmTool(callId: String): Flow<AgentEvent>

    fun cancelTurn(turnId: String)

    fun askAbout(recordingId: String): Flow<AgentEvent>

    fun activeProfile(): RoutingProfile = RoutingProfile.HYBRID
}

/** MCP-клиент (Streamable HTTP / SSE) для внешних инструментов. */
interface McpClient {
    val status: StateFlow<Map<String, McpServerStatus>>

    suspend fun connect(server: McpServerConfig): AppResult<Unit>

    suspend fun disconnect(serverId: String)

    suspend fun listTools(server: McpServerConfig): List<McpTool>

    suspend fun callTool(
        server: McpServerConfig,
        tool: String,
        args: Map<String, String> = emptyMap(),
    ): AppResult<String>
}

/** Встроенные инструменты агента (Vault, календарь, контакты, задачи, звонки, веб, компаньон, артефакты). */
interface DeviceTools {
    fun definitions(): List<ToolDefinition>

    suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult
}
