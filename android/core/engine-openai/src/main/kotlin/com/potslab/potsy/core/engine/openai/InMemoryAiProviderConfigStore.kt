package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.RoutingProfile

/**
 * In-memory хранилище конфигурации провайдеров для тестов E1 и значения по умолчанию до
 * подключения постоянного хранилища (E2 заменяет провайдера `AiProviderConfigStore`).
 */
class InMemoryAiProviderConfigStore(
    mainConfig: LlmProviderConfig = defaultLlmConfig(),
    backgroundConfig: LlmProviderConfig = mainConfig,
    embeddingConfig: LlmProviderConfig =
        mainConfig.copy(layer = ModelLayer.EMBEDDINGS, model = "text-embedding-3-small"),
    sttConfig: LlmProviderConfig = mainConfig.copy(layer = ModelLayer.STT, model = "whisper-1"),
    ttsConfig: LlmProviderConfig = mainConfig.copy(layer = ModelLayer.TTS, model = "tts-1"),
    providers: Map<String, OpenAiProvider> = emptyMap(),
    initialRoutingProfile: RoutingProfile = RoutingProfile.HYBRID,
    initialAirGapEnabled: Boolean = false,
    allowedLanHosts: Set<String> = emptySet(),
) : AiProviderConfigStore {
    private var mainConfig: LlmProviderConfig = mainConfig
    private var backgroundConfig: LlmProviderConfig = backgroundConfig
    private var embeddingConfig: LlmProviderConfig = embeddingConfig
    private var sttConfig: LlmProviderConfig = sttConfig
    private var ttsConfig: LlmProviderConfig = ttsConfig
    private val providers: MutableMap<String, OpenAiProvider> = providers.toMutableMap()
    private var currentRoutingProfile: RoutingProfile = initialRoutingProfile
    private var currentAirGapEnabled: Boolean = initialAirGapEnabled
    private val allowedLanHosts: MutableSet<String> = allowedLanHosts.map { it.lowercase() }.toMutableSet()

    override suspend fun llmConfig(main: Boolean): LlmProviderConfig =
        if (main) mainConfig else backgroundConfig

    override suspend fun providerConfig(providerId: String): OpenAiProvider? = providers[providerId]

    override suspend fun routingProfile(): RoutingProfile = currentRoutingProfile

    override suspend fun airGapEnabled(): Boolean = currentAirGapEnabled

    override suspend fun lanAllowedFor(host: String): Boolean = host.trim().lowercase() in allowedLanHosts

    override suspend fun embeddingConfig(): LlmProviderConfig = embeddingConfig

    override suspend fun sttConfig(): LlmProviderConfig = sttConfig

    override suspend fun ttsConfig(): LlmProviderConfig = ttsConfig

    fun setMainConfig(config: LlmProviderConfig) {
        mainConfig = config
    }

    fun setBackgroundConfig(config: LlmProviderConfig) {
        backgroundConfig = config
    }

    fun setEmbeddingConfig(config: LlmProviderConfig) {
        embeddingConfig = config
    }

    fun setSttConfig(config: LlmProviderConfig) {
        sttConfig = config
    }

    fun setTtsConfig(config: LlmProviderConfig) {
        ttsConfig = config
    }

    fun putProvider(provider: OpenAiProvider) {
        providers[provider.id] = provider
    }

    fun setRoutingProfile(profile: RoutingProfile) {
        currentRoutingProfile = profile
    }

    fun setAirGapEnabled(enabled: Boolean) {
        currentAirGapEnabled = enabled
    }

    fun allowLanHost(host: String) {
        allowedLanHosts += host.trim().lowercase()
    }

    companion object {
        fun defaultLlmConfig(): LlmProviderConfig =
            LlmProviderConfig(
                providerId = "openai",
                providerName = "OpenAI",
                baseUrl = "",
                model = "gpt-4o-mini",
            )
    }
}
