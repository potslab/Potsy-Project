package com.potslab.potsy.core.security

import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ExportedProvider(
    val id: String,
    val name: String,
    val baseUrl: String,
    val headers: Map<String, String> = emptyMap(),
    val timeoutSec: Int = 60,
    val enabled: Boolean = true,
)

@Serializable
data class ExportedConfig(
    val version: Int = 1,
    val exportedAt: Long = 0,
    val routingPolicy: RoutingPolicy = RoutingPolicy(),
    val providers: List<ExportedProvider> = emptyList(),
    val privacy: PrivacySettings? = null,
)

/**
 * Экспорт конфигурации в JSON **без секретов**: поля apiKey в DTO нет вовсе,
 * заголовки провайдеров редактируются [SecretRedactor], финальный текст
 * дополнительно проходит через редактор (ключи в query/baseUrl не утекают).
 */
class ConfigExporter(
    private val redactor: SecretRedactor = SecretRedactor.Default,
) {
    private val json =
        Json {
            prettyPrint = true
            encodeDefaults = true
            explicitNulls = false
        }

    fun export(
        providers: List<OpenAiProvider>,
        routingPolicy: RoutingPolicy = RoutingPolicy(),
        privacy: PrivacySettings? = null,
        exportedAt: Long = 0,
    ): String {
        val safeProviders =
            providers.map { provider ->
                val redacted = redactor.redactProvider(provider)
                ExportedProvider(
                    id = redacted.id,
                    name = redacted.name,
                    baseUrl = redactor.redact(redacted.baseUrl),
                    headers = redacted.headers,
                    timeoutSec = redacted.timeoutSec,
                    enabled = redacted.enabled,
                )
            }
        val dto =
            ExportedConfig(
                version = EXPORT_VERSION,
                exportedAt = exportedAt,
                routingPolicy = routingPolicy,
                providers = safeProviders,
                privacy = privacy,
            )
        return redactor.redact(json.encodeToString(dto))
    }

    fun parse(text: String): ExportedConfig = json.decodeFromString(text)

    companion object {
        const val EXPORT_VERSION = 1
    }
}
