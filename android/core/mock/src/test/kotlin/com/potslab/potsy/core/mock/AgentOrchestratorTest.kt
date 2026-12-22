package com.potslab.potsy.core.mock

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.mock.agent.MockAgentOrchestrator
import com.potslab.potsy.core.mock.agent.MockDeviceTools
import com.potslab.potsy.core.mock.agent.MockMcpClient
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.mock.repositories.MockAgentRepository
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.ArtifactType
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.ToolCallStatus
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Test

class AgentOrchestratorTest {

    private val orchestrator = MockAgentOrchestrator(testClock(), MockAgentRepository(testClock()))

    @Test
    fun `call scenario emits tool traces, artifact, call preview, sticker proposal and done`() =
        runTest {
            val events = orchestrator.send("Забронируй столик в ресторане «Пряный» на 20:00").toList()

            val started = events.filterIsInstance<AgentEvent.ToolStarted>()
            assertThat(started.map { it.name })
                .containsExactly(
                    "search_transcripts",
                    "vault_read_note",
                    "calendar_find_free_slots",
                    "phone_prepare_call",
                )
            val finished = events.filterIsInstance<AgentEvent.ToolFinished>()
            assertThat(finished).hasSize(4)
            assertThat(finished.all { it.status == ToolCallStatus.SUCCEEDED }).isTrue()
            val confirmation = finished.last().pendingConfirmation
            assertThat(confirmation).isNotNull()
            assertThat(confirmation!!.toolName).isEqualTo("phone_prepare_call")

            val deltas = events.filterIsInstance<AgentEvent.Delta>()
            assertThat(deltas.size).isGreaterThan(5)
            assertThat(deltas.joinToString("") { it.text }).contains("20:00")

            val artifact = events.filterIsInstance<AgentEvent.Artifact>().single()
            assertThat(artifact.card.type).isEqualTo(ArtifactType.PLAN)

            val preview = events.filterIsInstance<AgentEvent.CallPreview>().single()
            assertThat(preview.draft.contactName).contains("Пряный")
            assertThat(preview.confirmationId).isEqualTo(confirmation.toolCallId)

            val sticker = events.filterIsInstance<AgentEvent.StickerProposal>().single().sticker
            assertThat(sticker.type).isEqualTo(StickerType.CALL_DRAFT)
            assertThat(sticker.status).isEqualTo(StickerStatus.PENDING)

            val done = events.filterIsInstance<AgentEvent.Done>().single()
            assertThat(done.fullText).isEqualTo(deltas.joinToString("") { it.text })
            assertThat(events.last()).isSameInstanceAs(done)
        }

    @Test
    fun `comparison scenario produces comparison table artifact`() =
        runTest {
            val events = orchestrator.send("Сравни локальные модели").toList()
            val artifact = events.filterIsInstance<AgentEvent.Artifact>().single()
            assertThat(artifact.card.type).isEqualTo(ArtifactType.COMPARISON_TABLE)
            assertThat(artifact.card.markdown).contains("Qwen3")
            assertThat(events.filterIsInstance<AgentEvent.ToolFinished>()).hasSize(2)
            assertThat(events.filterIsInstance<AgentEvent.Done>()).hasSize(1)
        }

    @Test
    fun `answer scenario with reminder request proposes task sticker`() =
        runTest {
            val events = orchestrator.send("Напомни купить подарок маме вечером").toList()
            val sticker = events.filterIsInstance<AgentEvent.StickerProposal>().single().sticker
            assertThat(sticker.type).isEqualTo(StickerType.TASK)
            assertThat(sticker.title).contains("Напомнить")
            assertThat(events.filterIsInstance<AgentEvent.Done>()).hasSize(1)
        }

    @Test
    fun `askAbout existing recording emits summary artifact and segments-based text`() =
        runTest {
            val recording = MockFixtures.recordings.first()
            val events = orchestrator.askAbout(recording.id).toList()
            assertThat(events.first()).isInstanceOf(AgentEvent.ToolStarted::class.java)
            assertThat(events.filterIsInstance<AgentEvent.ToolStarted>().first().name).isEqualTo("search_transcripts")
            val artifact = events.filterIsInstance<AgentEvent.Artifact>().single()
            assertThat(artifact.card.title).contains(recording.title)
            val done = events.filterIsInstance<AgentEvent.Done>().single()
            assertThat(done.fullText).contains(recording.summary)
        }

