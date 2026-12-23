package com.potslab.potsy.di

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.common.DispatcherProvider
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.AiProviderConfigStore
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.EmbeddingProvider
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.McpClient
import com.potslab.potsy.core.contracts.MicPermissionGate
import com.potslab.potsy.core.contracts.ModelCatalogRepository
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.contracts.VaultRepository
import com.potslab.potsy.core.database.PotsyDatabase
import com.potslab.potsy.core.database.dao.ChatMessageDao
import com.potslab.potsy.core.database.dao.NetworkLogDao
import com.potslab.potsy.core.database.dao.RecordingDao
import com.potslab.potsy.core.database.dao.ToolCallDao
import com.potslab.potsy.core.database.dao.TranscriptDao
import com.potslab.potsy.core.engine.openai.OpenAiEmbeddingProvider
import com.potslab.potsy.core.engine.openai.OpenAiLlmProvider
import com.potslab.potsy.core.engine.openai.OpenAiSttProvider
import com.potslab.potsy.core.engine.openai.OpenAiTtsProvider
import com.potslab.potsy.core.security.SafeStorage
import com.potslab.potsy.prod.DefaultAgentOrchestrator
import com.potslab.potsy.prod.DefaultDeviceTools
import com.potslab.potsy.prod.PermissionResolver
import com.potslab.potsy.prod.ProdAgentRepository
import com.potslab.potsy.prod.ProdAiHubRepository
import com.potslab.potsy.prod.ProdAiStore
import com.potslab.potsy.prod.ProdCompanionBleClient
import com.potslab.potsy.prod.ProdCompanionRepository
import com.potslab.potsy.prod.ProdEmbeddingProvider
import com.potslab.potsy.prod.ProdMcpClient
import com.potslab.potsy.prod.ProdModelCatalogRepository
import com.potslab.potsy.prod.ProdPulseRepository
import com.potslab.potsy.prod.ProdRagEngine
import com.potslab.potsy.prod.ProdSettingsRepository
import com.potslab.potsy.prod.ProdStickerRepository
import com.potslab.potsy.prod.ProdSttProvider
import com.potslab.potsy.prod.ProdTtsProvider
import com.potslab.potsy.prod.ProdVaultRepository
import com.potslab.potsy.prod.RoutingLlmProvider
import com.potslab.potsy.prod.audio.AndroidAudioServiceLauncher
import com.potslab.potsy.prod.audio.AndroidMicPermissionGate
import com.potslab.potsy.prod.audio.AndroidPcmSourceFactory
import com.potslab.potsy.prod.audio.AndroidTtsAudioPlayer
import com.potslab.potsy.prod.audio.CaptureSessionStore
import com.potslab.potsy.prod.audio.DefaultAudioPipelineService
import com.potslab.potsy.prod.audio.DefaultVoicePttController
import com.potslab.potsy.prod.audio.ProdCaptureSessionStore
import com.potslab.potsy.prod.audio.ProdCaptureTranscriber
import com.potslab.potsy.prod.audio.SessionSummaryGenerator
import com.potslab.potsy.prod.audio.SessionSummarizer
import com.potslab.potsy.prod.ble.AndroidBlePermissionChecker
import com.potslab.potsy.prod.ble.AndroidPotsyBleTransport
import com.potslab.potsy.prod.ble.BlePermissionChecker
import com.potslab.potsy.prod.ble.CallActionHandler
import com.potslab.potsy.prod.ble.PotsyBleTransport
import com.potslab.potsy.prod.ble.ProdCallActionDispatcher
import com.potslab.potsy.prod.createProdDataStore
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Named
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.RUNTIME)
annotation class ProdSettingsDataStore

/**
 * Production-привязки: постоянные настройки/AI Hub/история агента на DataStore + Room,
 * реальный OpenAI-compatible движок E1, безопасные реализации остальных контрактов
 * (без NotImplementedError в геттерах/потоках).
 */
@Module
@InstallIn(SingletonComponent::class)
object ProdBindingsModule {

    @Provides
    @Singleton
    @ProdSettingsDataStore
    fun provideProdDataStore(@ApplicationContext context: Context): DataStore<Preferences> = createProdDataStore(context)

    @Provides
    @Singleton
    fun provideChatMessageDao(database: PotsyDatabase): ChatMessageDao = database.chatMessageDao()

    @Provides
    @Singleton
    fun provideToolCallDao(database: PotsyDatabase): ToolCallDao = database.toolCallDao()

    @Provides
    @Singleton
    fun provideRecordingDao(database: PotsyDatabase): RecordingDao = database.recordingDao()

    @Provides
    @Singleton
    fun provideTranscriptDao(database: PotsyDatabase): TranscriptDao = database.transcriptDao()

