package com.potslab.potsy.core.security

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PrivacySettings
import com.potslab.potsy.core.model.RoutingPolicy
import com.potslab.potsy.core.model.RoutingProfile
import org.junit.Test

class SecurityTest {

    private val mainKey = "sk" + "-" + "mainprovider1234567890"
    private val backupKey = "sk" + "-" + "backupprovider123456"
    private val headerSecret = "hf" + "_" + "HeaderSecretToken123"
    private val querySecret = "sk" + "-" + "queryparamkey12345"

    @Test
    fun `secret redactor masks provider key and headers`() {
        val redactor = SecretRedactor.Default
        val provider =
            OpenAiProvider(
                id = "openai",
                name = "OpenAI",
                baseUrl = "https://api.openai.com/v1?api_key=$querySecret",
                apiKey = mainKey,
                headers = mapOf("Authorization" to "Bearer $headerSecret", "X-Custom" to "plain"),
            )
        val safe = redactor.redactProvider(provider)
        assertThat(safe.apiKey).isEmpty()
        assertThat(safe.headers["Authorization"]).doesNotContain(headerSecret)
        assertThat(safe.headers["X-Custom"]).isEqualTo("plain")
        val redactedText = redactor.redact("key=$mainKey header=$headerSecret")
        assertThat(redactedText).doesNotContain(mainKey)
        assertThat(redactedText).doesNotContain(headerSecret)
        assertThat(redactedText).contains("[REDACTED]")
        // Дополнительный пользовательский шаблон
        val custom = SecretRedactor(extraPatterns = listOf(Regex("potsy_tok_[a-z0-9]+")))
        assertThat(custom.redact("x potsy_tok_abc123 y")).isEqualTo("x [REDACTED] y")
    }

    @Test
    fun `config exporter produces json without api keys`() {
        val exporter = ConfigExporter()
        val exportedAt = 1766314800000L
        val providers =
            listOf(
                OpenAiProvider(
                    id = "openai",
                    name = "OpenAI",
                    baseUrl = "https://api.openai.com/v1",
                    apiKey = mainKey,
                    headers = mapOf("Authorization" to "Bearer $headerSecret"),
                ),
                OpenAiProvider(
                    id = "openrouter",
                    name = "OpenRouter",
                    baseUrl = "https://openrouter.ai/api/v1?key=$querySecret",
                    apiKey = backupKey,
                    timeoutSec = 90,
                ),
            )
        val exported =
            exporter.export(
                providers = providers,
                routingPolicy = RoutingPolicy(profile = RoutingProfile.LOCAL_CLOUD),
                privacy = PrivacySettings(airGap = false),
                exportedAt = exportedAt,
            )

        assertThat(exported).doesNotContain(mainKey)
        assertThat(exported).doesNotContain(backupKey)
        assertThat(exported).doesNotContain(headerSecret)
        assertThat(exported).doesNotContain(querySecret)
        assertThat(exported).doesNotContain("\"apiKey\"")
        assertThat(exported).contains("\"version\": 1")
        assertThat(exported).contains("\"name\": \"OpenAI\"")
        assertThat(exported).contains("\"LOCAL_CLOUD\"")
        assertThat(exported).contains("[REDACTED]")

        val parsed = exporter.parse(exported)
        assertThat(parsed.providers).hasSize(2)
        assertThat(parsed.providers[0].id).isEqualTo("openai")
        assertThat(parsed.providers[1].timeoutSec).isEqualTo(90)
        assertThat(parsed.privacy?.airGap).isFalse()
        assertThat(parsed.routingPolicy.profile).isEqualTo(RoutingProfile.LOCAL_CLOUD)
        // Повторный экспорт стабилен (идемпотентность)
        val reExported =
            exporter.export(
                providers =
                    parsed.providers.map {
                        OpenAiProvider(
                            id = it.id,
                            name = it.name,
                            baseUrl = it.baseUrl,
                            headers = it.headers,
                            timeoutSec = it.timeoutSec,
                            enabled = it.enabled,
                        )
                    },
                routingPolicy = parsed.routingPolicy,
                privacy = parsed.privacy,
                exportedAt = exportedAt,
            )
        assertThat(reExported).isEqualTo(exported)
    }
}
