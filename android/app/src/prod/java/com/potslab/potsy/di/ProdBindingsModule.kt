package com.potslab.potsy.di

import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.DeviceTools
import com.potslab.potsy.core.contracts.EmbeddingProvider
import com.potslab.potsy.core.contracts.LlmProvider
import com.potslab.potsy.core.contracts.McpClient
import com.potslab.potsy.core.contracts.ModelCatalogRepository
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.contracts.SttProvider
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.contracts.TtsProvider
import com.potslab.potsy.core.contracts.VaultRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton

/**
 * Production-привязки: реальные движки ещё не подключены, поэтому каждый контракт
 * указывает на заглушку из [ProdStubs] с NotImplementedError("подключить движок: ...").
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class ProdBindingsModule {

    @Binds @Singleton abstract fun bindLlmProvider(impl: ProdLlmProvider): LlmProvider

    @Binds @Singleton abstract fun bindEmbeddingProvider(impl: ProdEmbeddingProvider): EmbeddingProvider

    @Binds @Singleton abstract fun bindSttProvider(impl: ProdSttProvider): SttProvider

    @Binds @Singleton abstract fun bindTtsProvider(impl: ProdTtsProvider): TtsProvider

    @Binds @Singleton abstract fun bindModelCatalogRepository(impl: ProdModelCatalogRepository): ModelCatalogRepository

    @Binds @Singleton abstract fun bindAgentOrchestrator(impl: ProdAgentOrchestrator): AgentOrchestrator

    @Binds @Singleton abstract fun bindMcpClient(impl: ProdMcpClient): McpClient

    @Binds @Singleton abstract fun bindDeviceTools(impl: ProdDeviceTools): DeviceTools

    @Binds @Singleton abstract fun bindVaultRepository(impl: ProdVaultRepository): VaultRepository

    @Binds @Singleton abstract fun bindRagEngine(impl: ProdRagEngine): RagEngine

    @Binds @Singleton abstract fun bindAudioPipelineService(impl: ProdAudioPipelineService): AudioPipelineService

    @Binds @Singleton abstract fun bindCompanionBleClient(impl: ProdCompanionBleClient): CompanionBleClient

    @Binds @Singleton abstract fun bindTelephonyGateway(impl: ProdTelephonyGateway): TelephonyGateway

    @Binds @Singleton abstract fun bindPulseRepository(impl: ProdPulseRepository): PulseRepository

    @Binds @Singleton abstract fun bindStickerRepository(impl: ProdStickerRepository): StickerRepository

    @Binds @Singleton abstract fun bindAgentRepository(impl: ProdAgentRepository): AgentRepository

    @Binds @Singleton abstract fun bindAiHubRepository(impl: ProdAiHubRepository): AiHubRepository

    @Binds @Singleton abstract fun bindCompanionRepository(impl: ProdCompanionRepository): CompanionRepository

    @Binds @Singleton abstract fun bindTelephonyRepository(impl: ProdTelephonyRepository): TelephonyRepository

    @Binds @Singleton abstract fun bindSettingsRepository(impl: ProdSettingsRepository): SettingsRepository
}

@Module
@InstallIn(SingletonComponent::class)
object ProdModeModule {
    @Provides
    @Singleton
    @Named("appMode")
    fun provideAppMode(): String = "prod"
}
