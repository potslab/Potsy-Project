package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.NetworkCallRecord
import com.potslab.potsy.core.contracts.NetworkLogSink
import com.potslab.potsy.core.database.dao.NetworkLogDao
import com.potslab.potsy.core.database.entity.NetworkLogEntity
import com.potslab.potsy.core.model.LlmProviderConfig
import com.potslab.potsy.core.model.ModelLayer
import com.potslab.potsy.core.security.SafeStorage
import com.potslab.potsy.core.security.SecretRedactor
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import okhttp3.Dns
import okhttp3.EventListener
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer

val TEST_API_KEY: String = listOf("sk", "-", "testkey", "1234567890").joinToString("")

fun testOkHttpClient(
    eventListener: EventListener? = null,
    dns: Dns? = null,
): OkHttpClient {
    val builder = OkHttpClient.Builder()
    if (eventListener != null) builder.eventListener(eventListener)
    if (dns != null) builder.dns(dns)
    return builder.build()
}

class RecordingNetworkLogSink : NetworkLogSink {
    val records: MutableList<NetworkCallRecord> = mutableListOf()

    override suspend fun record(record: NetworkCallRecord) {
        records += record
    }
}

class FixedSafeStorage(
    private val values: MutableMap<String, String> = mutableMapOf(),
) : SafeStorage {
    override fun observe(key: String): Flow<String?> = flowOf(values[key])

    override suspend fun get(key: String): String? = values[key]

    override suspend fun put(key: String, value: String) {
        values[key] = value
    }

    override suspend fun remove(key: String) {
        values.remove(key)
    }
}

class FakeNetworkLogDao : NetworkLogDao {
    val inserted: MutableList<NetworkLogEntity> = mutableListOf()

    override suspend fun insert(entry: NetworkLogEntity) {
        inserted += entry
    }

    override suspend fun insertAll(entries: List<NetworkLogEntity>) {
        inserted += entries
    }

    override fun observeRecent(limit: Int): Flow<List<NetworkLogEntity>> =
        flowOf(inserted.sortedByDescending { it.timestamp }.take(limit))

    override suspend fun clear() {
        inserted.clear()
    }

    override suspend fun pruneTo(limit: Int) {
        val keep = inserted.sortedByDescending { it.timestamp }.take(limit).toSet()
        inserted.removeAll { it !in keep }
    }

    override suspend fun count(): Int = inserted.size
}

class TestEnv(
    val server: MockWebServer,
    val sink: RecordingNetworkLogSink = RecordingNetworkLogSink(),
    val clock: FixedClockProvider = FixedClockProvider(1_000L),
    val store: InMemoryAiProviderConfigStore = InMemoryAiProviderConfigStore(),
    val redactor: SecretRedactor = SecretRedactor.Default,
    val safeStorage: FixedSafeStorage = FixedSafeStorage(),
    eventListener: EventListener? = null,
    dns: Dns? = null,
    val timeoutSec: Int = 5,
) {
    val okHttp: OkHttpClient = testOkHttpClient(eventListener, dns)
    val gate: NetworkGate = NetworkGate(StoreNetworkPolicy(store), sink, clock, redactor)
    val client: OpenAiCompatibleClient =
        OpenAiCompatibleClient(
            httpClient = okHttp,
            networkGate = gate,
            redactor = redactor,
            safeStorage = safeStorage,
            clock = clock,
            dispatchers = AppDispatchers,
        )
    val baseUrl: String = server.url("/v1").toString()

    fun llmConfig(
        model: String = "gpt-4o-mini",
        baseUrl: String = this.baseUrl,
        apiKey: String = TEST_API_KEY,
        headers: Map<String, String> = emptyMap(),
        timeoutSec: Int = this.timeoutSec,
        temperature: Float = 0.4f,
        maxTokens: Int = 256,
    ): LlmProviderConfig =
        LlmProviderConfig(
            providerId = "openai",
            providerName = "OpenAI Test",
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            temperature = temperature,
            maxTokens = maxTokens,
            headers = headers,
            timeoutSec = timeoutSec,
        )

    fun embeddingConfig(
        model: String = "text-embedding-3-small",
        baseUrl: String = this.baseUrl,
        apiKey: String = TEST_API_KEY,
    ): LlmProviderConfig =
        LlmProviderConfig(
            providerId = "openai",
            providerName = "OpenAI Test",
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            layer = ModelLayer.EMBEDDINGS,
        )

    fun sttConfig(
        model: String = "whisper-1",
        baseUrl: String = this.baseUrl,
        apiKey: String = TEST_API_KEY,
    ): LlmProviderConfig =
        LlmProviderConfig(
            providerId = "openai",
            providerName = "OpenAI Test",
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            layer = ModelLayer.STT,
        )

    fun ttsConfig(
        model: String = "tts-1",
        baseUrl: String = this.baseUrl,
        apiKey: String = TEST_API_KEY,
    ): LlmProviderConfig =
        LlmProviderConfig(
            providerId = "openai",
            providerName = "OpenAI Test",
            baseUrl = baseUrl,
            apiKey = apiKey,
            model = model,
            layer = ModelLayer.TTS,
        )
}
