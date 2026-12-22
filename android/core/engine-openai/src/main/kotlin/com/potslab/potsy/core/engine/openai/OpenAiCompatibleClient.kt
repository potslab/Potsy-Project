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
import java.util.concurrent.atomic.AtomicReference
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

/** Лимит ручных редиректов: один исходный запрос + до 5 переходов по 3xx. */
private const val MAX_REDIRECTS = 5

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
 * - Авто-редиректы OkHttp отключены: 3xx обрабатываются вручную, каждый хоп повторно проходит
 *   [NetworkGate] и пишется в журнал; кросс-origin хоп не пересылает `Authorization` и
 *   кастомные заголовки (лимит — [MAX_REDIRECTS] переходов).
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
        var url = buildUrl(endpoint, path)
        var currentMethod = method.uppercase()
        var currentBody = body
        var includeSensitive = true
        var redirects = 0
        val key = resolveApiKey(endpoint)
        while (true) {
            // Гейт проверяется на КАЖДЫЙ хоп: авто-редиректы OkHttp отключены в newHttpCall.
            networkGate.ensureAllowed(url, currentMethod, endpoint.providerId, purpose)
            val request = buildRequest(endpoint, url, currentMethod, currentBody, key, includeSensitive)
            val call = newHttpCall(endpoint, request)
            val start = clock.nowMillis()
            val bytesOut = currentBody?.contentLength()?.takeIf { it >= 0 } ?: 0L
            val raw = try {
                call.awaitRaw()
            } catch (e: CancellationException) {
                call.cancel()
                throw e
            } catch (e: IOException) {
                recordFailure(url, currentMethod, bytesOut, null, endpoint, purpose, start)
                throw failureException(e, key, endpoint.timeoutSec, url)
            }
            val latency = clock.nowMillis() - start
            networkGate.record(
                NetworkCallRecord(
                    method = currentMethod,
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
            val redirectUrl = if (isRedirect(raw.code)) redirectTarget(url, raw.location) else null
            if (redirectUrl != null) {
                if (redirects >= MAX_REDIRECTS) {
                    throw OpenAiHttpException(raw.code, "Слишком много редиректов (лимит $MAX_REDIRECTS)")
                }
                val next = redirectRequest(raw.code, currentMethod, currentBody)
                    ?: throw OpenAiHttpException(raw.code, "Редирект ${raw.code} требует повтора неповторяемого тела запроса")
                includeSensitive = includeSensitive && sameOrigin(url, redirectUrl)
                url = redirectUrl
                currentMethod = next.first
                currentBody = next.second
                redirects++
                continue
            }
            if (raw.code !in 200..299) {
                throw OpenAiHttpException(
                    raw.code,
                    errorMessage(raw.code, raw.message, raw.bytes.decodeToString(), key),
                )
            }
            return OpenAiHttpResponse(raw.code, raw.contentType, raw.bytes)
        }
    }

    private data class RawHttp(
        val code: Int,
        val message: String,
        val contentType: String,
        val bytes: ByteArray,
        val location: String?,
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
                            val location = response.header("Location")
                            val bytes = response.use { it.body?.bytes() ?: ByteArray(0) }
                            if (continuation.isActive) {
                                continuation.resume(RawHttp(code, message, contentType, bytes, location))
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
        val key = resolveApiKey(endpoint)
        val activeCall = AtomicReference<Call?>(null)
        val reader = launch(dispatchers.io) {
            var url = buildUrl(endpoint, path)
            var currentMethod = method.uppercase()
            var currentBody = body
            var includeSensitive = true
            var redirects = 0
            var recorded = false
            var lastStatus: Int? = null
            var call: Call? = null
            var hopStart = 0L
            var bytesOut = 0L
            try {
                val response: Response
                while (true) {
                    // Гейт проверяется на КАЖДЫЙ хоп: авто-редиректы OkHttp отключены в newHttpCall.
                    networkGate.ensureAllowed(url, currentMethod, endpoint.providerId, purpose)
                    val request = buildRequest(endpoint, url, currentMethod, currentBody, key, includeSensitive)
                    val hopCall = newHttpCall(endpoint, request)
                    call = hopCall
                    activeCall.set(hopCall)
                    recorded = false
                    lastStatus = null
                    hopStart = clock.nowMillis()
                    bytesOut = currentBody?.contentLength()?.takeIf { it >= 0 } ?: 0L
                    val hopResponse = hopCall.execute()
                    val latency = clock.nowMillis() - hopStart
                    lastStatus = hopResponse.code
                    networkGate.record(
                        NetworkCallRecord(
                            method = currentMethod,
                            host = url.host,
                            path = url.encodedPath,
                            status = hopResponse.code,
                            latencyMs = latency,
                            blocked = false,
                            timestamp = clock.nowMillis(),
                            provider = endpoint.providerId,
                            purpose = purpose,
                            bytesOut = bytesOut,
                        )
                    )
                    recorded = true
                    val hopCode = hopResponse.code
                    val redirectUrl =
                        if (isRedirect(hopCode)) redirectTarget(url, hopResponse.header("Location")) else null
                    if (redirectUrl != null) {
                        hopResponse.close()
                        if (redirects >= MAX_REDIRECTS) {
                            throw OpenAiHttpException(hopCode, "Слишком много редиректов (лимит $MAX_REDIRECTS)")
                        }
                        val next = redirectRequest(hopCode, currentMethod, currentBody)
                            ?: throw OpenAiHttpException(hopCode, "Редирект $hopCode требует повтора неповторяемого тела запроса")
                        includeSensitive = includeSensitive && sameOrigin(url, redirectUrl)
                        url = redirectUrl
                        currentMethod = next.first
                        currentBody = next.second
                        redirects++
                        continue
                    }
                    response = hopResponse
                    break
                }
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
                call?.cancel()
                throw e
            } catch (e: BlockedByAirGapException) {
                close(e)
            } catch (e: OpenAiHttpException) {
                close(e)
            } catch (e: Throwable) {
                if (!recorded) {
                    recordFailure(url, currentMethod, bytesOut, lastStatus, endpoint, purpose, hopStart)
                }
                close(failureException(e, key, endpoint.timeoutSec, url))
            }
        }
        awaitClose {
            activeCall.get()?.cancel()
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
        includeSensitive: Boolean = true,
    ): Request {
        val builder = Request.Builder().url(url).method(method, body)
        if (includeSensitive) {
            endpoint.headers.forEach { (name, value) ->
                if (name.isNotBlank()) builder.header(name, value)
            }
            val hasAuth = endpoint.headers.keys.any { it.equals("Authorization", ignoreCase = true) }
            if (!hasAuth && key.isNotBlank()) builder.header("Authorization", "Bearer $key")
        }
        val hasAccept = includeSensitive && endpoint.headers.keys.any { it.equals("Accept", ignoreCase = true) }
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
            // Редиректы — вручную в execute/stream, чтобы каждый хоп прошёл NetworkGate и network_log.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        return client.newCall(request)
    }

    private suspend fun recordFailure(
        url: HttpUrl,
        method: String,
        bytesOut: Long,
        status: Int?,
        endpoint: OpenAiEndpoint,
        purpose: String,
        start: Long,
    ) {
        runCatching {
            networkGate.record(
                NetworkCallRecord(
                    method = method,
                    host = url.host,
                    path = url.encodedPath,
                    status = status,
                    latencyMs = clock.nowMillis() - start,
                    blocked = false,
                    timestamp = clock.nowMillis(),
                    provider = endpoint.providerId,
                    purpose = purpose,
                    bytesOut = bytesOut,
                )
            )
        }
    }

    private fun isRedirect(code: Int): Boolean =
        code == 301 || code == 302 || code == 303 || code == 307 || code == 308

    private fun sameOrigin(a: HttpUrl, b: HttpUrl): Boolean =
        a.scheme == b.scheme && a.host == b.host && a.port == b.port

    /** Абсолютный http(s)-адрес следующего хопа; null — редирект невалиден/отсутствует. */
    private fun redirectTarget(currentUrl: HttpUrl, location: String?): HttpUrl? {
        val raw = location?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val resolved = currentUrl.resolve(raw) ?: return null
        if (resolved.scheme != "http" && resolved.scheme != "https") return null
        return resolved
    }

    /** Метод и тело следующего хопа по RFC 9110; null — тело неповторяемо. */
    private fun redirectRequest(
        status: Int,
        method: String,
        body: RequestBody?,
    ): Pair<String, RequestBody?>? = when (status) {
        303 -> (if (method == "HEAD") "HEAD" else "GET") to null
        301, 302 -> if (method == "POST") "GET" to null else method to body
        else -> if (body != null && body.isOneShot()) null else method to body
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
