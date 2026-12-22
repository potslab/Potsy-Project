package com.potslab.potsy.prod

import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.engine.openai.OpenAiLlmProvider
import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.LlmStreamEvent
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.ProviderTestResult
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.ToolDefinition
import java.net.URI
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Маршрутизация LLM по профилю (docs/04 §2–3):
 * - `AIR_GAP` — только локальный endpoint (loopback/private LAN); наружу ни одного запроса;
 * - `LOCAL_CLOUD` — локальный, при ошибке и разрешённом fallback — облако;
 * - `CLOUD_LOCAL`/`HYBRID` — основной (main) провайдер;
 * - `AgentSource` в `Done` отражает фактически использованный endpoint.
 */
class RoutingLlmProvider(
    private val delegate: OpenAiLlmProvider,
    private val configStore: AiProviderConfigStore,
    private val settings: SettingsRepository? = null,
) : LlmProvider {

    override fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition>,
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent> =
        flow {
            val resolvedInput = resolveInput(config)
            val profile = effectiveProfile()
            val policy = settings?.routingPolicy?.value ?: RoutingPolicy(profile = profile)
            val airGap =
                profile == RoutingProfile.AIR_GAP ||
                    settings?.privacy?.value?.airGap == true ||
                    configStore.airGapEnabled()
            if (airGap) {
                val local = localConfig(resolvedInput)
                if (local == null) {
                    emit(LlmStreamEvent.Error("Локальная модель не настроена"))
                    return@flow
                }
                emitAllWithSource(delegate.streamChat(messages, tools, local), local)
                return@flow
            }
            val candidates = buildCandidates(profile, policy, resolvedInput)
            if (candidates.isEmpty()) {
                emit(LlmStreamEvent.Error(emptyCandidatesMessage(profile, policy)))
                return@flow
            }
            var lastError: String? = null
            for (candidate in candidates) {
                var sawOutput = false
                var sawDone = false
                var sawError: String? = null
                delegate.streamChat(messages, tools, candidate).collect { event ->
                    when (event) {
                        is LlmStreamEvent.Token -> {
                            sawOutput = true
                            emit(event)
                        }
                        is LlmStreamEvent.ToolCallRequest -> {
                            sawOutput = true
                            emit(event)
                        }
                        is LlmStreamEvent.Done -> {
                            sawDone = true
                            emit(event.copy(source = sourceFor(candidate)))
                        }
                        is LlmStreamEvent.Error -> {
                            sawError = event.message
                        }
                    }
                }
                if (sawDone) return@flow
                lastError = sawError ?: "Провайдер не вернул ответ"
                if (sawOutput) {
                    // Частичный поток уже ушёл потребителю — откатывать/дублировать нельзя.
                    emit(LlmStreamEvent.Error(lastError))
                    return@flow
                }
            }
            emit(LlmStreamEvent.Error(lastError ?: "Провайдер не настроен"))
        }

    override suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult {
        val resolved = resolveInput(config)
        if (resolved.baseUrl.isBlank()) {
            return ProviderTestResult(false, 0, "Провайдер не настроен", 0)
        }
        if (isAirGapActive() && !isLocalEndpoint(resolved.baseUrl)) {
            return ProviderTestResult(false, 0, "Air-Gap: разрешены только локальные модели", 0)
        }
        return delegate.testConnection(resolved)
    }

    override suspend fun listModels(config: LlmProviderConfig): List<String> {
        val resolved = resolveInput(config)
        if (resolved.baseUrl.isBlank()) return emptyList()
        if (isAirGapActive() && !isLocalEndpoint(resolved.baseUrl)) return emptyList()
        return delegate.listModels(resolved)
    }

    private suspend fun kotlinx.coroutines.flow.FlowCollector<LlmStreamEvent>.emitAllWithSource(
        upstream: Flow<LlmStreamEvent>,
        config: LlmProviderConfig,
    ) {
        val source = sourceFor(config)
        upstream.collect { event ->
            when (event) {
                is LlmStreamEvent.Done -> emit(event.copy(source = source))
                else -> emit(event)
            }
        }
    }

    private suspend fun resolveInput(config: LlmProviderConfig): LlmProviderConfig {
        if (config.baseUrl.isNotBlank()) return config
        val stored = configStore.llmConfig(main = true)
        return if (stored.baseUrl.isNotBlank()) stored else config
    }

    private suspend fun isAirGapActive(): Boolean =
        configStore.airGapEnabled() ||
            configStore.routingProfile() == RoutingProfile.AIR_GAP ||
            settings?.privacy?.value?.airGap == true ||
            settings?.routingPolicy?.value?.profile == RoutingProfile.AIR_GAP

    private suspend fun effectiveProfile(): RoutingProfile {
        if (settings?.privacy?.value?.airGap == true) return RoutingProfile.AIR_GAP
        if (settings?.routingPolicy?.value?.profile == RoutingProfile.AIR_GAP) return RoutingProfile.AIR_GAP
        if (configStore.airGapEnabled()) return RoutingProfile.AIR_GAP
        return configStore.routingProfile()
    }

    private suspend fun buildCandidates(
        profile: RoutingProfile,
        policy: RoutingPolicy,
        input: LlmProviderConfig,
    ): List<LlmProviderConfig> {
        val local = localConfig(input)
        val cloud = cloudConfig(policy, input)
        val cloudAllowed = policy.allowCloud && !(settings?.privacy?.value?.airGap == true)
        return when (profile) {
            RoutingProfile.AIR_GAP -> listOfNotNull(local)
            RoutingProfile.LOCAL_CLOUD -> {
                val fallbackAllowed =
                    cloudAllowed &&
                        policy.fallbackToCloud &&
                        (settings?.privacy?.value?.allowCloudFallback ?: true)
                listOfNotNull(local, if (fallbackAllowed) cloud else null)
            }
            RoutingProfile.CLOUD_LOCAL, RoutingProfile.HYBRID -> {
                val primary =
                    when {
                        input.baseUrl.isNotBlank() && isLocalEndpoint(input.baseUrl) -> local
                        input.baseUrl.isNotBlank() -> if (cloudAllowed) input else null
                        // Пустой main-конфиг: используем локальный background-слой, если он настроен.
                        else -> local ?: if (cloudAllowed) cloud else null
                    }
                listOfNotNull(primary)
            }
        }
    }

    private fun emptyCandidatesMessage(profile: RoutingProfile, policy: RoutingPolicy): String =
        when {
            profile == RoutingProfile.LOCAL_CLOUD -> "Локальная модель не настроена"
            !policy.allowCloud -> "Облако запрещено политикой маршрутизации"
            else -> "Провайдер не настроен"
        }

    private suspend fun localConfig(input: LlmProviderConfig): LlmProviderConfig? {
        if (input.baseUrl.isNotBlank() && isLocalEndpoint(input.baseUrl)) return input
        val background = configStore.llmConfig(main = false)
        if (background.baseUrl.isNotBlank() && isLocalEndpoint(background.baseUrl)) return background
        return null
    }

    private suspend fun cloudConfig(
        policy: RoutingPolicy,
        input: LlmProviderConfig,
    ): LlmProviderConfig? {
        if (input.baseUrl.isNotBlank() && !isLocalEndpoint(input.baseUrl)) return input
        val providerId = policy.cloudProviderId?.takeIf { it.isNotBlank() } ?: return null
        val provider = configStore.providerConfig(providerId) ?: return null
        if (provider.baseUrl.isBlank() || isLocalEndpoint(provider.baseUrl)) return null
        return LlmProviderConfig(
            providerId = provider.id,
            providerName = provider.name,
            baseUrl = provider.baseUrl,
            apiKey = provider.apiKey,
            model = input.model.ifBlank { configStore.llmConfig(main = true).model },
            systemPrompt = input.systemPrompt,
            temperature = input.temperature,
            maxTokens = input.maxTokens,
            headers = provider.headers,
            timeoutSec = provider.timeoutSec,
            layer = ModelLayer.LLM,
            routingProfile = input.routingProfile,
        )
    }

    private fun sourceFor(config: LlmProviderConfig): AgentSource =
        if (isLocalEndpoint(config.baseUrl)) AgentSource.LOCAL else AgentSource.CLOUD

    companion object {
        fun isLocalEndpoint(baseUrl: String): Boolean {
            val host =
                runCatching { URI(baseUrl.trim()).host }
                    .getOrNull()
                    ?.lowercase()
                    ?.trimEnd('.')
                    ?: return false
            if (host == "localhost" || host == "::1" || host == "[::1]" || host == "0.0.0.0") return true
            if (host.endsWith(".local")) return true
            if (host.startsWith("127.")) return true
            if (host.startsWith("10.")) return true
            if (host.startsWith("192.168.")) return true
            if (host.startsWith("169.254.")) return true
            if (host.startsWith("172.")) {
                val second = host.split(".").getOrNull(1)?.toIntOrNull() ?: return false
                return second in 16..31
            }
            return false
        }
    }
}
