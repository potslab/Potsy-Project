package com.potslab.potsy.core.security

import com.potslab.potsy.core.common.SecretPatterns
import com.potslab.potsy.core.model.OpenAiProvider

/** Редакция секретов в тексте, заголовках и конфигах провайдеров. */
class SecretRedactor(
    private val extraPatterns: List<Regex> = emptyList(),
) {
    fun redact(text: String): String {
        var result = SecretPatterns.redact(text)
        extraPatterns.forEach { regex -> result = regex.replace(result, SecretPatterns.REPLACEMENT) }
        return result
    }

    fun redactMap(values: Map<String, String>): Map<String, String> =
        SecretPatterns.redactMap(values).mapValues { (_, value) -> redact(value) }

    /** Копия провайдера без API-ключа и с отредактированными заголовками. */
    fun redactProvider(provider: OpenAiProvider): OpenAiProvider =
        provider.copy(apiKey = "", headers = redactMap(provider.headers))

    companion object {
        val Default: SecretRedactor = SecretRedactor()
    }
}
