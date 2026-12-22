package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.SecretPatterns
import com.potslab.potsy.core.common.SystemClockProvider
import com.potslab.potsy.core.contracts.NetworkCallRecord
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.security.SafeStorage
import com.potslab.potsy.core.security.SecretRedactor
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response

internal val OpenAiJsonMediaType = "application/json; charset=utf-8".toMediaType()

/** Параметры подключения OpenAI-compatible провайдера. */
data class OpenAiEndpoint(
    val baseUrl: String,
    val apiKey: String = "",
    val providerId: String = "",
    val providerName: String = "",
    val headers: Map<String, String> = emptyMap(),
    val timeoutSec: Int = 60,
    val layer: ModelLayer? = null,
) {
    companion object {
        fun from(config: LlmProviderConfig): OpenAiEndpoint =
            OpenAiEndpoint(
                baseUrl = config.baseUrl,
                apiKey = config.apiKey,
                providerId = config.providerId,
                providerName = config.providerName,
                headers = config.headers,
                timeoutSec = config.timeoutSec,
                layer = config.layer,
            )

        fun from(provider: OpenAiProvider): OpenAiEndpoint =
            OpenAiEndpoint(
                baseUrl = provider.baseUrl,
                apiKey = provider.apiKey,
                providerId = provider.id,
                providerName = provider.name,
                headers = provider.headers,
                timeoutSec = provider.timeoutSec,
            )
    }
}

data class OpenAiHttpResponse(
    val status: Int,
    val contentType: String,
    val bytes: ByteArray,
) {
    fun bodyText(): String = bytes.decodeToString()
}

sealed class OpenAiStreamItem {
    data class SseData(val data: String) : OpenAiStreamItem()

    data class JsonBody(val text: String) : OpenAiStreamItem()
}

class OpenAiHttpException(val status: Int, message: String) : IOException(message)

class OpenAiConfigurationException(message: String) : IllegalStateException(message)

class OpenAiParseException(message: String) : IOException(message)

/**
 * HTTP-клиент OpenAI-compatible провайдеров (только OkHttp).
 *
 * - Нормализует `baseUrl` (`host` → `https://host/v1`).
 * - Подставляет `Authorization: Bearer` из конфига или `SafeStorage`, кастомные заголовки,
 *   применяет `timeoutSec` на connect/read/write.
 * - Каждый вызов проходит через [NetworkGate] (Air-Gap, `network_log`).
 * - Отмена корутины отменяет OkHttp `Call` (закрывает соединение).
 * - Ключи и заголовки не логируются; все тексты ошибок проходят [SecretRedactor].
 */
