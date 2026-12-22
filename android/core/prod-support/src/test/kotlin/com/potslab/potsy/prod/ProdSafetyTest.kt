package com.potslab.potsy.prod

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.model.AgentEvent
import com.potslab.potsy.core.model.CaptureEvent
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

        val tools = ProdDeviceTools()
        assertThat(tools.definitions()).isNotEmpty()
        assertThat(tools.execute("vault_search", emptyMap()).ok).isFalse()

        val audio = ProdAudioPipelineService(dispatchers)
        assertThat(audio.state.value.running).isFalse()
        audio.startCapture(RecordingSource.PHONE)
        val event = audio.events.first()
        assertThat(event).isInstanceOf(CaptureEvent.Error::class.java)

        val ble = ProdCompanionBleClient(clock)
        val companion = ProdCompanionRepository(ble, clock)
        assertThat(companion.linkState.value).isNotNull()
        assertThat(companion.device.value?.name).isEqualTo("Potsy Cube")
        assertThat(companion.preview.value.batteryPct).isEqualTo(74)
        assertThat(companion.buttonProfile.value).isNotNull()
        assertThat(companion.requestOtaInfo()).isInstanceOf(AppResult.Success::class.java)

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
        val orchestrator =
            ProdAgentOrchestrator(
                object : AiHubRepository {
                    override val routingProfile = kotlinx.coroutines.flow.MutableStateFlow(RoutingProfile.HYBRID)
                    override val providers = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.potslab.potsy.core.model.OpenAiProvider>())
                    override val liteRtCatalog = kotlinx.coroutines.flow.MutableStateFlow(emptyList<LiteRtModelInfo>())
                    override val gigaAmCatalog = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.potslab.potsy.core.model.GigaAmVariant>())
                    override val piperCatalog = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.potslab.potsy.core.model.PiperVoice>())
                    override val downloads = kotlinx.coroutines.flow.MutableStateFlow(emptyMap<String, com.potslab.potsy.core.model.ModelDownloadState>())
                    override val installed = kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.potslab.potsy.core.model.InstalledModel>())
                    override val benchmark = kotlinx.coroutines.flow.MutableStateFlow<com.potslab.potsy.core.model.BenchmarkResult?>(null)
                    override val sttSettings = kotlinx.coroutines.flow.MutableStateFlow(com.potslab.potsy.core.model.SttSettings())
                    override val ttsSettings = kotlinx.coroutines.flow.MutableStateFlow(com.potslab.potsy.core.model.TtsSettings())
                    override val vadSettings = kotlinx.coroutines.flow.MutableStateFlow(com.potslab.potsy.core.model.VadSettings())
                    override val mainLlmConfig = kotlinx.coroutines.flow.MutableStateFlow(com.potslab.potsy.core.model.LlmProviderConfig())
                    override val backgroundLlmConfig = kotlinx.coroutines.flow.MutableStateFlow(com.potslab.potsy.core.model.LlmProviderConfig())
                    override val embeddingModel = kotlinx.coroutines.flow.MutableStateFlow("")
                    override val catalogQuery = kotlinx.coroutines.flow.MutableStateFlow("")

                    override suspend fun setRoutingProfile(profile: RoutingProfile) = Unit
                    override suspend fun addProvider(provider: com.potslab.potsy.core.model.OpenAiProvider) = AppResult.Success(Unit)
                    override suspend fun updateProvider(provider: com.potslab.potsy.core.model.OpenAiProvider) = AppResult.Success(Unit)
                    override suspend fun removeProvider(id: String) = Unit
                    override suspend fun testProvider(id: String) = com.potslab.potsy.core.model.ProviderTestResult(false, 0, "")
                    override fun openAiModels(provider: com.potslab.potsy.core.model.OpenAiProvider) = kotlinx.coroutines.flow.flowOf(emptyList<String>())
                    override suspend fun selectMainModel(providerId: String, model: String) = Unit
                    override suspend fun selectBackgroundModel(providerId: String, model: String) = Unit
                    override suspend fun startDownload(model: Any) = Unit
                    override suspend fun pauseDownload(modelId: String) = Unit
                    override suspend fun resumeDownload(model: Any) = Unit
                    override suspend fun deleteModel(modelId: String) = Unit
                    override suspend fun runBenchmark(modelId: String) = com.potslab.potsy.core.model.BenchmarkResult(modelId, 0, 0f, 0, "none")
                    override suspend fun updateSttSettings(settings: com.potslab.potsy.core.model.SttSettings) = Unit
                    override suspend fun updateTtsSettings(settings: com.potslab.potsy.core.model.TtsSettings) = Unit
                    override suspend fun updateVadSettings(settings: com.potslab.potsy.core.model.VadSettings) = Unit
                    override suspend fun searchLiteRt(query: String) = Unit
                    override suspend fun filterPiper(lang: String?, quality: String?) = Unit
                    override suspend fun importLocalModel(uri: String, layer: com.potslab.potsy.core.model.ModelLayer) =
                        AppResult.Error("stub")
                    override suspend fun previewVoice(voiceId: String) = Unit
                }
            )
        assertThat(orchestrator.activeProfile()).isEqualTo(RoutingProfile.HYBRID)
        val event = orchestrator.send("привет").first()
        assertThat(event).isInstanceOf(AgentEvent.Error::class.java)
        assertThat((event as AgentEvent.Error).message).contains("E3")
    }
}
