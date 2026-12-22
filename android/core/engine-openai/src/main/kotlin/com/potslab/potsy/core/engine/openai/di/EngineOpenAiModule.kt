package com.potslab.potsy.core.engine.openai.di

import android.content.Context
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.NetworkLogSink
import com.potslab.potsy.core.contracts.NetworkPolicy
import com.potslab.potsy.core.database.PotsyDatabase
import com.potslab.potsy.core.database.dao.NetworkLogDao
import com.potslab.potsy.core.engine.openai.AudioUriReader
import com.potslab.potsy.core.engine.openai.ChannelPcmAudioSource
import com.potslab.potsy.core.engine.openai.DefaultAudioUriReader
import com.potslab.potsy.core.engine.openai.InMemoryAiProviderConfigStore
import com.potslab.potsy.core.engine.openai.NetworkGate
import com.potslab.potsy.core.engine.openai.OpenAiCompatibleClient
import com.potslab.potsy.core.engine.openai.OpenAiEmbeddingProvider
import com.potslab.potsy.core.engine.openai.OpenAiLlmProvider
import com.potslab.potsy.core.engine.openai.OpenAiSttProvider
import com.potslab.potsy.core.engine.openai.OpenAiTtsProvider
import com.potslab.potsy.core.engine.openai.PcmAudioSource
import com.potslab.potsy.core.engine.openai.RoomNetworkLogSink
import com.potslab.potsy.core.engine.openai.StoreNetworkPolicy
import com.potslab.potsy.core.security.SafeStorage
import com.potslab.potsy.core.security.SecretRedactor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit
import javax.inject.Singleton
import okhttp3.OkHttpClient

/**
 * Hilt-модуль движка OpenAI-compatible провайдеров (prod).
 *
 * Конкретные реализации (`OpenAiLlmProvider` и т.д.) предоставляются как типы, но контракты
 * `LlmProvider`/`EmbeddingProvider`/`SttProvider`/`TtsProvider` по-прежнему биндятся в
 * `ProdBindingsModule` — их замена на движок выполняется в E2.
 */
@Module
@InstallIn(SingletonComponent::class)
object EngineOpenAiModule {

    @Provides
    @Singleton
    fun provideSecretRedactor(): SecretRedactor = SecretRedactor.Default

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

    @Provides
    @Singleton
    fun provideNetworkLogDao(@ApplicationContext context: Context): NetworkLogDao =
        PotsyDatabase.build(context).networkLogDao()

    @Provides
    @Singleton
    fun provideNetworkLogSink(
        dao: NetworkLogDao,
        clock: ClockProvider,
        redactor: SecretRedactor,
    ): NetworkLogSink = RoomNetworkLogSink(dao, clock, redactor)

    /**
     * In-memory конфигурация провайдеров до E2: E2 заменяет этот @Provides на постоянное
     * хранилище (DataStore + SafeStorage).
     */
    @Provides
    @Singleton
    fun provideAiProviderConfigStore(): AiProviderConfigStore = InMemoryAiProviderConfigStore()

    @Provides
    @Singleton
    fun provideNetworkPolicy(store: AiProviderConfigStore): NetworkPolicy = StoreNetworkPolicy(store)

    @Provides
    @Singleton
    fun provideNetworkGate(
        policy: NetworkPolicy,
        sink: NetworkLogSink,
        clock: ClockProvider,
        redactor: SecretRedactor,
    ): NetworkGate = NetworkGate(policy, sink, clock, redactor)

    @Provides
    @Singleton
    fun provideOpenAiCompatibleClient(
        okHttpClient: OkHttpClient,
        networkGate: NetworkGate,
        redactor: SecretRedactor,
        safeStorage: SafeStorage,
        clock: ClockProvider,
        dispatchers: DispatcherProvider,
    ): OpenAiCompatibleClient =
        OpenAiCompatibleClient(
            httpClient = okHttpClient,
            networkGate = networkGate,
            redactor = redactor,
            safeStorage = safeStorage,
            clock = clock,
            dispatchers = dispatchers,
        )

    @Provides
    @Singleton
    fun provideOpenAiLlmProvider(
        client: OpenAiCompatibleClient,
        redactor: SecretRedactor,
        clock: ClockProvider,
    ): OpenAiLlmProvider = OpenAiLlmProvider(client, redactor, clock)

    @Provides
    @Singleton
    fun provideOpenAiEmbeddingProvider(
        client: OpenAiCompatibleClient,
        configStore: AiProviderConfigStore,
    ): OpenAiEmbeddingProvider = OpenAiEmbeddingProvider(client, configStore)

    @Provides
    @Singleton
    fun provideAudioUriReader(@ApplicationContext context: Context): AudioUriReader =
        DefaultAudioUriReader { context.contentResolver }

    @Provides
    @Singleton
    fun provideChannelPcmAudioSource(): ChannelPcmAudioSource = ChannelPcmAudioSource()

    @Provides
    fun providePcmAudioSource(source: ChannelPcmAudioSource): PcmAudioSource = source

    @Provides
    @Singleton
    fun provideOpenAiSttProvider(
        client: OpenAiCompatibleClient,
        configStore: AiProviderConfigStore,
        audioUriReader: AudioUriReader,
        pcmSource: PcmAudioSource,
    ): OpenAiSttProvider = OpenAiSttProvider(client, configStore, audioUriReader, pcmSource)

    @Provides
    @Singleton
    fun provideOpenAiTtsProvider(
        client: OpenAiCompatibleClient,
        configStore: AiProviderConfigStore,
    ): OpenAiTtsProvider = OpenAiTtsProvider(client, configStore)
}
