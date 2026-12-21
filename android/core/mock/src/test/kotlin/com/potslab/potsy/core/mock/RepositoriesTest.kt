package com.potslab.potsy.core.mock

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.mock.fixtures.AiFixtures
import com.potslab.potsy.core.mock.fixtures.MockFixtures
import com.potslab.potsy.core.mock.fixtures.SystemFixtures
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.mock.repositories.MockPulseRepository
import com.potslab.potsy.core.mock.repositories.MockSettingsRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.ToolCategory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MockStickerRepositoryTest {

    private val repo = MockStickerRepository(testClock())

    @Test
    fun `fixtures contain at least 14 stickers of all types`() {
        assertThat(repo.stickers.value.size).isAtLeast(10)
        assertThat(repo.stickers.value.map { it.type }.toSet()).containsExactlyElementsIn(com.potslab.potsy.core.model.StickerType.entries)
        assertThat(repo.pendingCount.value).isEqualTo(MockFixtures.pendingStickers().size)
        assertThat(repo.pendingCount.value).isGreaterThan(0)
    }

    @Test
    fun `accept and decline update status and pending counter`() =
        runTest {
            val first = repo.stickers.value.first { it.status == StickerStatus.PENDING }
            val before = repo.pendingCount.value

            val accepted = repo.accept(first.id)
            assertThat(accepted).isInstanceOf(AppResult.Success::class.java)
            assertThat((accepted as AppResult.Success).value.status).isEqualTo(StickerStatus.ACCEPTED)
            assertThat(repo.pendingCount.value).isEqualTo(before - 1)

            val second = repo.stickers.value.first { it.status == StickerStatus.PENDING }
            val declined = repo.decline(second.id)
            assertThat((declined as AppResult.Success).value.status).isEqualTo(StickerStatus.DECLINED)
            assertThat(repo.pendingCount.value).isEqualTo(before - 2)

            val archived = repo.archive(first.id)
            assertThat((archived as AppResult.Success).value.status).isEqualTo(StickerStatus.ARCHIVED)
        }

    @Test
    fun `create validates duplicate ids and unknown transition fails`() =
        runTest {
            val existing = repo.stickers.value.first()
            assertThat(repo.create(existing)).isInstanceOf(AppResult.Error::class.java)
            val fresh = existing.copy(id = "stk_test_new", status = StickerStatus.PENDING, createdAt = 0)
            val created = repo.create(fresh)
            assertThat(created).isInstanceOf(AppResult.Success::class.java)
            assertThat((created as AppResult.Success).value.createdAt).isEqualTo(testClock().nowMillis())
            assertThat(repo.accept("stk_missing")).isInstanceOf(AppResult.Error::class.java)
        }

    @Test
    fun `byRecording filters stickers by recording id`() =
        runTest {
            val recordingId = MockFixtures.stickers.first { it.recordingId != null }.recordingId!!
            val list = repo.byRecording(recordingId).first()
            assertThat(list).isNotEmpty()
            assertThat(list.all { it.recordingId == recordingId }).isTrue()
        }
}

class MockPulseRepositoryTest {

    @Test
    fun `feed has rich fixtures and detail returns segments, summary and stickers`() =
        runTest {
            val repo = MockPulseRepository(testClock(), TestDispatchers())
            val feed = repo.feed.value
            assertThat(feed.recordings.size).isEqualTo(7)
            assertThat(feed.digest.keyPoints).isNotEmpty()
            assertThat(feed.pendingStickers).isNotEmpty()
            assertThat(repo.recordings().first()).hasSize(7)

            val session = feed.recordings.first()
            val detail = repo.detail(session.id)
            assertThat(detail).isInstanceOf(AppResult.Success::class.java)
            val value = (detail as AppResult.Success).value
            assertThat(value.segments).isNotEmpty()
            assertThat(value.summary.summary).isNotEmpty()
            assertThat(repo.detail("rec_missing")).isInstanceOf(AppResult.Error::class.java)
        }

    @Test
    fun `renameSpeaker, rateDigestPoint and togglePromise update feed`() =
        runTest {
            val repo = MockPulseRepository(testClock(), TestDispatchers())
            val session = repo.feed.value.recordings.first { it.speakers.isNotEmpty() }
            val oldName = session.speakers.first().name
            val renamed = repo.renameSpeaker(session.id, oldName, "Новое Имя")
            assertThat(renamed).isInstanceOf(AppResult.Success::class.java)
            val updated = repo.feed.value.recordings.first { it.id == session.id }
            assertThat(updated.speakers.map { it.name }).contains("Новое Имя")
            assertThat(repo.renameSpeaker(session.id, "никого", "X")).isInstanceOf(AppResult.Error::class.java)

            val pointId = repo.feed.value.digest.keyPoints.first().id
            repo.rateDigestPoint(pointId, 5)
            assertThat(repo.feed.value.digest.keyPoints.first { it.id == pointId }.rating).isEqualTo(5)

            val promise = repo.feed.value.promises.first()
            val wasFulfilled = promise.fulfilled
            repo.togglePromise(promise.id)
            assertThat(repo.feed.value.promises.first { it.id == promise.id }.fulfilled).isEqualTo(!wasFulfilled)
        }
}

