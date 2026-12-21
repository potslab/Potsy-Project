package com.potslab.potsy.core.common

/**
 * Шаблоны секретов, которые никогда не должны попадать в логи, экспорт конфигов
 * и сетевые трейсы. Общий для [AppLogger] и `:core:security` (SecretRedactor).
 */
object SecretPatterns {
    const val REPLACEMENT = "[REDACTED]"

    val patterns: List<Regex> =
        listOf(
            // OpenAI / OpenRouter / DeepSeek-like: sk-..., , 
            Regex("""\bsk-[A-Za-z0-9_\-]{8,}"""),
            // Groq
            Regex("""\bgsk_[A-Za-z0-9]{10,}"""),
            // Google API key
            Regex("""\bAIza[0-9A-Za-z_\-]{20,}"""),
            // Hugging Face token
            Regex("""\bhf_[A-Za-z0-9]{10,}"""),
            // Authorization: Bearer <token>
            Regex("""(?i)\b(Bearer\s+)[A-Za-z0-9._\-]{6,}"""),
            // query-параметры key/api_key/token
            Regex("""(?i)([?&](?:key|api_key|apikey|token)=)[^&\s"'<>]+"""),
            // JSON-поля секретов: "apiKey":"...", "token":"..."
            Regex("""(?i)("(?:apiKey|api_key|token|password|secret|authorization)"\s*:\s*")[^"]*(")"""),
            // Заголовок/параметр вида api_key=..., password: ..., secret = ...
            Regex(
                """(?i)\b(api[_-]?key|password|secret|access[_-]?token)\s*[:=]\s*["']?(?!\[REDACTED\])[^\s,;"'}\[\]]{6,}["']?"""
            ),
            // Короткая форма key=... (только для достаточно длинных значений)
            Regex("""(?i)\b(key)\s*[:=]\s*["']?(?!\[REDACTED\])[^\s,;"'}\[\]]{8,}["']?"""),
        )

    fun redact(text: String, replacement: String = REPLACEMENT): String {
        var result = text
        result = patterns[0].replace(result, replacement)
        result = patterns[1].replace(result, replacement)
        result = patterns[2].replace(result, replacement)
        result = patterns[3].replace(result, replacement)
        result = patterns[4].replace(result) { match -> match.groupValues[1] + replacement }
        result = patterns[5].replace(result) { match -> match.groupValues[1] + replacement }
        result = patterns[6].replace(result) { match -> match.groupValues[1] + replacement + match.groupValues[2] }
        result = patterns[7].replace(result) { match ->
            val prefix = match.value.substringBefore('=').substringBefore(':').trim()
            val sep = if (match.value.contains('=')) "=" else ":"
            "$prefix$sep$replacement"
        }
        result = patterns[8].replace(result) { match ->
            val prefix = match.value.substringBefore('=').substringBefore(':').trim()
            val sep = if (match.value.contains('=')) "=" else ":"
            "$prefix$sep$replacement"
        }
        return result
    }

    fun redactMap(values: Map<String, String>): Map<String, String> =
        values.mapValues { (key, value) ->
            if (key.contains("key", ignoreCase = true) ||
                key.contains("token", ignoreCase = true) ||
                key.contains("auth", ignoreCase = true) ||
                key.contains("secret", ignoreCase = true) ||
                key.contains("password", ignoreCase = true)
            ) {
                REPLACEMENT
            } else {
                redact(value)
            }
        }
}
