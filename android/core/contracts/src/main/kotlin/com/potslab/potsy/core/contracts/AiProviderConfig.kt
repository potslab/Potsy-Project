package com.potslab.potsy.core.contracts

import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.RoutingProfile

/**
 * Источник конфигурации AI-провайдеров для движка `:core:engine-openai`.
 *
 * E1 поставляет in-memory реализацию для тестов; постоянная реализация (DataStore + SafeStorage)
 * подключается в E2. Ключи в [LlmProviderConfig.apiKey] допустимы только как переходный
 * контейнер из UI — в БД/логи не пишутся; если поле пустое, движок берёт ключ из `SafeStorage`
 * по `provider.<id>.apiKey` / `<layer>.<id>.apiKey`.
 */
interface AiProviderConfigStore {
    suspend fun llmConfig(main: Boolean = true): LlmProviderConfig

    suspend fun providerConfig(providerId: String): OpenAiProvider?

    suspend fun routingProfile(): RoutingProfile

    suspend fun airGapEnabled(): Boolean

    /** Явно разрешённый LAN-хост (RFC1918) при включённом Air-Gap; MVP по умолчанию LAN блокирует. */
    suspend fun lanAllowedFor(host: String): Boolean = false

    suspend fun embeddingConfig(): LlmProviderConfig =
        llmConfig(main = false).copy(layer = ModelLayer.EMBEDDINGS)

    suspend fun sttConfig(): LlmProviderConfig =
        llmConfig(main = false).copy(layer = ModelLayer.STT, model = "whisper-1")

    suspend fun ttsConfig(): LlmProviderConfig =
        llmConfig(main = false).copy(layer = ModelLayer.TTS, model = "tts-1")
}

/** Сетевая политика Air-Gap (docs/09 §2). Проверяется до любого HTTP-вызова. */
interface NetworkPolicy {
    /** true, если Air-Gap активен: `airGap == true` ИЛИ `routingProfile == AIR_GAP`. */
    suspend fun isAirGapEnabled(): Boolean

    /** true, только если пользователь явно пометил хост как локальный LAN-провайдер. */
    suspend fun isLanAllowed(host: String): Boolean = false
}

/** Запись сетевого вызова для журнала `network_log` (host/path без query-секретов). */
data class NetworkCallRecord(
    val method: String,
    val host: String,
    val path: String,
    val status: Int? = null,
    val latencyMs: Long = 0,
    val blocked: Boolean = false,
    val timestamp: Long = 0,
    val provider: String = "",
    val purpose: String = "",
    val bytesOut: Long = 0,
    val bytesIn: Long = 0,
)

/** Приёмник сетевых записей. Реализация на Room `network_log` — в `:core:engine-openai`. */
interface NetworkLogSink {
    suspend fun record(record: NetworkCallRecord)
}
