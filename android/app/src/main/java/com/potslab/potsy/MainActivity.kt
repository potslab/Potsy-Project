package com.potslab.potsy

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.contracts.AgentOrchestrator
import com.potslab.potsy.core.contracts.AgentRepository
import com.potslab.potsy.core.contracts.AiHubRepository
import com.potslab.potsy.core.contracts.AudioPipelineService
import com.potslab.potsy.core.contracts.CompanionBleClient
import com.potslab.potsy.core.contracts.CompanionRepository
import com.potslab.potsy.core.contracts.MicPermissionGate
import com.potslab.potsy.core.contracts.PulseRepository
import com.potslab.potsy.core.contracts.RagEngine
import com.potslab.potsy.core.contracts.SettingsRepository
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.contracts.TelephonyGateway
import com.potslab.potsy.core.contracts.TelephonyRepository
import com.potslab.potsy.core.contracts.VaultRepository
import com.potslab.potsy.core.contracts.VoicePttController
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Главная Activity Potsy: edge-to-edge, тёмная тема, SpatialShell из 5 пространств.
 * Зависимости — контракты `:core:contracts` (demo → mock, prod → заглушки).
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var pulseRepository: PulseRepository
    @Inject lateinit var stickerRepository: StickerRepository
    @Inject lateinit var agentRepository: AgentRepository
    @Inject lateinit var agentOrchestrator: AgentOrchestrator
    @Inject lateinit var aiHubRepository: AiHubRepository
    @Inject lateinit var companionRepository: CompanionRepository
    @Inject lateinit var companionBleClient: CompanionBleClient
    @Inject lateinit var telephonyRepository: TelephonyRepository
    @Inject lateinit var telephonyGateway: TelephonyGateway
    @Inject lateinit var settingsRepository: SettingsRepository
    @Inject lateinit var vaultRepository: VaultRepository
    @Inject lateinit var ragEngine: RagEngine
    @Inject lateinit var audioPipelineService: AudioPipelineService
    @Inject lateinit var voicePttController: VoicePttController
    @Inject lateinit var micPermissionGate: MicPermissionGate
    @Inject lateinit var audioLevelBus: AudioLevelBus

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        val repos =
            PotsyRepositories(
                pulse = pulseRepository,
                stickers = stickerRepository,
                agents = agentRepository,
                orchestrator = agentOrchestrator,
                aiHub = aiHubRepository,
                companion = companionRepository,
                companionBle = companionBleClient,
                telephony = telephonyRepository,
                telephonyGateway = telephonyGateway,
                settings = settingsRepository,
                vault = vaultRepository,
                rag = ragEngine,
                audioPipeline = audioPipelineService,
                voicePtt = voicePttController,
                micPermission = micPermissionGate,
                audioLevelBus = audioLevelBus,
            )
        setContent { SpatialShell(repos = repos) }
    }
}
