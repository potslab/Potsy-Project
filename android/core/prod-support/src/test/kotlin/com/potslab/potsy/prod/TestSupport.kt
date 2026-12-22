package com.potslab.potsy.prod

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.test.core.app.ApplicationProvider
import com.potslab.potsy.core.common.AppDispatchers
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.common.FixedClockProvider
import com.potslab.potsy.core.database.PotsyDatabase
import com.potslab.potsy.core.engine.openai.NetworkGate
import com.potslab.potsy.core.engine.openai.OpenAiCompatibleClient
import com.potslab.potsy.core.engine.openai.OpenAiLlmProvider
import com.potslab.potsy.core.engine.openai.RoomNetworkLogSink
import com.potslab.potsy.core.engine.openai.StoreNetworkPolicy
import com.potslab.potsy.core.security.SafeStorage
import com.potslab.potsy.core.security.SecretRedactor
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient

class UnconfinedDispatchers : DispatcherProvider {
    override val main: CoroutineDispatcher = Dispatchers.Unconfined

    override val io: CoroutineDispatcher = Dispatchers.Unconfined

    override val default: CoroutineDispatcher = Dispatchers.Unconfined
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

    fun keys(): Set<String> = values.keys.toSet()
}

suspend fun <T> kotlinx.coroutines.flow.StateFlow<T>.awaitValue(predicate: (T) -> Boolean): T =
    withTimeout(5_000) { first(predicate) }

class ProdTestEnv(
    folder: File,
    val safeStorage: FixedSafeStorage = FixedSafeStorage(),
    val clock: FixedClockProvider = FixedClockProvider(1_000_000L),
) {
    val dispatchers = UnconfinedDispatchers()
    private val dataStoreScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    val dataStore: DataStore<Preferences> =
        PreferenceDataStoreFactory.create(
            scope = dataStoreScope,
            produceFile = { File(folder, "prod_settings.preferences_pb") },
        )
    val db: PotsyDatabase = PotsyDatabase.inMemory(ApplicationProvider.getApplicationContext())
    val settings = ProdSettingsRepository(dataStore, db.networkLogDao(), clock, dispatchers)
    val aiStore = ProdAiStore(dataStore, safeStorage, settings, dispatchers)
    val sink = RoomNetworkLogSink(db.networkLogDao(), clock, SecretRedactor.Default)
    val gate = NetworkGate(StoreNetworkPolicy(aiStore), sink, clock)
    val client =
        OpenAiCompatibleClient(
            httpClient = OkHttpClient(),
            networkGate = gate,
            redactor = SecretRedactor.Default,
            safeStorage = safeStorage,
            clock = clock,
            dispatchers = AppDispatchers,
        )
    val openAiLlm = OpenAiLlmProvider(client, SecretRedactor.Default, clock)
    val llm = ProdLlmProvider(openAiLlm, aiStore)
    val aiHub = ProdAiHubRepository(aiStore, llm, clock, dispatchers)

    fun newSettings(): ProdSettingsRepository = ProdSettingsRepository(dataStore, db.networkLogDao(), clock, dispatchers)

    fun newAiStore(settingsRepo: ProdSettingsRepository = settings): ProdAiStore =
        ProdAiStore(dataStore, safeStorage, settingsRepo, dispatchers)

    fun newAiHub(store: ProdAiStore = aiStore, llmProvider: ProdLlmProvider = llm): ProdAiHubRepository =
        ProdAiHubRepository(store, llmProvider, clock, dispatchers)

    fun dispose() {
        dataStoreScope.cancel()
        db.close()
    }
}
