package com.potslab.potsy.core.security

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Хранилище строковых секретов (API-ключи и т.п.): значения шифруются до записи. */
interface SafeStorage {
    fun observe(key: String): Flow<String?>

    suspend fun get(key: String): String?

    suspend fun put(key: String, value: String)

    suspend fun remove(key: String)
}

private val Context.potsySecureDataStore: DataStore<Preferences> by preferencesDataStore(name = "potsy_secure")

class DataStoreSafeStorage(
    private val context: Context,
    private val crypto: CryptoManager,
) : SafeStorage {

    override fun observe(key: String): Flow<String?> {
        val prefKey = stringPreferencesKey(key)
        return context.potsySecureDataStore.data.map { prefs -> prefs[prefKey]?.let(::decryptOrNull) }
    }

    override suspend fun get(key: String): String? =
        context.potsySecureDataStore.data.first()[stringPreferencesKey(key)]?.let(::decryptOrNull)

    override suspend fun put(key: String, value: String) {
        val encrypted = crypto.encrypt(value)
        context.potsySecureDataStore.edit { prefs -> prefs[stringPreferencesKey(key)] = encrypted }
    }

    override suspend fun remove(key: String) {
        context.potsySecureDataStore.edit { prefs -> prefs.remove(stringPreferencesKey(key)) }
    }

    private fun decryptOrNull(raw: String): String? =
        runCatching { crypto.decrypt(raw) }.getOrNull()
}
