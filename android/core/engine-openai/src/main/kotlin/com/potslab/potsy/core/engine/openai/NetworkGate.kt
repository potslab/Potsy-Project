package com.potslab.potsy.core.engine.openai

import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.SystemClockProvider
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.NetworkCallRecord
import com.potslab.potsy.core.contracts.NetworkLogSink
import com.potslab.potsy.core.contracts.NetworkPolicy
import com.potslab.potsy.core.database.dao.NetworkLogDao
import com.potslab.potsy.core.database.entity.NetworkLogEntity
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.security.SecretRedactor
import java.io.IOException
import java.util.UUID
import okhttp3.HttpUrl

/** Область адреса: loopback разрешён всегда, LAN — только явно, интернет — блокируется Air-Gap. */
enum class HostScope { LOOPBACK, LAN, EXTERNAL }

/** Air-Gap запретил исходящий запрос: HTTP-вызов не выполнялся (docs/09 §2). */
class BlockedByAirGapException(
    val host: String,
    val path: String = "",
) : IOException("Air-Gap: запрос заблокирован ($host)")

/** Адаптер [AiProviderConfigStore] в [NetworkPolicy]: профиль AIR_GAP равен включённому Air-Gap. */
class StoreNetworkPolicy(
    private val store: AiProviderConfigStore,
) : NetworkPolicy {
    override suspend fun isAirGapEnabled(): Boolean =
        store.airGapEnabled() || store.routingProfile() == RoutingProfile.AIR_GAP

    override suspend fun isLanAllowed(host: String): Boolean =
        store.lanAllowedFor(host)
}

/**
 * Сетевой шлюз Air-Gap (docs/09 §2): проверяется ДО создания HTTP-запроса.
 *
 * Инвариант: при активном Air-Gap (`airGap == true` или `routingProfile == AIR_GAP`) не
 * выполняется ни один вызов за пределы loopback. LAN-адреса (RFC1918) считаются внешними,
 * пока пользователь явно не пометил хост как локальный LAN-провайдер (для MVP — блок).
 * Каждый вызов (разрешённый, заблокированный, сбой) пишется в [NetworkLogSink] с путём без
 * query-параметров и отредактированными секретами.
 */
class NetworkGate(
    private val policy: NetworkPolicy,
    private val sink: NetworkLogSink,
    private val clock: ClockProvider = SystemClockProvider,
    private val redactor: SecretRedactor = SecretRedactor.Default,
) {
    suspend fun isBlocked(host: String): Boolean {
        if (!policy.isAirGapEnabled()) return false
        val normalized = host.trim().lowercase()
        return when (classifyHost(normalized)) {
            HostScope.LOOPBACK -> false
            HostScope.LAN -> !policy.isLanAllowed(normalized)
            HostScope.EXTERNAL -> true
        }
    }

    suspend fun ensureAllowed(
        url: HttpUrl,
        method: String,
        provider: String = "",
        purpose: String = "",
    ) {
        if (!isBlocked(url.host)) return
        val safePath = sanitizePath(url)
        sink.record(
            NetworkCallRecord(
                method = method.uppercase(),
                host = redactor.redact(url.host),
                path = safePath,
                status = null,
                latencyMs = 0,
                blocked = true,
                timestamp = clock.nowMillis(),
                provider = redactor.redact(provider),
                purpose = redactor.redact(purpose),
            )
        )
        throw BlockedByAirGapException(url.host, safePath)
    }

    suspend fun record(record: NetworkCallRecord) {
        sink.record(
            record.copy(
                method = record.method.uppercase(),
                host = redactor.redact(record.host),
                path = redactor.redact(stripQuery(record.path)),
                provider = redactor.redact(record.provider),
                purpose = redactor.redact(record.purpose),
                timestamp = if (record.timestamp > 0) record.timestamp else clock.nowMillis(),
            )
        )
    }

    fun sanitizePath(url: HttpUrl): String =
        redactor.redact(stripQuery(url.encodedPath.ifBlank { "/" }))

    companion object {
        fun stripQuery(path: String): String = path.substringBefore('?').substringBefore('#')

        fun classifyHost(host: String): HostScope {
            val raw = host.trim().lowercase().trimEnd('.')
            val h = raw.removePrefix("[").removeSuffix("]")
            if (h.isEmpty()) return HostScope.EXTERNAL
            if (h == "localhost" || h.endsWith(".localhost")) return HostScope.LOOPBACK
            if (h == "::1" || h == "0:0:0:0:0:0:0:1" || h == "::ffff:127.0.0.1") return HostScope.LOOPBACK
            val octets = parseIpv4(h)
            if (octets != null) {
                val a = octets[0]
                val b = octets[1]
                return when {
                    a == 127 -> HostScope.LOOPBACK
                    a == 10 -> HostScope.LAN
                    a == 172 && b in 16..31 -> HostScope.LAN
                    a == 192 && b == 168 -> HostScope.LAN
                    a == 169 && b == 254 -> HostScope.LAN
                    else -> HostScope.EXTERNAL
                }
            }
            if (h.contains(':')) {
                // IPv6: fe80::/10 (link-local) и fc00::/7 (ULA) — локальная сеть.
                if (h.startsWith("fe8") || h.startsWith("fe9") || h.startsWith("fea") || h.startsWith("feb")) {
                    return HostScope.LAN
                }
                if (h.startsWith("fc") || h.startsWith("fd")) return HostScope.LAN
            }
            return HostScope.EXTERNAL
        }

        private fun parseIpv4(host: String): IntArray? {
            val parts = host.split('.')
            if (parts.size != 4) return null
            val octets = IntArray(4)
            for (i in 0 until 4) {
                val part = parts[i]
                if (part.isEmpty() || part.length > 3 || part.any { !it.isDigit() }) return null
                val value = part.toIntOrNull() ?: return null
                if (value !in 0..255) return null
                octets[i] = value
            }
            return octets
        }
    }
}

/** Реализация [NetworkLogSink] поверх Room `network_log` DAO. */
class RoomNetworkLogSink(
    private val dao: NetworkLogDao,
    private val clock: ClockProvider = SystemClockProvider,
    private val redactor: SecretRedactor = SecretRedactor.Default,
    private val idFactory: () -> String = { UUID.randomUUID().toString() },
) : NetworkLogSink {
    override suspend fun record(record: NetworkCallRecord) {
        val timestamp = if (record.timestamp > 0) record.timestamp else clock.nowMillis()
        val safePath = redactor.redact(NetworkGate.stripQuery(record.path))
        val safeHost = redactor.redact(record.host)
        dao.insert(
            NetworkLogEntity(
                id = "nl_${timestamp}_${idFactory()}",
                timestamp = timestamp,
                host = safeHost,
                method = record.method.uppercase(),
                path = safePath,
                provider = redactor.redact(record.provider),
                bytesOut = record.bytesOut.coerceAtLeast(0),
                bytesIn = record.bytesIn.coerceAtLeast(0),
                blockedByAirGap = record.blocked,
                purpose = redactor.redact(record.purpose),
            )
        )
        dao.pruneTo(MAX_LOG_ENTRIES)
    }

    companion object {
        const val MAX_LOG_ENTRIES = 1000
    }
}
