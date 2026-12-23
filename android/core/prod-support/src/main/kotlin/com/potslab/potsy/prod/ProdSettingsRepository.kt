package com.potslab.potsy.prod

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.database.dao.NetworkLogDao
import com.potslab.potsy.core.database.entity.NetworkLogEntity
import com.potslab.potsy.core.model.McpServerConfig
import com.potslab.potsy.core.model.McpServerStatus
import com.potslab.potsy.core.model.NetworkLogEntry
import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ToolCategory
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encodeToString

/**
 * Prod-настройки на DataStore Preferences (JSON) + Room `network_log`.
 * Права инструментов хранятся по категориям; инвариант «звонки всегда ASK» применяется при
 * чтении и записи. Air-Gap синхронно обновляет privacy, routingPolicy и журнал.
 */
class ProdSettingsRepository(
    private val dataStore: DataStore<Preferences>,
    private val networkLogDao: NetworkLogDao,
    private val clock: ClockProvider,
    dispatchers: DispatcherProvider = AppDispatchers,
) : SettingsRepository {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val loaded = CompletableDeferred<Unit>()

    private val _permissions = MutableStateFlow(sanitizePermissions(ProdSeed.defaultPermissions))
    private val _privacy = MutableStateFlow(ProdSeed.privacy)
    private val _mcpServers = MutableStateFlow(ProdSeed.mcpServers)
    private val _mcpStatus = MutableStateFlow(ProdSeed.mcpStatuses)
    private val _routingPolicy = MutableStateFlow(ProdSeed.routingPolicy)

    override val permissions: StateFlow<Map<ToolCategory, PermissionLevel>> = _permissions.asStateFlow()

    override val privacy: StateFlow<PrivacySettings> = _privacy.asStateFlow()

    override val mcpServers: StateFlow<List<McpServerConfig>> = _mcpServers.asStateFlow()

    override val mcpStatus: StateFlow<Map<String, McpServerStatus>> = _mcpStatus.asStateFlow()

    override val networkLog: StateFlow<List<NetworkLogEntry>> =
        networkLogDao
            .observeRecent(MAX_NETWORK_LOG)
            .map { entities -> entities.map { it.toModel() } }
            .stateIn(scope, SharingStarted.Eagerly, emptyList())

    override val routingPolicy: StateFlow<RoutingPolicy> = _routingPolicy.asStateFlow()

    init {
        scope.launch {
            try {
                load()
            } finally {
                loaded.complete(Unit)
            }
        }
        scope.launch { runCatching { networkLogDao.pruneTo(MAX_NETWORK_LOG) } }
    }

    private suspend fun ensureLoaded() {
        loaded.await()
    }

    /** Снимок privacy после загрузки DataStore (для AiProviderConfigStore). */
    suspend fun snapshotPrivacy(): PrivacySettings {
        ensureLoaded()
        return _privacy.value
    }

    private suspend fun load() {
        val prefs = dataStore.data.first()
        prefs[KEY_PERMISSIONS]?.let { raw ->
            runCatching { ProdJson.decodeFromString(PERMISSIONS_SERIALIZER, raw) }
                .getOrNull()
                ?.let { _permissions.value = sanitizePermissions(it) }
        }
        prefs[KEY_PRIVACY]?.let { raw ->
            runCatching { ProdJson.decodeFromString(PrivacySettings.serializer(), raw) }
                .getOrNull()
                ?.let { _privacy.value = it }
        }
        prefs[KEY_ROUTING]?.let { raw ->
            runCatching { ProdJson.decodeFromString(RoutingPolicy.serializer(), raw) }
                .getOrNull()
                ?.let { _routingPolicy.value = it }
        }
        reconcileRouting()
        prefs[KEY_MCP]?.let { raw ->
            runCatching { ProdJson.decodeFromString(MCP_SERIALIZER, raw) }
                .getOrNull()
                ?.let { list ->
                    _mcpServers.value = list
                    _mcpStatus.value = statusesFor(list)
                }
        }
    }

    override suspend fun setPermission(category: ToolCategory, level: PermissionLevel) {
        ensureLoaded()
        val effective = if (category == ToolCategory.TELEPHONY) PermissionLevel.ASK else level
        _permissions.value = sanitizePermissions(_permissions.value + (category to effective))
        persistPermissions()
    }

    override suspend fun setAirGap(enabled: Boolean) {
        ensureLoaded()
        applyAirGap(enabled, basePrivacy = null)
    }

    override suspend fun updatePrivacy(settings: PrivacySettings) {
        ensureLoaded()
        val previous = _privacy.value
        if (settings.airGap != previous.airGap) {
            applyAirGap(settings.airGap, basePrivacy = settings)
        } else {
            val nextPolicy =
                if (settings.allowCloudFallback != previous.allowCloudFallback) {
                    _routingPolicy.value.copy(fallbackToCloud = settings.allowCloudFallback)
                } else {
                    _routingPolicy.value
                }
            _privacy.value = settings
            persistPrivacy()
            if (nextPolicy != _routingPolicy.value) {
                _routingPolicy.value = nextPolicy
                persistRoutingPolicy()
            }
        }
    }

    private suspend fun applyAirGap(enabled: Boolean, basePrivacy: PrivacySettings?) {
        val previous = basePrivacy ?: _privacy.value
        val nextPolicy =
            if (enabled) {
                _routingPolicy.value.copy(profile = RoutingProfile.AIR_GAP, allowCloud = false, fallbackToCloud = false)
            } else {
                _routingPolicy.value.copy(profile = RoutingProfile.LOCAL_CLOUD, allowCloud = true, fallbackToCloud = true)
            }
        // privacy.allowCloudFallback — зеркало routingPolicy.fallbackToCloud (RoutingLlmProvider читает оба).
        val nextPrivacy = previous.copy(airGap = enabled, allowCloudFallback = nextPolicy.fallbackToCloud)
        _privacy.value = nextPrivacy
        _routingPolicy.value = nextPolicy
        dataStore.edit { prefs ->
            prefs[KEY_PRIVACY] = ProdJson.encodeToString(PrivacySettings.serializer(), nextPrivacy)
            prefs[KEY_ROUTING] = ProdJson.encodeToString(RoutingPolicy.serializer(), nextPolicy)
        }
        val now = clock.nowMillis()
        networkLogDao.insert(
            NetworkLogEntity(
                id = "nl_airgap_$now",
                timestamp = now,
                host = "local",
                method = "SYSTEM",
                path = "/airgap",
                provider = "Potsy",
                purpose = if (enabled) {
                    "Air-Gap включён: облачные маршруты заблокированы"
                } else {
                    "Air-Gap выключен: облачные маршруты разрешены"
                },
            )
        )
        networkLogDao.pruneTo(MAX_NETWORK_LOG)
    }

    override suspend fun setMcpEnabled(serverId: String, enabled: Boolean) {
        ensureLoaded()
        if (_mcpServers.value.none { it.id == serverId }) return
        val updated = _mcpServers.value.map { if (it.id == serverId) it.copy(enabled = enabled) else it }
        _mcpServers.value = updated
        _mcpStatus.value = statusesFor(updated)
        persistMcpServers()
    }

    override suspend fun addMcpServer(server: McpServerConfig): AppResult<McpServerConfig> {
        ensureLoaded()
        if (!isHttpUrl(server.url)) return AppResult.Error("Некорректный URL MCP-сервера: ${server.url}")
        if (_mcpServers.value.any { it.id == server.id || it.name == server.name }) {
            return AppResult.Error("MCP-сервер уже существует: ${server.id}")
        }
        val created = server.copy(lastConnectedAt = if (server.enabled) clock.nowMillis() else server.lastConnectedAt)
        val updated = _mcpServers.value + created
        _mcpServers.value = updated
        _mcpStatus.value = statusesFor(updated)
        persistMcpServers()
        return AppResult.Success(created)
    }

    override suspend fun removeMcpServer(serverId: String) {
        ensureLoaded()
        val updated = _mcpServers.value.filterNot { it.id == serverId }
        _mcpServers.value = updated
        _mcpStatus.value = statusesFor(updated)
        persistMcpServers()
    }

    override suspend fun clearNetworkLog() {
        ensureLoaded()
        networkLogDao.clear()
    }

    override suspend fun setRoutingPolicy(policy: RoutingPolicy) {
        ensureLoaded()
        val next =
            if (policy.profile == RoutingProfile.AIR_GAP) {
                policy.copy(allowCloud = false, fallbackToCloud = false)
            } else {
                policy
            }
        _routingPolicy.value = next
        val nextPrivacy =
            _privacy.value.copy(
                airGap = next.profile == RoutingProfile.AIR_GAP,
                allowCloudFallback = next.fallbackToCloud,
            )
        _privacy.value = nextPrivacy
        dataStore.edit { prefs ->
            prefs[KEY_ROUTING] = ProdJson.encodeToString(RoutingPolicy.serializer(), next)
            prefs[KEY_PRIVACY] = ProdJson.encodeToString(PrivacySettings.serializer(), nextPrivacy)
        }
    }

    private suspend fun persistRoutingPolicy() {
        val encoded = ProdJson.encodeToString(RoutingPolicy.serializer(), _routingPolicy.value)
        dataStore.edit { prefs -> prefs[KEY_ROUTING] = encoded }
    }

    /** Согласует legacy-данные: профиль AIR_GAP ⇔ privacy.airGap, allowCloudFallback — зеркало fallbackToCloud. */
    private fun reconcileRouting() {
        if (_privacy.value.airGap && _routingPolicy.value.profile != RoutingProfile.AIR_GAP) {
            _routingPolicy.value =
                _routingPolicy.value.copy(profile = RoutingProfile.AIR_GAP, allowCloud = false, fallbackToCloud = false)
        }
        val airGap = _routingPolicy.value.profile == RoutingProfile.AIR_GAP
        _privacy.value =
            _privacy.value.copy(
                airGap = airGap,
                allowCloudFallback = if (airGap) false else _routingPolicy.value.fallbackToCloud,
            )
    }

    override suspend fun setBatteryOptimizationExempt(exempt: Boolean) {
        ensureLoaded()
        _privacy.value = _privacy.value.copy(batteryOptimizationExempt = exempt)
        persistPrivacy()
    }

    private suspend fun persistPermissions() {
        val encoded = ProdJson.encodeToString(PERMISSIONS_SERIALIZER, _permissions.value)
        dataStore.edit { prefs -> prefs[KEY_PERMISSIONS] = encoded }
    }

    private suspend fun persistPrivacy() {
        val encoded = ProdJson.encodeToString(PrivacySettings.serializer(), _privacy.value)
        dataStore.edit { prefs -> prefs[KEY_PRIVACY] = encoded }
    }

    private suspend fun persistMcpServers() {
        val encoded = ProdJson.encodeToString(MCP_SERIALIZER, _mcpServers.value)
        dataStore.edit { prefs -> prefs[KEY_MCP] = encoded }
    }

    private fun sanitizePermissions(source: Map<ToolCategory, PermissionLevel>): Map<ToolCategory, PermissionLevel> =
        ToolCategory.entries.associateWith { category ->
            if (category == ToolCategory.TELEPHONY) {
                PermissionLevel.ASK
            } else {
                source[category] ?: ProdSeed.defaultPermissions.getValue(category)
            }
        }

    private fun statusesFor(servers: List<McpServerConfig>): Map<String, McpServerStatus> =
        servers.associate { server ->
            server.id to
                McpServerStatus(
                    serverId = server.id,
                    connected = server.enabled,
                    toolCount = server.tools.size,
                    message = if (server.enabled) "включён" else "выключен",
                )
        }

    private fun isHttpUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    private fun NetworkLogEntity.toModel(): NetworkLogEntry =
        NetworkLogEntry(
            id = id,
            timestamp = timestamp,
            host = host,
            method = method,
            path = path,
            provider = provider,
            bytesOut = bytesOut,
            bytesIn = bytesIn,
            blockedByAirGap = blockedByAirGap,
            purpose = purpose,
        )

    private companion object {
        const val MAX_NETWORK_LOG = 1000
        val KEY_PERMISSIONS = stringPreferencesKey("settings.permissions")
        val KEY_PRIVACY = stringPreferencesKey("settings.privacy")
        val KEY_ROUTING = stringPreferencesKey("settings.routingPolicy")
        val KEY_MCP = stringPreferencesKey("settings.mcpServers")
        val PERMISSIONS_SERIALIZER =
            MapSerializer(ToolCategory.serializer(), PermissionLevel.serializer())
        val MCP_SERIALIZER = ListSerializer(McpServerConfig.serializer())
    }
}