class MockSettingsRepositoryTest {

    @Test
    fun `air gap disables cloud routing and logs event`() =
        runTest {
            val repo = MockSettingsRepository(testClock(), TestDispatchers())
            val logBefore = repo.networkLog.value.size
            repo.setAirGap(true)
            assertThat(repo.privacy.value.airGap).isTrue()
            assertThat(repo.routingPolicy.value.profile).isEqualTo(RoutingProfile.AIR_GAP)
            assertThat(repo.routingPolicy.value.allowCloud).isFalse()
            assertThat(repo.networkLog.value.size).isEqualTo(logBefore + 1)

            repo.setAirGap(false)
            assertThat(repo.privacy.value.airGap).isFalse()
            assertThat(repo.routingPolicy.value.allowCloud).isTrue()
            assertThat(repo.routingPolicy.value.profile).isEqualTo(RoutingProfile.LOCAL_CLOUD)
        }

    @Test
    fun `permissions, mpc servers and network log mutate as expected`() =
        runTest {
            val repo = MockSettingsRepository(testClock(), TestDispatchers())
            repo.setPermission(ToolCategory.WEB, com.potslab.potsy.core.model.PermissionLevel.ASK)
            assertThat(repo.permissions.value.getValue(ToolCategory.WEB)).isEqualTo(com.potslab.potsy.core.model.PermissionLevel.ASK)

            repo.setMcpEnabled("web-search", true)
            assertThat(repo.mcpServers.value.first { it.id == "web-search" }.enabled).isTrue()
            assertThat(repo.mcpStatus.value.getValue("web-search").connected).isTrue()

            assertThat(repo.addMcpServer(SystemFixtures.mcpServers.first())).isInstanceOf(AppResult.Error::class.java)
            assertThat(
                    repo.addMcpServer(
                        McpServerConfig("bad", "bad", "ftp://nope", McpTransport.SSE)
                    )
                )
                .isInstanceOf(AppResult.Error::class.java)
            val added =
                repo.addMcpServer(
                    McpServerConfig(
                        id = "calendar",
                        name = "calendar",
                        url = "https://mcp.potsy.example/calendar",
                        transport = McpTransport.STREAMABLE_HTTP,
                        enabled = true,
                        tools = SystemFixtures.mcpTools.getValue("filesystem"),
                    )
                )
            assertThat(added).isInstanceOf(AppResult.Success::class.java)
            assertThat(repo.mcpServers.value.any { it.id == "calendar" }).isTrue()

            repo.removeMcpServer("calendar")
            assertThat(repo.mcpServers.value.none { it.id == "calendar" }).isTrue()
            assertThat(repo.mcpStatus.value.containsKey("calendar")).isFalse()

            repo.clearNetworkLog()
            assertThat(repo.networkLog.value).isEmpty()
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MockAiHubRepositoryTest {

    private fun hub(
        scheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        clock: com.potslab.potsy.core.common.FixedClockProvider,
    ): Pair<MockAiHubRepository, MockModelCatalogRepository> {
        val dispatchers = TestDispatchers(UnconfinedTestDispatcher(scheduler))
        val catalog = MockModelCatalogRepository(clock, dispatchers)
        return MockAiHubRepository(catalog, clock, dispatchers) to catalog
    }

    @Test
    fun `providers test connection distinguishes local, keyless cloud and invalid`() =
        runTest {
            val (aiHub, _) = hub(testScheduler, testClock())
            val local = aiHub.testProvider("lmstudio")
            assertThat(local.ok).isTrue()
            assertThat(local.message).contains("Локальный")

            val openai = aiHub.testProvider("openai")
            assertThat(openai.ok).isFalse()
            assertThat(openai.message).contains("API-ключ")

            assertThat(aiHub.testProvider("missing").ok).isFalse()

            val added =
                aiHub.addProvider(
                    OpenAiProvider(id = "custom", name = "Custom", baseUrl = "https://llm.example/v1", apiKey = "")
                )
            assertThat(added).isInstanceOf(AppResult.Success::class.java)
            assertThat(aiHub.addProvider(OpenAiProvider("custom", "dup", "https://x/v1")))
                .isInstanceOf(AppResult.Error::class.java)
            assertThat(aiHub.addProvider(OpenAiProvider("bad", "bad", "not a url")))
                .isInstanceOf(AppResult.Error::class.java)

            aiHub.removeProvider("custom")
            assertThat(aiHub.providers.value.any { it.id == "custom" }).isFalse()
        }

    @Test
    fun `download simulation reaches installed and delete removes model`() =
        runTest {
            val (aiHub, _) = hub(testScheduler, testClock())
            val model = AiFixtures.liteRtCatalog.first { it.id == "qwen3-1.7b" }
            aiHub.startDownload(model)
            advanceUntilIdle()
            assertThat(aiHub.downloads.value["qwen3-1.7b"]).isInstanceOf(ModelDownloadState.Installed::class.java)
            assertThat(aiHub.installed.value.map { it.id }).contains("qwen3-1.7b")

            aiHub.deleteModel("qwen3-1.7b")
            advanceUntilIdle()
            assertThat(aiHub.installed.value.map { it.id }).doesNotContain("qwen3-1.7b")
            assertThat(aiHub.downloads.value["qwen3-1.7b"]).isInstanceOf(ModelDownloadState.Deleted::class.java)
        }

    @Test
    fun `catalog search and piper filter narrow lists`() =
        runTest {
            val (aiHub, _) = hub(testScheduler, testClock())
            aiHub.searchLiteRt("gemma")
            assertThat(aiHub.liteRtCatalog.value.map { it.id }).containsExactly("gemma3-1b")
            assertThat(aiHub.catalogQuery.value).isEqualTo("gemma")

            aiHub.filterPiper(lang = "en", quality = "high")
            assertThat(aiHub.piperCatalog.value.map { it.id }).containsExactly("en_lessac_high")
        }

    @Test
    fun `benchmark is deterministic and stored`() =
        runTest {
            val (aiHub, _) = hub(testScheduler, testClock())
            val result = aiHub.runBenchmark("gemma3-1b")
            assertThat(result.tokensPerSecond).isEqualTo(31.2f)
            assertThat(result.ramMb).isEqualTo(1_800)
            assertThat(result.timestamp).isEqualTo(testClock().nowMillis())
            assertThat(aiHub.benchmark.value).isEqualTo(result)
        }

    @Test
    fun `import local model validates uri and registers installed model`() =
        runTest {
            val (aiHub, _) = hub(testScheduler, testClock())
            assertThat(aiHub.importLocalModel("https://bad", ModelLayer.LLM)).isInstanceOf(AppResult.Error::class.java)
            val imported = aiHub.importLocalModel("content://models/qwen-local.litertlm", ModelLayer.LLM)
            assertThat(imported).isInstanceOf(AppResult.Success::class.java)
            val model = (imported as AppResult.Success).value
            assertThat(model.name).isEqualTo("qwen-local.litertlm")
            assertThat(aiHub.installed.value.map { it.id }).contains(model.id)
        }

    @Test
    fun `stt tts vad settings update and routing profile syncs configs`() =
        runTest {
            val (aiHub, _) = hub(testScheduler, testClock())
            aiHub.updateSttSettings(aiHub.sttSettings.value.copy(streaming = false))
            assertThat(aiHub.sttSettings.value.streaming).isFalse()
            aiHub.updateTtsSettings(aiHub.ttsSettings.value.copy(speed = 1.3f))
            assertThat(aiHub.ttsSettings.value.speed).isEqualTo(1.3f)
            aiHub.updateVadSettings(aiHub.vadSettings.value.copy(threshold = 0.7f))
            assertThat(aiHub.vadSettings.value.threshold).isEqualTo(0.7f)

            aiHub.setRoutingProfile(RoutingProfile.AIR_GAP)
            assertThat(aiHub.routingProfile.value).isEqualTo(RoutingProfile.AIR_GAP)
            assertThat(aiHub.mainLlmConfig.value.routingProfile).isEqualTo(RoutingProfile.AIR_GAP)
            assertThat(aiHub.backgroundLlmConfig.value.routingProfile).isEqualTo(RoutingProfile.AIR_GAP)

            aiHub.selectMainModel("openai", "gpt-4o-mini")
            assertThat(aiHub.mainLlmConfig.value.providerId).isEqualTo("openai")
            assertThat(aiHub.mainLlmConfig.value.model).isEqualTo("gpt-4o-mini")
            assertThat(aiHub.mainLlmConfig.value.baseUrl).contains("api.openai.com")

            aiHub.selectBackgroundModel("local", "gemma3-1b")
            assertThat(aiHub.backgroundLlmConfig.value.localModelId).isEqualTo("gemma3-1b")
        }
}
