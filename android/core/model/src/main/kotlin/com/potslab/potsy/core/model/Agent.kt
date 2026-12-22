package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class ChatRole { USER, ASSISTANT, SYSTEM, TOOL }

@Serializable
enum class AgentSource { LOCAL, CLOUD }

@Serializable
enum class ToolCallStatus { PENDING, RUNNING, SUCCEEDED, FAILED, DENIED, AWAITING_CONFIRMATION }

@Serializable
enum class TurnStatus { RUNNING, AWAITING_CONFIRMATION, DONE, CANCELLED, ERROR }

@Serializable
enum class ArtifactType { COMPARISON_TABLE, PLAN, DOCUMENT, HTML, MARKDOWN, QUOTE_CARD }

@Serializable
data class ChatToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String = "{}",
)

@Serializable
data class ChatMessage(
    val id: String,
    val role: ChatRole,
    val text: String,
    val timestamp: Long,
    val source: AgentSource? = null,
    val turnId: String? = null,
    val isStreaming: Boolean = false,
    /** Идентификатор tool call для сообщения роли TOOL (OpenAI `tool_call_id`). */
    val toolCallId: String? = null,
    /** Запрошенные моделью вызовы инструментов в сообщении ASSISTANT. */
    val toolCalls: List<ChatToolCall> = emptyList(),
)

@Serializable
data class ToolCall(
    val id: String,
    val name: String,
    val argumentsJson: String = "{}",
    val status: ToolCallStatus = ToolCallStatus.PENDING,
    val resultJson: String? = null,
    val startedAt: Long = 0,
    val durationMs: Long? = null,
    val requiresConfirmation: Boolean = false,
)

@Serializable
data class ToolTrace(
    val id: String,
    val turnId: String,
    val name: String,
    val summary: String,
    val status: ToolCallStatus,
    val startedAt: Long,
    val durationMs: Long,
    val argumentsJson: String = "{}",
    val resultPreview: String = "",
)

@Serializable
data class AgentTurn(
    val id: String,
    val userText: String,
    val assistantText: String = "",
    val source: AgentSource? = null,
    val traces: List<ToolTrace> = emptyList(),
    val artifacts: List<ArtifactCard> = emptyList(),
    val status: TurnStatus = TurnStatus.RUNNING,
    val startedAt: Long = 0,
)

@Serializable
data class ArtifactCard(
    val id: String,
    val type: ArtifactType,
    val title: String,
    val subtitle: String = "",
    val markdown: String,
    val createdAt: Long = 0,
)

@Serializable
data class ContextChip(
    val id: String,
    val label: String,
    val value: String,
    val kind: String = "context",
)

@Serializable
data class PendingConfirmation(
    val toolCallId: String,
    val toolName: String,
    val description: String,
    val argumentsJson: String,
    val dangerLevel: PermissionLevel = PermissionLevel.ASK,
)

sealed class LlmStreamEvent {
    data class Token(val text: String) : LlmStreamEvent()

    data class ToolCallRequest(
        val id: String,
        val name: String,
        val argumentsJson: String,
    ) : LlmStreamEvent()

    data class Done(
        val fullText: String,
        val source: AgentSource = AgentSource.LOCAL,
        val usageTokens: Int = 0,
    ) : LlmStreamEvent()

    data class Error(val message: String) : LlmStreamEvent()
}

sealed class AgentEvent {
    data class Delta(val turnId: String, val text: String) : AgentEvent()

    data class ToolStarted(
        val turnId: String,
        val traceId: String,
        val name: String,
        val argumentsJson: String,
    ) : AgentEvent()

    data class ToolFinished(
        val turnId: String,
        val traceId: String,
        val name: String,
        val status: ToolCallStatus,
        val durationMs: Long,
        val resultPreview: String,
        val pendingConfirmation: PendingConfirmation? = null,
    ) : AgentEvent()

    data class Artifact(val turnId: String, val card: ArtifactCard) : AgentEvent()

    data class CallPreview(
        val turnId: String,
        val draft: CallDraft,
        val confirmationId: String,
    ) : AgentEvent()

    data class StickerProposal(val turnId: String, val sticker: Sticker) : AgentEvent()

    data class Done(
        val turnId: String,
        val fullText: String,
        val source: AgentSource,
    ) : AgentEvent()

    data class Error(val turnId: String, val message: String) : AgentEvent()
}
