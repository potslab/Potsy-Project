package com.potslab.potsy.core.mock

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
import com.potslab.potsy.core.contracts.MicPermissionGate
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
import com.potslab.potsy.core.contracts.VoicePttController
import com.potslab.potsy.core.mock.agent.MockAgentOrchestrator
import com.potslab.potsy.core.mock.agent.MockDeviceTools
import com.potslab.potsy.core.mock.agent.MockMcpClient
import com.potslab.potsy.core.mock.audio.MockMicPermissionGate
import com.potslab.potsy.core.mock.audio.MockVoicePttController
import com.potslab.potsy.core.mock.companion.MockCompanionBleClient
import com.potslab.potsy.core.mock.providers.MockEmbeddingProvider
import com.potslab.potsy.core.mock.providers.MockLlmProvider
import com.potslab.potsy.core.mock.providers.MockModelCatalogRepository
import com.potslab.potsy.core.mock.providers.MockSttProvider
import com.potslab.potsy.core.mock.providers.MockTtsProvider
import com.potslab.potsy.core.mock.repositories.MockAgentRepository
import com.potslab.potsy.core.mock.repositories.MockAiHubRepository
import com.potslab.potsy.core.mock.repositories.MockCompanionRepository
import com.potslab.potsy.core.mock.repositories.MockPulseRepository
import com.potslab.potsy.core.mock.repositories.MockSettingsRepository
import com.potslab.potsy.core.mock.repositories.MockStickerRepository
import com.potslab.potsy.core.mock.repositories.MockTelephonyRepository
import com.potslab.potsy.core.mock.telephony.MockTelephonyGateway
import com.potslab.potsy.core.mock.vault.MockAudioPipelineService
import com.potslab.potsy.core.mock.vault.MockRagEngine
import com.potslab.potsy.core.mock.vault.MockVaultRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/**
 * Демо-реализации всех контрактов (flavor `demo`): богатые RU-фикстуры, симуляторы
 * аудио/BLE/загрузок, потоковый оркестратор агента. Подключается только в demo-вариант.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class MockContractsModule {

    @Binds @Singleton abstract fun bindPulseRepository(impl: MockPulseRepository): PulseRepository

    @Binds @Singleton abstract fun bindStickerRepository(impl: MockStickerRepository): StickerRepository

    @Binds @Singleton abstract fun bindAgentRepository(impl: MockAgentRepository): AgentRepository

    @Binds @Singleton abstract fun bindAiHubRepository(impl: MockAiHubRepository): AiHubRepository

    @Binds @Singleton abstract fun bindCompanionRepository(impl: MockCompanionRepository): CompanionRepository

    @Binds @Singleton abstract fun bindTelephonyRepository(impl: MockTelephonyRepository): TelephonyRepository

    @Binds @Singleton abstract fun bindSettingsRepository(impl: MockSettingsRepository): SettingsRepository

    @Binds @Singleton abstract fun bindVaultRepository(impl: MockVaultRepository): VaultRepository

    @Binds @Singleton abstract fun bindRagEngine(impl: MockRagEngine): RagEngine

    @Binds @Singleton abstract fun bindAudioPipelineService(impl: MockAudioPipelineService): AudioPipelineService

    @Binds @Singleton abstract fun bindVoicePttController(impl: MockVoicePttController): VoicePttController

    @Binds @Singleton abstract fun bindMicPermissionGate(impl: MockMicPermissionGate): MicPermissionGate

    @Binds @Singleton abstract fun bindAgentOrchestrator(impl: MockAgentOrchestrator): AgentOrchestrator

    @Binds @Singleton abstract fun bindMcpClient(impl: MockMcpClient): McpClient

    @Binds @Singleton abstract fun bindDeviceTools(impl: MockDeviceTools): DeviceTools

    @Binds @Singleton abstract fun bindLlmProvider(impl: MockLlmProvider): LlmProvider

    @Binds @Singleton abstract fun bindEmbeddingProvider(impl: MockEmbeddingProvider): EmbeddingProvider

    @Binds @Singleton abstract fun bindSttProvider(impl: MockSttProvider): SttProvider

    @Binds @Singleton abstract fun bindTtsProvider(impl: MockTtsProvider): TtsProvider

    @Binds @Singleton abstract fun bindModelCatalogRepository(impl: MockModelCatalogRepository): ModelCatalogRepository

    @Binds @Singleton abstract fun bindCompanionBleClient(impl: MockCompanionBleClient): CompanionBleClient

    @Binds @Singleton abstract fun bindTelephonyGateway(impl: MockTelephonyGateway): TelephonyGateway
}