    @Provides
    @Singleton
    fun provideProdSettingsRepository(
        @ProdSettingsDataStore dataStore: DataStore<Preferences>,
        networkLogDao: NetworkLogDao,
        clock: ClockProvider,
        dispatchers: DispatcherProvider,
    ): ProdSettingsRepository = ProdSettingsRepository(dataStore, networkLogDao, clock, dispatchers)

    @Provides
    @Singleton
    fun provideSettingsRepository(impl: ProdSettingsRepository): SettingsRepository = impl

    @Provides
    @Singleton
    fun provideProdAiStore(
        @ProdSettingsDataStore dataStore: DataStore<Preferences>,
        safeStorage: SafeStorage,
        settings: ProdSettingsRepository,
        dispatchers: DispatcherProvider,
    ): ProdAiStore = ProdAiStore(dataStore, safeStorage, settings, dispatchers)

    @Provides
    @Singleton
    fun provideAiProviderConfigStore(store: ProdAiStore): AiProviderConfigStore = store

    @Provides
    @Singleton
    fun provideLlmProvider(
        openAi: OpenAiLlmProvider,
        configStore: AiProviderConfigStore,
        settings: SettingsRepository,
    ): LlmProvider = RoutingLlmProvider(openAi, configStore, settings)

    @Provides
    @Singleton
    fun provideEmbeddingProvider(
        openAi: OpenAiEmbeddingProvider,
        configStore: AiProviderConfigStore,
    ): EmbeddingProvider = ProdEmbeddingProvider(openAi, configStore)

    @Provides
    @Singleton
    fun provideSttProvider(
        openAi: OpenAiSttProvider,
        configStore: AiProviderConfigStore,
    ): SttProvider = ProdSttProvider(openAi, configStore)

    @Provides
    @Singleton
    fun provideTtsProvider(
        openAi: OpenAiTtsProvider,
        configStore: AiProviderConfigStore,
    ): TtsProvider = ProdTtsProvider(openAi, configStore)

    @Provides
    @Singleton
    fun provideModelCatalogRepository(llm: LlmProvider): ModelCatalogRepository = ProdModelCatalogRepository(llm)

    @Provides
    @Singleton
    fun provideAiHubRepository(
        store: ProdAiStore,
        llm: LlmProvider,
        clock: ClockProvider,
        dispatchers: DispatcherProvider,
    ): AiHubRepository = ProdAiHubRepository(store, llm, clock, dispatchers)

    @Provides
    @Singleton
    fun provideAgentRepository(
        chatDao: ChatMessageDao,
        toolCallDao: ToolCallDao,
        clock: ClockProvider,
        dispatchers: DispatcherProvider,
    ): AgentRepository = ProdAgentRepository(chatDao, toolCallDao, clock, dispatchers)

    @Provides
    @Singleton
    fun provideAgentOrchestrator(
        llm: LlmProvider,
        tools: DeviceTools,
        settings: SettingsRepository,
        agentRepository: AgentRepository,
        telephony: TelephonyGateway,
        pulseRepository: PulseRepository,
        configStore: AiProviderConfigStore,
        clock: ClockProvider,
        dispatchers: DispatcherProvider,
    ): AgentOrchestrator =
        DefaultAgentOrchestrator(
            llm = llm,
            tools = tools,
            permissions = PermissionResolver(),
            settings = settings,
            agentRepository = agentRepository,
            telephony = telephony,
            pulseRepository = pulseRepository,
            configStore = configStore,
            clock = clock,
            dispatchers = dispatchers,
        )

    @Provides
    @Singleton
    fun providePulseRepository(clock: ClockProvider, dispatchers: DispatcherProvider): PulseRepository =
        ProdPulseRepository(clock, dispatchers)

    @Provides
    @Singleton
    fun provideStickerRepository(clock: ClockProvider): StickerRepository = ProdStickerRepository(clock)

    @Provides
    @Singleton
    fun provideVaultRepository(clock: ClockProvider): VaultRepository = ProdVaultRepository(clock)

    @Provides
    @Singleton
    fun provideRagEngine(): RagEngine = ProdRagEngine()

    @Provides
    @Singleton
    fun provideSessionSummarizer(
        llm: LlmProvider,
        configStore: AiProviderConfigStore,
        clock: ClockProvider,
    ): SessionSummarizer = SessionSummaryGenerator(llm, configStore, clock)

    @Provides
    @Singleton
    fun provideCaptureSessionStore(
        recordingDao: RecordingDao,
        transcriptDao: TranscriptDao,
        stickers: StickerRepository,
        summarizer: SessionSummarizer,
        @ApplicationContext context: Context,
        clock: ClockProvider,
    ): CaptureSessionStore =
        ProdCaptureSessionStore(
            recordingDao = recordingDao,
            transcriptDao = transcriptDao,
            stickerRepository = stickers,
            summarizer = summarizer,
            transcriptsDir = File(context.filesDir, "transcripts"),
            clock = clock,
        )

