package com.potslab.potsy.prod

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.engine.openai.HostScope
import com.potslab.potsy.core.engine.openai.NetworkGate
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SttSettings
import com.potslab.potsy.core.model.TtsSettings
import com.potslab.potsy.core.model.VadSettings
import com.potslab.potsy.core.security.SafeStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlinx.serialization.encodeToString

@Serializable
internal data class ModelSelection(
    val providerId: String,
    val model: String,
)

/**
 * Постоянное AI-хранилище prod-флора: провайдеры (ключи — только в [SafeStorage]),
 * профиль маршрутизации, выбранные Main/Background-модели, настройки STT/TTS/VAD.
 * Реализует [AiProviderConfigStore] для движка `:core:engine-openai`.
 */
class ProdAiStore(
    private val dataStore: DataStore<Preferences>,
    private val safeStorage: SafeStorage,
    private val settings: ProdSettingsRepository,
    dispatchers: DispatcherProvider = AppDispatchers,
) : AiProviderConfigStore {

    private val scope = CoroutineScope(SupervisorJob() + dispatchers.default)
    private val loaded = CompletableDeferred<Unit>()

    private val _providers = MutableStateFlow(ProdSeed.providers)
    private val _routingProfile = MutableStateFlow(RoutingProfile.HYBRID)
    private val _mainLlmConfig = MutableStateFlow(ProdSeed.mainLlmConfig)
    private val _backgroundLlmConfig = MutableStateFlow(ProdSeed.backgroundLlmConfig)
    private val _sttSettings = MutableStateFlow(ProdSeed.sttSettings)
    private val _ttsSettings = MutableStateFlow(ProdSeed.ttsSettings)
    private val _vadSettings = MutableStateFlow(ProdSeed.vadSettings)
    private val _embeddingModel = MutableStateFlow("bge-small-ru-int8")

    private var mainSelection: ModelSelection? = null
    private var backgroundSelection: ModelSelection? = null

    val providers: StateFlow<List<OpenAiProvider>> = _providers.asStateFlow()

    val routingProfileFlow: StateFlow<RoutingProfile> = _routingProfile.asStateFlow()

    val mainLlmConfigFlow: StateFlow<LlmProviderConfig> = _mainLlmConfig.asStateFlow()

    val backgroundLlmConfigFlow: StateFlow<LlmProviderConfig> = _backgroundLlmConfig.asStateFlow()

    val sttSettingsFlow: StateFlow<SttSettings> = _sttSettings.asStateFlow()

    val ttsSettingsFlow: StateFlow<TtsSettings> = _ttsSettings.asStateFlow()

    val vadSettingsFlow: StateFlow<VadSettings> = _vadSettings.asStateFlow()

    val embeddingModelFlow: StateFlow<String> = _embeddingModel.asStateFlow()

    init {
        scope.launch {
            try {
                load()
            } finally {
                loaded.complete(Unit)
            }
        }
    }

    private suspend fun ensureLoaded() {
        loaded.await()
    }

    private suspend fun load() {
        val prefs = dataStore.data.first()
        val storedProviders =
            prefs[KEY_PROVIDERS]?.let { raw ->
                runCatching { ProdJson.decodeFromString(PROVIDERS_SERIALIZER, raw) }.getOrNull()
            } ?: ProdSeed.providers
        _providers.value = hydrate(storedProviders.map { it.copy(apiKey = "") })
        _routingProfile.value =
            prefs[KEY_ROUTING]?.let { raw ->
                runCatching { ProdJson.decodeFromString(RoutingProfile.serializer(), raw) }.getOrNull()
            } ?: RoutingProfile.HYBRID
        mainSelection = decodeSelection(prefs[KEY_MAIN])
        backgroundSelection = decodeSelection(prefs[KEY_BACKGROUND])
        prefs[KEY_STT]?.let { raw ->
            runCatching { ProdJson.decodeFromString(SttSettings.serializer(), raw) }.getOrNull()
                ?.let { _sttSettings.value = it }
        }
        prefs[KEY_TTS]?.let { raw ->
            runCatching { ProdJson.decodeFromString(TtsSettings.serializer(), raw) }.getOrNull()
                ?.let { _ttsSettings.value = it }
        }
        prefs[KEY_VAD]?.let { raw ->
            runCatching { ProdJson.decodeFromString(VadSettings.serializer(), raw) }.getOrNull()
                ?.let { _vadSettings.value = it }
        }
        rebuildConfigs()
    }

    private fun decodeSelection(raw: String?): ModelSelection? =
        raw?.let { runCatching { ProdJson.decodeFromString(ModelSelection.serializer(), it) }.getOrNull() }

    private suspend fun hydrate(stored: List<OpenAiProvider>): List<OpenAiProvider> =
        stored.map { provider ->
            val key = safeStorage.get(keyFor(provider.id)).orEmpty()
            provider.copy(apiKey = key)
        }

    private fun keyFor(providerId: String): String = "provider.$providerId.apiKey"

    private suspend fun storeKey(providerId: String, apiKey: String) {
        val key = keyFor(providerId)
        if (apiKey.isBlank()) safeStorage.remove(key) else safeStorage.put(key, apiKey)
    }

    private suspend fun persistProviders(list: List<OpenAiProvider>) {
        val safe = list.map { it.copy(apiKey = "") }
        val encoded = ProdJson.encodeToString(PROVIDERS_SERIALIZER, safe)
        dataStore.edit { prefs -> prefs[KEY_PROVIDERS] = encoded }
    }

    private fun buildConfig(
        default: LlmProviderConfig,
        selection: ModelSelection?,
    ): LlmProviderConfig {
        val base = default.copy(routingProfile = _routingProfile.value)
        val provider = selection?.let { sel -> _providers.value.firstOrNull { it.id == sel.providerId } }
        return if (provider != null && selection != null) {
            base.copy(
                providerId = provider.id,
                providerName = provider.name,
                baseUrl = provider.baseUrl,
                apiKey = provider.apiKey,
                headers = provider.headers,
                timeoutSec = provider.timeoutSec,
                model = selection.model,
                localModelId = null,
            )
        } else {
            val model = selection?.model ?: base.model
            base.copy(
                providerId = "local",
                providerName = "LiteRT-LM",
                baseUrl = "",
                apiKey = "",
                headers = emptyMap(),
                model = model,
                localModelId = model,
            )
        }
    }

    private fun rebuildConfigs() {
        _mainLlmConfig.value = buildConfig(ProdSeed.mainLlmConfig, mainSelection)
        _backgroundLlmConfig.value = buildConfig(ProdSeed.backgroundLlmConfig, backgroundSelection)
    }

    suspend fun setRoutingProfile(profile: RoutingProfile) {
        ensureLoaded()
        _routingProfile.value = profile
        dataStore.edit { prefs ->
            prefs[KEY_ROUTING] = ProdJson.encodeToString(RoutingProfile.serializer(), profile)
        }
        // Единый источник для RoutingLlmProvider/StoreNetworkPolicy: держим RoutingPolicy в синхроне.
        val current = settings.routingPolicy.value
        settings.setRoutingPolicy(
            current.copy(
                profile = profile,
                allowCloud = if (profile == RoutingProfile.AIR_GAP) false else if (current.profile == RoutingProfile.AIR_GAP) true else current.allowCloud,
                fallbackToCloud =
                    if (profile == RoutingProfile.AIR_GAP) false
                    else if (current.profile == RoutingProfile.AIR_GAP) true
                    else current.fallbackToCloud,
            )
        )
        rebuildConfigs()
    }

    suspend fun addProvider(provider: OpenAiProvider): AppResult<Unit> {
        ensureLoaded()
        if (provider.id.isBlank()) return AppResult.Error("Пустой идентификатор провайдера")
        if (provider.name.isBlank()) return AppResult.Error("Пустое имя провайдера")
        if (!isHttpUrl(provider.baseUrl)) return AppResult.Error("Некорректный baseUrl: ${provider.baseUrl}")
        cleartextError(provider.baseUrl)?.let { return AppResult.Error(it) }
        if (_providers.value.any { it.id == provider.id }) {
            return AppResult.Error("Провайдер уже существует: ${provider.id}")
        }
        storeKey(provider.id, provider.apiKey)
        val updated = _providers.value + provider
        _providers.value = updated
        persistProviders(updated)
        return AppResult.Success(Unit)
    }

    suspend fun updateProvider(provider: OpenAiProvider): AppResult<Unit> {
        ensureLoaded()
        if (!isHttpUrl(provider.baseUrl)) return AppResult.Error("Некорректный baseUrl: ${provider.baseUrl}")
        cleartextError(provider.baseUrl)?.let { return AppResult.Error(it) }
        if (_providers.value.none { it.id == provider.id }) {
            return AppResult.Error("Провайдер не найден: ${provider.id}")
        }
        storeKey(provider.id, provider.apiKey)
        val updated = _providers.value.map { if (it.id == provider.id) provider else it }
        _providers.value = updated
        persistProviders(updated)
        rebuildConfigs()
        return AppResult.Success(Unit)
    }

    suspend fun removeProvider(id: String) {
        ensureLoaded()
        val updated = _providers.value.filterNot { it.id == id }
        _providers.value = updated
        persistProviders(updated)
        safeStorage.remove(keyFor(id))
        if (mainSelection?.providerId == id) {
            mainSelection = null
            dataStore.edit { it.remove(KEY_MAIN) }
        }
        if (backgroundSelection?.providerId == id) {
            backgroundSelection = null
            dataStore.edit { it.remove(KEY_BACKGROUND) }
        }
        rebuildConfigs()
    }

    suspend fun selectMainModel(providerId: String, model: String) {
        ensureLoaded()
        mainSelection = ModelSelection(providerId, model)
        dataStore.edit { prefs ->
            prefs[KEY_MAIN] = ProdJson.encodeToString(ModelSelection.serializer(), mainSelection!!)
        }
        rebuildConfigs()
    }

    suspend fun selectBackgroundModel(providerId: String, model: String) {
        ensureLoaded()
        backgroundSelection = ModelSelection(providerId, model)
        dataStore.edit { prefs ->
            prefs[KEY_BACKGROUND] = ProdJson.encodeToString(ModelSelection.serializer(), backgroundSelection!!)
        }
        rebuildConfigs()
    }

    suspend fun updateSttSettings(settings: SttSettings) {
        ensureLoaded()
        _sttSettings.value = settings
        dataStore.edit { prefs ->
            prefs[KEY_STT] = ProdJson.encodeToString(SttSettings.serializer(), settings)
        }
    }

    suspend fun updateTtsSettings(settings: TtsSettings) {
        ensureLoaded()
        _ttsSettings.value = settings
        dataStore.edit { prefs ->
            prefs[KEY_TTS] = ProdJson.encodeToString(TtsSettings.serializer(), settings)
        }
    }

    suspend fun updateVadSettings(settings: VadSettings) {
        ensureLoaded()
        _vadSettings.value = settings
        dataStore.edit { prefs ->
            prefs[KEY_VAD] = ProdJson.encodeToString(VadSettings.serializer(), settings)
        }
    }

    /** Конфиг для конкретного провайдера (проверка соединения/каталог моделей). */
    suspend fun configForProvider(provider: OpenAiProvider, model: String = "default"): LlmProviderConfig {
        ensureLoaded()
        return LlmProviderConfig(
            providerId = provider.id,
            providerName = provider.name,
            baseUrl = provider.baseUrl,
            apiKey = provider.apiKey,
            headers = provider.headers,
            timeoutSec = provider.timeoutSec,
            model = model,
            routingProfile = _routingProfile.value,
        )
    }

    override suspend fun llmConfig(main: Boolean): LlmProviderConfig {
        ensureLoaded()
        return if (main) _mainLlmConfig.value else _backgroundLlmConfig.value
    }

    override suspend fun providerConfig(providerId: String): OpenAiProvider? {
        ensureLoaded()
        return _providers.value.firstOrNull { it.id == providerId }
    }

    override suspend fun routingProfile(): RoutingProfile {
        ensureLoaded()
        val privacy = settings.snapshotPrivacy()
        val policy = settings.routingPolicy.value
        if (privacy.airGap || policy.profile == RoutingProfile.AIR_GAP || _routingProfile.value == RoutingProfile.AIR_GAP) {
            return RoutingProfile.AIR_GAP
        }
        return if (_routingProfile.value != RoutingProfile.HYBRID) _routingProfile.value else policy.profile
    }

    override suspend fun airGapEnabled(): Boolean {
        val privacy = settings.snapshotPrivacy()
        return privacy.airGap || settings.routingPolicy.value.profile == RoutingProfile.AIR_GAP
    }

    private fun isHttpUrl(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    /** TLS обязателен для внешних хостов; открытый HTTP — только loopback/LAN (docs/09 §2). */
    private fun cleartextError(raw: String): String? {
        val url = raw.toHttpUrlOrNull() ?: return null
        if (url.isHttps || NetworkGate.classifyHost(url.host) != HostScope.EXTERNAL) return null
        return "Открытый HTTP разрешён только для локальных адресов; используйте HTTPS: $raw"
    }

    private companion object {
        val KEY_PROVIDERS = stringPreferencesKey("ai.providers")
        val KEY_ROUTING = stringPreferencesKey("ai.routingProfile")
        val KEY_MAIN = stringPreferencesKey("ai.mainSelection")
        val KEY_BACKGROUND = stringPreferencesKey("ai.backgroundSelection")
        val KEY_STT = stringPreferencesKey("ai.stt")
        val KEY_TTS = stringPreferencesKey("ai.tts")
        val KEY_VAD = stringPreferencesKey("ai.vad")
        val PROVIDERS_SERIALIZER = ListSerializer(OpenAiProvider.serializer())
    }
}
