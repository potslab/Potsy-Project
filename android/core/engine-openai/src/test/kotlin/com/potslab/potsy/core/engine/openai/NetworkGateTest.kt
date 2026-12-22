package com.potslab.potsy.core.engine.openai

import com.google.common.truth.Truth.assertThat
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.contracts.NetworkCallRecord
import com.potslab.potsy.core.contracts.NetworkLogSink
import com.potslab.potsy.core.contracts.NetworkPolicy
import com.potslab.potsy.core.model.RoutingProfile
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test

class NetworkGateTest {
    private class Policy(
        var airGap: Boolean,
        var lanAllowed: Set<String> = emptySet(),
    ) : NetworkPolicy {
        override suspend fun isAirGapEnabled(): Boolean = airGap

        override suspend fun isLanAllowed(host: String): Boolean = host in lanAllowed
    }

    private class CollectingSink : NetworkLogSink {
        val records: MutableList<NetworkCallRecord> = mutableListOf()

        override suspend fun record(record: NetworkCallRecord) {
            records += record
        }
    }

    @Test
    fun `classifies loopback lan and external hosts`() {
        assertThat(NetworkGate.classifyHost("localhost")).isEqualTo(HostScope.LOOPBACK)
        assertThat(NetworkGate.classifyHost("127.0.0.1")).isEqualTo(HostScope.LOOPBACK)
        assertThat(NetworkGate.classifyHost("127.8.9.10")).isEqualTo(HostScope.LOOPBACK)
        assertThat(NetworkGate.classifyHost("[::1]")).isEqualTo(HostScope.LOOPBACK)
        assertThat(NetworkGate.classifyHost("::1")).isEqualTo(HostScope.LOOPBACK)
        assertThat(NetworkGate.classifyHost("10.0.0.5")).isEqualTo(HostScope.LAN)
        assertThat(NetworkGate.classifyHost("172.16.0.1")).isEqualTo(HostScope.LAN)
        assertThat(NetworkGate.classifyHost("172.31.255.1")).isEqualTo(HostScope.LAN)
        assertThat(NetworkGate.classifyHost("172.32.0.1")).isEqualTo(HostScope.EXTERNAL)
        assertThat(NetworkGate.classifyHost("192.168.1.10")).isEqualTo(HostScope.LAN)
        assertThat(NetworkGate.classifyHost("169.254.1.1")).isEqualTo(HostScope.LAN)
        assertThat(NetworkGate.classifyHost("8.8.8.8")).isEqualTo(HostScope.EXTERNAL)
        assertThat(NetworkGate.classifyHost("api.openai.com")).isEqualTo(HostScope.EXTERNAL)
    }

    @Test
    fun `air gap allows loopback without logging`() = runBlocking {
        val sink = CollectingSink()
        val gate = NetworkGate(Policy(airGap = true), sink, FixedClockProvider(10))
        gate.ensureAllowed("http://127.0.0.1:8765/health".toHttpUrl(), "GET", "local", "health")
        assertThat(sink.records).isEmpty()
    }