    @Provides
    @Singleton
    fun provideAudioPipelineService(
        @ApplicationContext context: Context,
        aiStore: ProdAiStore,
        stt: SttProvider,
        configStore: AiProviderConfigStore,
        sessionStore: CaptureSessionStore,
        audioLevelBus: AudioLevelBus,
        clock: ClockProvider,
    ): AudioPipelineService =
        DefaultAudioPipelineService(
            sourceFactory = AndroidPcmSourceFactory(context),
            transcriber =
                ProdCaptureTranscriber(
                    stt = stt,
                    configStore = configStore,
                    sttSettings = { aiStore.sttSettingsFlow.value },
                ),
            sessionStore = sessionStore,
            audioLevelBus = audioLevelBus,
            clock = clock,
            audioDir = File(context.filesDir, "audio"),
            serviceLauncher = AndroidAudioServiceLauncher(context),
            vadSettingsProvider = { aiStore.vadSettingsFlow.value },
        )

    @Provides
    @Singleton
    fun provideMicPermissionGate(@ApplicationContext context: Context): MicPermissionGate =
        AndroidMicPermissionGate(context)

    @Provides
    @Singleton
    fun provideVoicePttController(
        @ApplicationContext context: Context,
        aiStore: ProdAiStore,
        stt: SttProvider,
        tts: TtsProvider,
        orchestrator: AgentOrchestrator,
        configStore: AiProviderConfigStore,
        audioLevelBus: AudioLevelBus,
        clock: ClockProvider,
    ): VoicePttController =
        DefaultVoicePttController(
            sourceFactory = AndroidPcmSourceFactory(context),
            stt = stt,
            tts = tts,
            orchestrator = orchestrator,
            player = AndroidTtsAudioPlayer(),
            configStore = configStore,
            audioLevelBus = audioLevelBus,
            clock = clock,
            workDir = File(context.cacheDir, "voice"),
            sttSettings = { aiStore.sttSettingsFlow.value },
            ttsSettings = { aiStore.ttsSettingsFlow.value },
        )

    @Provides
    @Singleton
    fun providePotsyBleTransport(@ApplicationContext context: Context): PotsyBleTransport =
        AndroidPotsyBleTransport(context)

    @Provides
    @Singleton
    fun provideBlePermissionChecker(@ApplicationContext context: Context): BlePermissionChecker =
        AndroidBlePermissionChecker(context)

    @Provides
    @Singleton
    fun provideCallActionHandler(
        telephony: TelephonyGateway,
        configStore: AiProviderConfigStore,
        clock: ClockProvider,
    ): CallActionHandler = ProdCallActionDispatcher(telephony, airGap = { configStore.airGapEnabled() }, clock = clock)

    @Provides
    @Singleton
    fun provideCompanionBleClient(
        @ApplicationContext context: Context,
        clock: ClockProvider,
        dispatchers: DispatcherProvider,
        transport: PotsyBleTransport,
        permissions: BlePermissionChecker,
        callActions: CallActionHandler,
    ): ProdCompanionBleClient =
        ProdCompanionBleClient(
            clock = clock,
            dispatchers = dispatchers,
            transport = transport,
            permissions = permissions,
            callActionHandler = callActions,
            batteryPctProvider = { phoneBatteryPct(context) },
        )

    @Provides
    @Singleton
    fun provideCompanionBleClientContract(impl: ProdCompanionBleClient): CompanionBleClient = impl

    @Provides
    @Singleton
    fun provideCompanionRepository(
        ble: ProdCompanionBleClient,
        clock: ClockProvider,
    ): CompanionRepository = ProdCompanionRepository(ble, clock)

    private fun phoneBatteryPct(context: Context): Int =
        runCatching {
            val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
            if (level >= 0 && scale > 0) (level * 100 / scale).coerceIn(0, 100) else 100
        }.getOrDefault(100)

    @Provides
    @Singleton
    fun provideMcpClient(): McpClient = ProdMcpClient()

    @Provides
    @Singleton
    fun provideDeviceTools(
        vault: VaultRepository,
        stickers: StickerRepository,
        telephony: TelephonyGateway,
        companion: CompanionRepository,
        settings: SettingsRepository,
        clock: ClockProvider,
    ): DeviceTools =
        DefaultDeviceTools(
            vault = vault,
            stickers = stickers,
            telephony = telephony,
            companion = companion,
            settings = settings,
            clock = clock,
        )
}

@Module
@InstallIn(SingletonComponent::class)
object ProdModeModule {
    @Provides
    @Singleton
    @Named("appMode")
    fun provideAppMode(): String = "prod"
}