class OpenAiCompatibleClient(
    private val httpClient: OkHttpClient,
    private val networkGate: NetworkGate,
    private val redactor: SecretRedactor = SecretRedactor.Default,
    private val safeStorage: SafeStorage? = null,
    private val clock: ClockProvider = SystemClockProvider,
    private val dispatchers: DispatcherProvider = AppDispatchers,
) {
    fun normalizeBaseUrl(raw: String): String {
        var url = raw.trim()
        if (url.isEmpty()) return ""
        if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
            url = "https://$url"
        }
        val parsed = url.toHttpUrlOrNull() ?: return url.trimEnd('/')
        val path = parsed.encodedPath.trimEnd('/')
        val normalizedPath = if (path.isEmpty()) "/v1" else path
        return parsed.newBuilder()
            .encodedPath(normalizedPath)
            .query(null)
            .fragment(null)
            .build()
            .toString()
            .trimEnd('/')
    }

    suspend fun resolveApiKey(endpoint: OpenAiEndpoint): String {
        if (endpoint.apiKey.isNotBlank()) return endpoint.apiKey
        val storage = safeStorage ?: return ""
        val id = endpoint.providerId
        if (id.isBlank()) return ""
        val layerPrefix = when (endpoint.layer) {
            ModelLayer.LLM -> "llm"
            ModelLayer.EMBEDDINGS -> "embeddings"
            ModelLayer.STT -> "stt"
            ModelLayer.TTS -> "tts"
            null -> null
        }
        val keys = buildList {
            add("provider.$id.apiKey")
            if (layerPrefix != null) add("$layerPrefix.$id.apiKey")
            add("llm.$id.apiKey")
        }
        for (key in keys) {
            val value = storage.get(key)
            if (!value.isNullOrBlank()) return value
        }
        return ""
    }

    /** Редакция секретов: точное значение ключа + шаблоны [SecretPatterns]. */
    fun redact(text: String, secret: String? = null): String {
        var result = text
        if (!secret.isNullOrBlank()) result = result.replace(secret, SecretPatterns.REPLACEMENT)
        return redactor.redact(result)
    }

    suspend fun execute(
        endpoint: OpenAiEndpoint,
        method: String,
        path: String,
        body: RequestBody? = null,
        purpose: String,
    ): OpenAiHttpResponse {
        val url = buildUrl(endpoint, path)
        val upperMethod = method.uppercase()
        networkGate.ensureAllowed(url, upperMethod, endpoint.providerId, purpose)
        val key = resolveApiKey(endpoint)
        val request = buildRequest(endpoint, url, upperMethod, body, key)
        val call = newHttpCall(endpoint, request)
        val start = clock.nowMillis()
        val bytesOut = body?.contentLength()?.takeIf { it >= 0 } ?: 0L
        return try {
            val raw = call.awaitRaw()
            val latency = clock.nowMillis() - start
            networkGate.record(
                NetworkCallRecord(
                    method = upperMethod,
                    host = url.host,
                    path = url.encodedPath,
                    status = raw.code,
                    latencyMs = latency,
                    blocked = false,
                    timestamp = clock.nowMillis(),
                    provider = endpoint.providerId,
                    purpose = purpose,
                    bytesOut = bytesOut,
                    bytesIn = raw.bytes.size.toLong(),
                )
            )
            if (raw.code !in 200..299) {
                throw OpenAiHttpException(
                    raw.code,
                    errorMessage(raw.code, raw.message, raw.bytes.decodeToString(), key),
                )
            }
            OpenAiHttpResponse(raw.code, raw.contentType, raw.bytes)
        } catch (e: CancellationException) {
            call.cancel()
            throw e
        } catch (e: OpenAiHttpException) {
            throw e
        } catch (e: IOException) {
            val latency = clock.nowMillis() - start
            runCatching {
                networkGate.record(
                    NetworkCallRecord(
                        method = upperMethod,
                        host = url.host,
                        path = url.encodedPath,
                        status = null,
                        latencyMs = latency,
                        blocked = false,
                        timestamp = clock.nowMillis(),
                        provider = endpoint.providerId,
                        purpose = purpose,
                        bytesOut = bytesOut,
                    )
                )
            }
            throw failureException(e, key, endpoint.timeoutSec, url)
        }
    }

    private data class RawHttp(
        val code: Int,
        val message: String,
        val contentType: String,
        val bytes: ByteArray,
    )

    private suspend fun Call.awaitRaw(): RawHttp =
        suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { runCatching { cancel() } }
            enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }

                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val code = response.code
                            val message = response.message
                            val contentType = response.header("Content-Type").orEmpty()
                            val bytes = response.use { it.body?.bytes() ?: ByteArray(0) }
                            if (continuation.isActive) {
                                continuation.resume(RawHttp(code, message, contentType, bytes))
                            }
                        } catch (e: IOException) {
                            if (continuation.isActive) continuation.resumeWithException(e)
                        }
                    }
                }
            )
        }

    /**
     * Потоковый запрос: SSE-строки `data:` либо целое JSON-тело (если сервер игнорирует stream).
     * Отмена коллектора вызывает `call.cancel()` и закрывает соединение.
     */
    fun stream(
        endpoint: OpenAiEndpoint,
        method: String,
        path: String,
        body: RequestBody? = null,
        purpose: String,
    ): Flow<OpenAiStreamItem> = channelFlow {
        val url = buildUrl(endpoint, path)
        val upperMethod = method.uppercase()
        networkGate.ensureAllowed(url, upperMethod, endpoint.providerId, purpose)
        val key = resolveApiKey(endpoint)
        val request = buildRequest(endpoint, url, upperMethod, body, key)
        val call = newHttpCall(endpoint, request)
        val start = clock.nowMillis()
        val bytesOut = body?.contentLength()?.takeIf { it >= 0 } ?: 0L
        val reader = launch(dispatchers.io) {
            var recorded = false
            var status: Int? = null
            try {
                val response = call.execute()
                status = response.code
                val latency = clock.nowMillis() - start
                networkGate.record(
                    NetworkCallRecord(
                        method = upperMethod,
                        host = url.host,
                        path = url.encodedPath,
                        status = response.code,
                        latencyMs = latency,
                        blocked = false,
                        timestamp = clock.nowMillis(),
                        provider = endpoint.providerId,
                        purpose = purpose,
                        bytesOut = bytesOut,
                    )
                )
                recorded = true
                try {
                    if (!response.isSuccessful) {
                        val errorText = response.body?.string().orEmpty()
                        close(
                            OpenAiHttpException(
                                response.code,
                                errorMessage(response.code, response.message, errorText, key),
                            )
                        )
                    } else {
                        val contentType = response.header("Content-Type").orEmpty()
                        val responseBody = response.body
                        if (responseBody == null) {
                            close(IOException("Пустой ответ провайдера"))
                        } else if (contentType.contains("text/event-stream", ignoreCase = true)) {
                            val source = responseBody.source()
                            while (isActive) {
                                val line = source.readUtf8Line() ?: break
                                val trimmed = line.trim()
                                if (!trimmed.startsWith("data:")) continue
                                val data = trimmed.removePrefix("data:").trim()
                                send(OpenAiStreamItem.SseData(data))
                                if (data == "[DONE]") break
                            }
                            close()
                        } else {
                            send(OpenAiStreamItem.JsonBody(responseBody.string()))
                            close()
                        }
                    }
                } finally {
                    response.close()
                }
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            } catch (e: Throwable) {
                if (!recorded) {
                    val latency = clock.nowMillis() - start
                    runCatching {
                        networkGate.record(
                            NetworkCallRecord(
                                method = upperMethod,
                                host = url.host,
                                path = url.encodedPath,
                                status = status,
                                latencyMs = latency,
                                blocked = false,
                                timestamp = clock.nowMillis(),
                                provider = endpoint.providerId,
                                purpose = purpose,
                                bytesOut = bytesOut,
                            )
                        )
                    }
                }
                close(failureException(e, key, endpoint.timeoutSec, url))
            }
        }
        awaitClose {
            call.cancel()
            reader.cancel()
        }
    }

    private fun buildUrl(endpoint: OpenAiEndpoint, path: String): HttpUrl {
        val base = normalizeBaseUrl(endpoint.baseUrl)
        if (base.isEmpty()) throw OpenAiConfigurationException("Провайдер не настроен: пустой baseUrl")
        val suffix = if (path.startsWith("/")) path else "/$path"
        return (base + suffix).toHttpUrlOrNull()
            ?: throw OpenAiConfigurationException("Некорректный baseUrl: $base")
    }

    private suspend fun buildRequest(
        endpoint: OpenAiEndpoint,
        url: HttpUrl,
        method: String,
        body: RequestBody?,
        key: String,
    ): Request {
        val builder = Request.Builder().url(url).method(method, body)
        endpoint.headers.forEach { (name, value) ->
            if (name.isNotBlank()) builder.header(name, value)
        }
        val hasAuth = endpoint.headers.keys.any { it.equals("Authorization", ignoreCase = true) }
        if (!hasAuth && key.isNotBlank()) builder.header("Authorization", "Bearer $key")
        val hasAccept = endpoint.headers.keys.any { it.equals("Accept", ignoreCase = true) }
        if (!hasAccept) builder.header("Accept", "application/json")
        return builder.build()
    }

    private fun newHttpCall(endpoint: OpenAiEndpoint, request: Request): Call {
        val timeout = endpoint.timeoutSec.coerceAtLeast(1).toLong()
        val client = httpClient.newBuilder()
            .connectTimeout(timeout, TimeUnit.SECONDS)
            .readTimeout(timeout, TimeUnit.SECONDS)
            .writeTimeout(timeout, TimeUnit.SECONDS)
            .callTimeout(0, TimeUnit.SECONDS)
            .build()
        return client.newCall(request)
    }

    private fun errorMessage(code: Int, message: String, body: String, key: String): String {
        val snippet = redact(body.trim().take(400), key)
        val reason = when {
            snippet.isNotEmpty() -> snippet
            message.isNotBlank() -> message
            else -> "ошибка провайдера"
        }
        val statusText = "HTTP $code" + if (message.isNotBlank()) " $message" else ""
        return "$statusText: $reason"
    }

    private fun failureException(e: Throwable, key: String, timeoutSec: Int, url: HttpUrl): IOException {
        val timeout = e is SocketTimeoutException || e.message?.contains("timeout", ignoreCase = true) == true
        return if (timeout) {
            IOException("Таймаут запроса (${url.host}, $timeoutSec с)", e)
        } else {
            IOException("Сетевая ошибка: ${e.javaClass.simpleName}: ${redact(e.message.orEmpty(), key)}", e)
        }
    }
}
