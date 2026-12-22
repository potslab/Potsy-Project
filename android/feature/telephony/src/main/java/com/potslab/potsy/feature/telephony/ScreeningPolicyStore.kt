package com.potslab.potsy.feature.telephony

import android.content.Context

/** Хранилище локальных правил скрининга (списки/неизвестные номера): prod — SharedPreferences, demo/тесты — память. */
interface ScreeningPolicyStorage {
    fun load(): ScreeningPolicy

    fun save(policy: ScreeningPolicy)
}

/** Кодирование/декодирование полей политики скрининга — чистая логика для тестов. */
object ScreeningPolicyCodec {
    fun encodeList(numbers: Set<String>): String = numbers.joinToString(",")

    fun decodeList(raw: String?): Set<String> =
        raw.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    fun decodeUnknown(raw: String?): UnknownCallerPolicy =
        runCatching { UnknownCallerPolicy.valueOf(raw.orEmpty()) }.getOrDefault(UnknownCallerPolicy.ALLOW)
}

/** Хранение локальных правил скрининга (списки/неизвестные номера) в SharedPreferences. */
class ScreeningPolicyStore(context: Context) : ScreeningPolicyStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun load(): ScreeningPolicy =
        ScreeningPolicy(
            blacklist = ScreeningPolicyCodec.decodeList(prefs.getString(KEY_BLACKLIST, "")),
            whitelist = ScreeningPolicyCodec.decodeList(prefs.getString(KEY_WHITELIST, "")),
            unknownCallerPolicy = ScreeningPolicyCodec.decodeUnknown(prefs.getString(KEY_UNKNOWN, null)),
        )

    override fun save(policy: ScreeningPolicy) {
        prefs.edit()
            .putString(KEY_BLACKLIST, ScreeningPolicyCodec.encodeList(policy.blacklist))
            .putString(KEY_WHITELIST, ScreeningPolicyCodec.encodeList(policy.whitelist))
            .putString(KEY_UNKNOWN, policy.unknownCallerPolicy.name)
            .apply()
    }

    companion object {
        const val PREFS_NAME = "potsy_screening_policy"
        private const val KEY_BLACKLIST = "blacklist"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_UNKNOWN = "unknown_policy"
    }
}

/** In-memory хранилище политики для demo/тестов. */
class InMemoryScreeningPolicyStorage(initial: ScreeningPolicy = ScreeningPolicy()) : ScreeningPolicyStorage {
    private var current = initial

    override fun load(): ScreeningPolicy = current

    override fun save(policy: ScreeningPolicy) {
        current = policy
    }
}
