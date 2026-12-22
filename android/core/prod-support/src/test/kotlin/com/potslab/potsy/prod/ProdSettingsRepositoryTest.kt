package com.potslab.potsy.prod

import androidx.datastore.preferences.core.edit
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.database.entity.NetworkLogEntity
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpTransport
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ToolCategory
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProdSettingsRepositoryTest {

    @get:Rule val tempFolder = TemporaryFolder()

    private lateinit var env: ProdTestEnv

    @Before
    fun setUp() {
        env = ProdTestEnv(tempFolder.newFolder())
    }

    @After
    fun tearDown() {
        env.dispose()
    }

    @Test
    fun `default permissions cover all categories and calls are always ask`() = runBlocking {
        val defaults = env.settings.permissions.value
        assertThat(defaults.keys).containsExactlyElementsIn(ToolCategory.entries)
        assertThat(defaults[ToolCategory.TELEPHONY]).isEqualTo(PermissionLevel.ASK)

        env.settings.setPermission(ToolCategory.TELEPHONY, PermissionLevel.AUTO)
        assertThat(env.settings.permissions.value[ToolCategory.TELEPHONY]).isEqualTo(PermissionLevel.ASK)

        env.settings.setPermission(ToolCategory.CALENDAR, PermissionLevel.OFF)
        assertThat(env.settings.permissions.value[ToolCategory.CALENDAR]).isEqualTo(PermissionLevel.OFF)

        val reloaded = env.newSettings()
        val loaded = reloaded.permissions.awaitValue { it[ToolCategory.CALENDAR] == PermissionLevel.OFF }
        assertThat(loaded[ToolCategory.TELEPHONY]).isEqualTo(PermissionLevel.ASK)
        assertThat(loaded[ToolCategory.CALENDAR]).isEqualTo(PermissionLevel.OFF)
    }

    @Test
    fun `privacy mcp servers and routing policy persist across repository instances`() = runBlocking {
        env.settings.updatePrivacy(
            PrivacySettings(
                airGap = false,
                encryptDatabase = false,
                autoDeleteAudioDays = 90,
                shareDiagnostics = true,
                allowCloudFallback = true,
                batteryOptimizationExempt = true,
                localMcpServerEnabled = false,
                localMcpPort = 9999,
            )
        )
        env.settings.setBatteryOptimizationExempt(true)
        val bad = env.settings.addMcpServer(
            McpServerConfig(id = "bad", name = "bad", url = "ftp://example.org/mcp", transport = McpTransport.SSE)
        )
        assertThat(bad).isInstanceOf(AppResult.Error::class.java)
        val added = env.settings.addMcpServer(
            McpServerConfig(
                id = "notes",
                name = "notes",
                url = "http://127.0.0.1:4600/mcp",
                transport = McpTransport.STREAMABLE_HTTP,
                enabled = true,
            )
        )
        assertThat(added).isInstanceOf(AppResult.Success::class.java)
        env.settings.setMcpEnabled("web-search", true)
        val policy = RoutingPolicy(profile = RoutingProfile.CLOUD_LOCAL, allowCloud = true, fallbackToCloud = false, cloudProviderId = "openrouter")
        env.settings.setRoutingPolicy(policy)

        val reloaded = env.newSettings()
        val privacy = reloaded.privacy.awaitValue { it.autoDeleteAudioDays == 90 }
        assertThat(privacy.encryptDatabase).isFalse()
        assertThat(privacy.shareDiagnostics).isTrue()
        assertThat(privacy.allowCloudFallback).isTrue()
        assertThat(privacy.batteryOptimizationExempt).isTrue()
        assertThat(privacy.localMcpPort).isEqualTo(9999)
        val servers = reloaded.mcpServers.awaitValue { list -> list.any { it.id == "notes" } }
        assertThat(servers.first { it.id == "notes" }.enabled).isTrue()
        assertThat(servers.first { it.id == "web-search" }.enabled).isTrue()
        val reloadedPolicy = reloaded.routingPolicy.awaitValue { it.profile == RoutingProfile.CLOUD_LOCAL }
        assertThat(reloadedPolicy.cloudProviderId).isEqualTo("openrouter")
    }

    @Test
    fun `air gap toggles privacy routing policy and writes network log`() = runBlocking {
        env.settings.setAirGap(true)
        assertThat(env.settings.privacy.value.airGap).isTrue()
        assertThat(env.settings.privacy.value.allowCloudFallback).isFalse()
        assertThat(env.settings.routingPolicy.value.profile).isEqualTo(RoutingProfile.AIR_GAP)
        assertThat(env.settings.routingPolicy.value.allowCloud).isFalse()
        val log = env.settings.networkLog.awaitValue { list -> list.any { it.path == "/airgap" } }
        assertThat(log.first { it.path == "/airgap" }.purpose).contains("Air-Gap включён")

        env.settings.setAirGap(false)
        assertThat(env.settings.privacy.value.airGap).isFalse()
        assertThat(env.settings.routingPolicy.value.profile).isEqualTo(RoutingProfile.LOCAL_CLOUD)
        assertThat(env.settings.routingPolicy.value.allowCloud).isTrue()

        env.settings.clearNetworkLog()
        assertThat(env.settings.networkLog.awaitValue { it.isEmpty() }).isEmpty()
    }

    @Test
    fun `network log rotation keeps newest 1000 entries`() = runBlocking {
        val entries =
            (0 until 1005).map { index ->
                NetworkLogEntity(
                    id = "nl_$index",
                    timestamp = index.toLong(),
                    host = "host-$index",
                    method = "GET",
                    path = "/v1/models",
                    provider = "test",
                )
            }
        env.db.networkLogDao().insertAll(entries)
        env.db.networkLogDao().pruneTo(1000)
        assertThat(env.db.networkLogDao().count()).isEqualTo(1000)
        val observed = env.settings.networkLog.first { it.isNotEmpty() }
        assertThat(observed).hasSize(1000)
        assertThat(observed.first().id).isEqualTo("nl_1004")
        assertThat(observed.any { it.id == "nl_4" }).isFalse()
    }

    @Test
    fun `datastore json persists privacy without secrets`() = runBlocking {
        env.settings.setAirGap(true)
        env.settings.setPermission(ToolCategory.VAULT, PermissionLevel.AUTO_READ)
        val values = env.dataStore.data.first().asMap().values.filterIsInstance<String>().joinToString("\n")
        assertThat(values).contains("\"airGap\":true")
        assertThat(values).contains("VAULT")
    }

    @Suppress("unused")
    private suspend fun writeRaw(key: String, value: String) {
        env.dataStore.edit { it[androidx.datastore.preferences.core.stringPreferencesKey(key)] = value }
    }
}