    @Test
    fun `air gap blocks external and lan and logs blocked record without query`() = runBlocking {
        val sink = CollectingSink()
        val gate = NetworkGate(Policy(airGap = true), sink, FixedClockProvider(12345))
        val url = "https://api.openai.com/v1/chat/completions?api_key=supersecret123".toHttpUrl()
        val error = runCatching {
            gate.ensureAllowed(url, "post", "openai", "llm.chat")
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(error!!.message).isEqualTo("Air-Gap: запрос заблокирован (api.openai.com)")
        val record = sink.records.single()
        assertThat(record.blocked).isTrue()
        assertThat(record.method).isEqualTo("POST")
        assertThat(record.host).isEqualTo("api.openai.com")
        assertThat(record.path).isEqualTo("/v1/chat/completions")
        assertThat(record.path).doesNotContain("?")
        assertThat(record.status).isNull()
        assertThat(record.latencyMs).isEqualTo(0)
        assertThat(record.timestamp).isEqualTo(12345L)
        assertThat(record.provider).isEqualTo("openai")
        assertThat(record.purpose).isEqualTo("llm.chat")

        val lanError = runCatching {
            gate.ensureAllowed("http://192.168.1.10:1234/v1/models".toHttpUrl(), "GET")
        }.exceptionOrNull()
        assertThat(lanError).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(sink.records).hasSize(2)
        assertThat(sink.records[1].blocked).isTrue()
        assertThat(sink.records[1].host).isEqualTo("192.168.1.10")
    }

    @Test
    fun `air gap off allows external and does not log on check`() = runBlocking {
        val sink = CollectingSink()
        val gate = NetworkGate(Policy(airGap = false), sink, FixedClockProvider(1))
        gate.ensureAllowed("https://api.openai.com/v1/models".toHttpUrl(), "GET", "openai", "llm.models")
        assertThat(sink.records).isEmpty()
    }

    @Test
    fun `lan allowed explicitly passes gate in air gap`() = runBlocking {
        val sink = CollectingSink()
        val gate = NetworkGate(Policy(airGap = true, lanAllowed = setOf("192.168.1.10")), sink, FixedClockProvider(1))
        gate.ensureAllowed("http://192.168.1.10:1234/v1/models".toHttpUrl(), "GET", "lan", "llm.models")
        assertThat(sink.records).isEmpty()
    }

    @Test
    fun `routing profile air gap blocks as air gap`() = runBlocking {
        val store = InMemoryAiProviderConfigStore(
            initialRoutingProfile = RoutingProfile.AIR_GAP,
            initialAirGapEnabled = false,
        )
        val sink = CollectingSink()
        val gate = NetworkGate(StoreNetworkPolicy(store), sink, FixedClockProvider(77))
        val error = runCatching {
            gate.ensureAllowed("https://api.openai.com/v1/models".toHttpUrl(), "GET", "openai", "llm.models")
        }.exceptionOrNull()
        assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
        assertThat(sink.records.single().blocked).isTrue()
        // Профиль сброшен — внешний запрос снова разрешён.
        store.setRoutingProfile(RoutingProfile.HYBRID)
        gate.ensureAllowed("https://api.openai.com/v1/models".toHttpUrl(), "GET", "openai", "llm.models")
        assertThat(sink.records).hasSize(1)
    }

    @Test
    fun `record redacts secret literal in path and host`() = runBlocking {
        val sink = CollectingSink()
        val gate = NetworkGate(Policy(airGap = false), sink, FixedClockProvider(999))
        gate.record(
            NetworkCallRecord(
                method = "get",
                host = "api.example.com",
                path = "/v1/$TEST_API_KEY/foo?token=abc",
                status = 200,
                latencyMs = 5,
                blocked = false,
                timestamp = 0,
                provider = "openai",
                purpose = "llm.chat",
            )
        )
        val record = sink.records.single()
        assertThat(record.path).contains("[REDACTED]")
        assertThat(record.path).doesNotContain(TEST_API_KEY)
        assertThat(record.path).doesNotContain("?")
        assertThat(record.method).isEqualTo("GET")
        assertThat(record.timestamp).isEqualTo(999L)
    }

    @Test
    fun `room network log sink stores fields and redacts path query`() = runBlocking {
        val dao = FakeNetworkLogDao()
        val sink = RoomNetworkLogSink(
            dao = dao,
            clock = FixedClockProvider(12_345L),
            idFactory = { "fixed" },
        )
        sink.record(
            NetworkCallRecord(
                method = "post",
                host = "api.openai.com",
                path = "/v1/chat/completions?api_key=leaksecret123",
                status = 200,
                latencyMs = 42,
                blocked = false,
                timestamp = 0,
                provider = "openai",
                purpose = "llm.chat",
                bytesOut = 10,
                bytesIn = 20,
            )
        )
        sink.record(
            NetworkCallRecord(
                method = "GET",
                host = "api.openai.com",
                path = "/v1/$TEST_API_KEY/models",
                status = null,
                latencyMs = 0,
                blocked = true,
                timestamp = 2000,
                provider = "openai",
                purpose = "llm.models",
            )
        )
        assertThat(dao.inserted).hasSize(2)
        val first = dao.inserted[0]
        assertThat(first.id).isEqualTo("nl_12345_fixed")
        assertThat(first.timestamp).isEqualTo(12_345L)
        assertThat(first.method).isEqualTo("POST")
        assertThat(first.host).isEqualTo("api.openai.com")
        assertThat(first.path).isEqualTo("/v1/chat/completions")
        assertThat(first.provider).isEqualTo("openai")
        assertThat(first.purpose).isEqualTo("llm.chat")
        assertThat(first.bytesOut).isEqualTo(10)
        assertThat(first.bytesIn).isEqualTo(20)
        assertThat(first.blockedByAirGap).isFalse()

        val second = dao.inserted[1]
        assertThat(second.timestamp).isEqualTo(2000L)
        assertThat(second.path).contains("[REDACTED]")
        assertThat(second.path).doesNotContain(TEST_API_KEY)
        assertThat(second.blockedByAirGap).isTrue()
    }

    @Test
    fun `room sink ignores unknown status and writes via room dao contract`() = runBlocking {
        val dao = FakeNetworkLogDao()
        val sink = RoomNetworkLogSink(dao, FixedClockProvider(1), idFactory = { "x" })
        sink.record(NetworkCallRecord(method = "get", host = "127.0.0.1", path = "/health", status = 204, blocked = false, timestamp = 5))
        assertThat(dao.count()).isEqualTo(1)
        assertThat(dao.inserted.single().path).isEqualTo("/health")
        assertThat(dao.inserted.single().timestamp).isEqualTo(5L)
    }

    @Test
    fun `mock server not touched when gate blocks`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val sink = CollectingSink()
            val gate = NetworkGate(Policy(airGap = true), sink, FixedClockProvider(1))
            val url = server.url("/v1/models").newBuilder().host("api.openai.com").build()
            val error = runCatching { gate.ensureAllowed(url, "GET", "openai", "llm.models") }.exceptionOrNull()
            assertThat(error).isInstanceOf(BlockedByAirGapException::class.java)
            assertThat(server.requestCount).isEqualTo(0)
            assertThat(sink.records.single().blocked).isTrue()
        } finally {
            server.shutdown()
        }
    }
}