    @Test
    fun `askAbout unknown recording emits error`() =
        runTest {
            val events = orchestrator.askAbout("rec_unknown").toList()
            val error = events.filterIsInstance<AgentEvent.Error>().single()
            assertThat(error.message).contains("rec_unknown")
        }

    @Test
    fun `confirmTool emits single tool trace and completion`() =
        runTest {
            val events = orchestrator.confirmTool("conf_turn_1_call").toList()
            assertThat(events.filterIsInstance<AgentEvent.ToolStarted>().single().name).isEqualTo("phone_confirm_call")
            assertThat(events.filterIsInstance<AgentEvent.ToolFinished>().single().status)
                .isEqualTo(ToolCallStatus.SUCCEEDED)
            assertThat(events.filterIsInstance<AgentEvent.Done>()).hasSize(1)
        }

    @Test
    fun `activeProfile is local cloud in demo`() {
        assertThat(orchestrator.activeProfile().name).isEqualTo("LOCAL_CLOUD")
    }
}

class DeviceToolsTest {

    private val tools = MockDeviceTools(testClock())

    @Test
    fun `definitions cover all documented tool categories`() {
        val defs = tools.definitions()
        assertThat(defs).hasSize(11)
        assertThat(defs.map { it.name }).contains("phone_prepare_call")
        assertThat(defs.first { it.name == "phone_prepare_call" }.permission.label).contains("Спрашивать")
    }

    @Test
    fun `execute returns valid json and marks call preparation as pending confirmation`() =
        runTest {
            val result = tools.execute("phone_prepare_call", mapOf("contact" to "Ресторан «Пряный»", "goal" to "Бронь"))
            assertThat(result.ok).isTrue()
            assertThat(result.pendingConfirmation).isTrue()
            assertThat(result.outputJson).contains("pendingConfirmation")
            val search = tools.execute("vault_search", mapOf("query" to "столик"))
            assertThat(search.ok).isTrue()
            assertThat(search.outputJson).contains("Meetings/2026-12-21-restaurant.md")
        }

    @Test
    fun `unknown tool returns error result`() =
        runTest {
            val result = tools.execute("nope", emptyMap())
            assertThat(result.ok).isFalse()
            assertThat(result.outputJson).contains("unknown_tool")
        }
}

class McpClientTest {

    private val client = MockMcpClient(testClock())
    private val filesystem = SystemFixtures.mcpServers.first { it.id == "filesystem" }
    private val webSearch = SystemFixtures.mcpServers.first { it.id == "web-search" }

    @Test
    fun `status reflects initial servers and connect updates web-search`() =
        runTest {
            assertThat(client.status.value.getValue("filesystem").connected).isTrue()
            assertThat(client.status.value.getValue("web-search").connected).isFalse()

            val result = client.connect(webSearch)
            assertThat(result).isInstanceOf(AppResult.Success::class.java)
            assertThat(client.status.value.getValue("web-search").connected).isTrue()
            assertThat(client.status.value.getValue("web-search").toolCount).isEqualTo(2)
        }

    @Test
    fun `callTool succeeds on connected server and fails on disconnected`() =
        runTest {
            val ok = client.callTool(filesystem, "read_file", mapOf("path" to "Daily/2026-12-21.md"))
            assertThat(ok).isInstanceOf(AppResult.Success::class.java)
            assertThat((ok as AppResult.Success).value).contains("Daily/2026-12-21.md")

            val notConnected = client.callTool(webSearch, "web_search", mapOf("query" to "potsy"))
            assertThat(notConnected).isInstanceOf(AppResult.Error::class.java)

            client.connect(webSearch)
            val afterConnect = client.callTool(webSearch, "web_search", mapOf("query" to "potsy"))
            assertThat(afterConnect).isInstanceOf(AppResult.Success::class.java)
        }

    @Test
    fun `listTools returns tools for server and unknown tool returns error`() =
        runTest {
            assertThat(client.listTools(filesystem).map { it.name }).containsExactly("read_file", "list_directory")
            val unknown = client.callTool(filesystem, "no_such_tool")
            assertThat(unknown).isInstanceOf(AppResult.Error::class.java)
            client.disconnect("filesystem")
            assertThat(client.status.value.getValue("filesystem").connected).isFalse()
        }
}
