package com.potslab.potsy.feature.telephony

import android.content.Context

/** Хранение локальных правил скрининга (списки/неизвестные номера) в SharedPreferences. */
class ScreeningPolicyStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): ScreeningPolicy {
        val unknown =
            runCatching {
                UnknownCallerPolicy.valueOf(prefs.getString(KEY_UNKNOWN, UnknownCallerPolicy.ALLOW.name)!!)
            }.getOrDefault(UnknownCallerPolicy.ALLOW)
        return ScreeningPolicy(
            blacklist = parseList(prefs.getString(KEY_BLACKLIST, "")),
            whitelist = parseList(prefs.getString(KEY_WHITELIST, "")),
            unknownCallerPolicy = unknown,
        )
    }

    fun save(policy: ScreeningPolicy) {
        prefs.edit()
            .putString(KEY_BLACKLIST, policy.blacklist.joinToString(","))
            .putString(KEY_WHITELIST, policy.whitelist.joinToString(","))
            .putString(KEY_UNKNOWN, policy.unknownCallerPolicy.name)
            .apply()
    }

    private fun parseList(raw: String?): Set<String> =
        raw.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    companion object {
        const val PREFS_NAME = "potsy_screening_policy"
        private const val KEY_BLACKLIST = "blacklist"
        private const val KEY_WHITELIST = "whitelist"
        private const val KEY_UNKNOWN = "unknown_policy"
    }
}
