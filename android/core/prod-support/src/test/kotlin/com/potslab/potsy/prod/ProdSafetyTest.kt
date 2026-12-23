package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.CaptureEvent
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.RoutingProfile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test

class ProdSafetyTest {

    private val clock = FixedClockProvider(1_000_000L)
    private val dispatchers = UnconfinedDispatchers()

    @Test
    fun `feature repositories expose demo content and safe errors`() = runBlocking {
        val pulse = ProdPulseRepository(clock, dispatchers)
        assertThat(pulse.feed.value.recordings).isNotEmpty()
        assertThat(pulse.detail("rec_1")).isInstanceOf(AppResult.Success::class.java)
        assertThat(pulse.detail("missing")).isInstanceOf(AppResult.Error::class.java)

        val stickers = ProdStickerRepository(clock)
        assertThat(stickers.stickers.value).isNotEmpty()
        assertThat(stickers.pendingCount.value).isGreaterThan(0)
        assertThat(stickers.accept("missing")).isInstanceOf(AppResult.Error::class.java)

        val vault = ProdVaultRepository(clock)
        assertThat(vault.documents().first()).isNotEmpty()
        assertThat(vault.read("Daily/2026-12-21.md")).isInstanceOf(AppResult.Success::class.java)
        assertThat(vault.read("missing.md")).isInstanceOf(AppResult.Error::class.java)
        assertThat(vault.search("столик")).isNotEmpty()

        val rag = ProdRagEngine()
        assertThat(rag.indexStatus.value.indexing).isFalse()
        assertThat(rag.indexVault()).isEqualTo(0)
        assertThat(rag.hybridSearch("столик", 5)).isEmpty()

        val mcp = ProdMcpClient()
        assertThat(mcp.status.value).isNotEmpty()
        assertThat(mcp.connect(ProdSeed.mcpServers.first())).isInstanceOf(AppResult.Error::class.java)
        assertThat(mcp.callTool(ProdSeed.mcpServers.first(), "read_file")).isInstanceOf(AppResult.Error::class.java)

        val tools =
            DefaultDeviceTools(
                vault = ProdVaultRepository(clock),
                stickers = ProdStickerRepository(clock),
                telephony = FakeTelephonyGateway(),
                companion = ProdCompanionRepository(ProdCompanionBleClient(clock), clock),
                settings = FakeSettingsRepository(),
                clock = clock,
            )
        assertThat(tools.definitions()).isNotEmpty()
        assertThat(tools.execute("vault_search", emptyMap()).ok).isFalse()

        val failingSource =
            object : com.potslab.potsy.prod.audio.PcmSource {
                override fun start(
                    onFrame: (ByteArray) -> Unit,
                    onError: (String) -> Unit,
                ): String? = com.potslab.potsy.prod.audio.AndroidPcmSource.ERROR_NO_PERMISSION

                override fun stop() = Unit

                override fun close() = Unit
            }
        val audio =
            com.potslab.potsy.prod.audio.DefaultAudioPipelineService(
                sourceFactory = { failingSource },
                transcriber = { _, _ -> com.potslab.potsy.prod.audio.CaptureTranscription(emptyList(), recognized = false) },
                sessionStore = { "Transcripts/test.md" },
                audioLevelBus = AudioLevelBus(),
                clock = clock,
                audioDir = java.io.File(System.getProperty("java.io.tmpdir"), "potsy-prod-safety-audio"),
                dispatchers = dispatchers,
            )
        assertThat(audio.state.value.running).isFalse()
        audio.startCapture(RecordingSource.PHONE)
        val event = audio.events.first()
        assertThat(event).isInstanceOf(CaptureEvent.Error::class.java)
        assertThat((event as CaptureEvent.Error).message).contains("микрофон")
        assertThat(audio.state.value.running).isFalse()

        val ble = ProdCompanionBleClient(clock)
        val companion = ProdCompanionRepository(ble, clock)
        assertThat(companion.linkState.value).isEqualTo(CompanionLinkState.OFFLINE)
        assertThat(companion.device.value).isNull()
        assertThat(companion.preview.value.link).isEqualTo(CompanionLinkState.OFFLINE)
        assertThat(companion.buttonProfile.value).isNotNull()
        // Без живого транспорта/привязки запрос OTA — явная ошибка, а не исключение.
        assertThat(companion.requestOtaInfo()).isInstanceOf(AppResult.Error::class.java)

        val catalog = ProdModelCatalogRepository(
            object : com.potslab.potsy.core.contracts.LlmProvider {
                override fun streamChat(
                    messages: List<com.potslab.potsy.core.model.ChatMessage>,
                    tools: List<com.potslab.potsy.core.model.ToolDefinition>,
                    config: com.potslab.potsy.core.model.LlmProviderConfig,
                ) = kotlinx.coroutines.flow.emptyFlow<com.potslab.potsy.core.model.LlmStreamEvent>()

                override suspend fun testConnection(config: com.potslab.potsy.core.model.LlmProviderConfig) =
                    com.potslab.potsy.core.model.ProviderTestResult(false, 0, "stub")

                override suspend fun listModels(config: com.potslab.potsy.core.model.LlmProviderConfig): List<String> =
                    emptyList()
            }
        )
        assertThat(catalog.liteRtCatalog("gemma").first().map { it.id }).containsExactly("gemma3-1b")
        assertThat(catalog.openAiModels("", "").first()).isEmpty()
        assertThat(catalog.installedModels().first()).isEmpty()
        val failed: LiteRtModelInfo = catalog.liteRtCatalog("").first().first()
        assertThat((catalog.downloadLiteRt(failed).first() as com.potslab.potsy.core.model.ModelDownloadState.Failed).message)
            .contains("вне прототипа")
    }

    @Test
    fun `prod orchestrator returns explicit errors instead of throwing`() = runBlocking {
        val llm = FakeLlmProvider().also { it.enqueue(com.potslab.potsy.core.model.LlmStreamEvent.Error("Провайдер не настроен")) }
        val orchestrator =
            DefaultAgentOrchestrator(
                llm = llm,
                tools = FakeDeviceTools(),
                permissions = PermissionResolver(),
                settings = FakeSettingsRepository(),
                agentRepository = FakeAgentRepository(clock),
                telephony = FakeTelephonyGateway(),
                pulseRepository = ProdPulseRepository(clock, dispatchers),
                configStore = FakeConfigStore(),
                clock = clock,
                dispatchers = dispatchers,
            )
        assertThat(orchestrator.activeProfile()).isEqualTo(RoutingProfile.HYBRID)
        val event = orchestrator.send("привет").first()
        assertThat(event).isInstanceOf(AgentEvent.Error::class.java)
        assertThat((event as AgentEvent.Error).message).contains("Провайдер не настроен")
    }
}
