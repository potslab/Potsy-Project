package com.potslab.potsy

import android.Manifest
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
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
import com.potslab.potsy.core.designsystem.components.HudStatus
import com.potslab.potsy.core.designsystem.components.HudStatusBar
import com.potslab.potsy.core.designsystem.components.MorphingCommandDock
import com.potslab.potsy.core.designsystem.components.NeonTabRow
import com.potslab.potsy.core.designsystem.components.SpatialDeck
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.PotsyTheme
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CompanionLinkState
import com.potslab.potsy.core.model.PotsySpace
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.feature.aihub.AiHubScreen
import com.potslab.potsy.feature.aihub.AiHubViewModel
import com.potslab.potsy.feature.companion.CompanionScreen
import com.potslab.potsy.feature.companion.CompanionViewModel
import com.potslab.potsy.feature.coreagent.CoreAgentScreen
import com.potslab.potsy.feature.coreagent.CoreAgentUiState
import com.potslab.potsy.feature.coreagent.CoreAgentViewModel
import com.potslab.potsy.feature.pulse.DailyDigestScreen
import com.potslab.potsy.feature.pulse.PulseScreen
import com.potslab.potsy.feature.pulse.PulseViewModel
import com.potslab.potsy.feature.pulse.RecordingDetailScreen
import com.potslab.potsy.feature.pulse.RecordingDetailViewModel
import com.potslab.potsy.feature.settings.SettingsScreen
import com.potslab.potsy.feature.settings.SettingsViewModel
import com.potslab.potsy.feature.stickers.StickersScreen
import com.potslab.potsy.feature.stickers.StickersViewModel
import com.potslab.potsy.feature.telephony.ActiveAiCallScreen
import com.potslab.potsy.feature.telephony.OutgoingCallPreviewScreen
import com.potslab.potsy.feature.telephony.ScreeningPolicyStore
import com.potslab.potsy.feature.telephony.TelephonyScreen
import com.potslab.potsy.feature.telephony.TelephonyViewModel
import com.potslab.potsy.feature.vault.VaultGraphScreen
import com.potslab.potsy.feature.vault.VaultScreen
import com.potslab.potsy.feature.vault.VaultViewModel

/** Все контракты, нужные оболочке приложения (поставляются Hilt из `:app`). */
data class PotsyRepositories(
    val pulse: PulseRepository,
    val stickers: StickerRepository,
    val agents: AgentRepository,
    val orchestrator: AgentOrchestrator,
    val aiHub: AiHubRepository,
    val companion: CompanionRepository,
    val companionBle: CompanionBleClient,
    val telephony: TelephonyRepository,
    val telephonyGateway: TelephonyGateway,
    val settings: SettingsRepository,
    val vault: VaultRepository,
    val rag: RagEngine,
    val audioPipeline: AudioPipelineService,
    val voicePtt: VoicePttController,
    val micPermission: MicPermissionGate,
    val audioLevelBus: AudioLevelBus,
)

/** Слои-оверлеи поверх Spatial Deck (Container Morph: масштаб + затухание). */
private sealed interface ShellOverlay {
    data object Digest : ShellOverlay
    data class Recording(val id: String) : ShellOverlay
    data object Graph : ShellOverlay
    data object OutgoingPreview : ShellOverlay
    data object ActiveCall : ShellOverlay
}

private const val LINK_TAB_COMPANION = 0
private const val LINK_TAB_CALLS = 1
private const val LINK_TAB_AI_HUB = 2
private const val LINK_TAB_SYSTEM = 3
private val LINK_TABS = listOf("Компаньон", "Звонки", "AI Hub", "Система")

/**
 * SpatialShell: 5 пространств в SpatialDeck (`PULSE → CORE → STICKERS → VAULT → LINK`,
 * старт CORE), HUD поверх, MorphingCommandDock с PTT и веером, PotsyBackground и
 * hero↔mini аватар — из `:core:designsystem`. LINK — вкладки Компаньон / Звонки /
 * AI Hub / Система. Overlay-экраны (детали записи, итоги дня, активный звонок,
 * предпросмотр звонка, граф связей) открываются с Container Morph; системный back
 * закрывает overlay, затем возвращает вкладку/пространство.
 */
@Composable
fun SpatialShell(repos: PotsyRepositories) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val appContext = LocalContext.current.applicationContext
    // Высота системной панели навигации: док поднят над ней (enableEdgeToEdge), контент и подсказка — тоже.
    val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }

    val pulseVm: PulseViewModel =
        viewModel(
            key = "pulse",
            factory = viewModelFactory {
                initializer { PulseViewModel(repos.pulse, repos.stickers, repos.audioPipeline, repos.micPermission) }
            },
        )
    val recordingVm: RecordingDetailViewModel =
        viewModel(key = "recordingDetail", factory = viewModelFactory { initializer { RecordingDetailViewModel(repos.pulse, repos.telephony) } })
    val coreVm: CoreAgentViewModel =
        viewModel(
            key = "coreAgent",
            factory = viewModelFactory { initializer { CoreAgentViewModel(repos.agents, repos.orchestrator, repos.aiHub, repos.stickers, repos.voicePtt, repos.micPermission) } },
        )
    val stickersVm: StickersViewModel = viewModel(key = "stickers", factory = viewModelFactory { initializer { StickersViewModel(repos.stickers) } })
    val vaultVm: VaultViewModel = viewModel(key = "vault", factory = viewModelFactory { initializer { VaultViewModel(repos.vault, repos.rag) } })
    val aiHubVm: AiHubViewModel = viewModel(key = "aiHub", factory = viewModelFactory { initializer { AiHubViewModel(repos.aiHub) } })
    val companionVm: CompanionViewModel =
        viewModel(key = "companion", factory = viewModelFactory { initializer { CompanionViewModel(repos.companion, repos.companionBle) } })
    val telephonyVm: TelephonyViewModel =
        viewModel(
            key = "telephony",
            factory = viewModelFactory { initializer { TelephonyViewModel(repos.telephony, repos.telephonyGateway, ScreeningPolicyStore(appContext)) } },
        )
    val settingsVm: SettingsViewModel = viewModel(key = "settings", factory = viewModelFactory { initializer { SettingsViewModel(repos.settings) } })

    val pulseState by pulseVm.uiState.collectAsStateWithLifecycle()
    val recordingState by recordingVm.uiState.collectAsStateWithLifecycle()
    val coreState by coreVm.uiState.collectAsStateWithLifecycle()
    val stickersState by stickersVm.uiState.collectAsStateWithLifecycle()
    val vaultState by vaultVm.uiState.collectAsStateWithLifecycle()
    val aiHubState by aiHubVm.uiState.collectAsStateWithLifecycle()
    val companionState by companionVm.uiState.collectAsStateWithLifecycle()
    val teleState by telephonyVm.uiState.collectAsStateWithLifecycle()
    val settingsState by settingsVm.uiState.collectAsStateWithLifecycle()
    val captureState by repos.audioPipeline.state.collectAsStateWithLifecycle()

    // Один лаунчер RECORD_AUDIO на приложение: PTT-кнопка дока глобальна, поэтому
    // системный диалог открывается из любого пространства (Pulse/Vault/Stickers/Link/Core).
    val coreMicPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            coreVm.onMicPermissionResult(granted)
        }
    LaunchedEffect(coreState.micPermissionPending) {
        if (coreState.micPermissionPending) coreMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }
    val pulseMicPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            pulseVm.onMicPermissionResult(granted)
        }
    LaunchedEffect(pulseState.micPermissionPending) {
        if (pulseState.micPermissionPending) pulseMicPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    var spaceName by rememberSaveable { mutableStateOf(PotsySpace.CORE.name) }
    var linkTab by rememberSaveable { mutableIntStateOf(LINK_TAB_COMPANION) }
    var overlay by remember { mutableStateOf<ShellOverlay?>(null) }
    var dockExpanded by remember { mutableStateOf(false) }
    val currentSpace = PotsySpace.valueOf(spaceName)

    // Исходящий предпросмотр и активный звонок открываются автоматически при появлении сессии.
    LaunchedEffect(teleState.outgoingPreview?.id) {
        if (teleState.outgoingPreview != null) overlay = ShellOverlay.OutgoingPreview
    }
    LaunchedEffect(teleState.active?.id) {
        if (teleState.active != null) overlay = ShellOverlay.ActiveCall
        else if (overlay is ShellOverlay.ActiveCall) overlay = null
    }

    val hudStatus =
        HudStatus(
            esp32Name = companionState.device?.name?.substringBefore(" ") ?: "ESP32",
            batteryPercent = companionState.preview.batteryPct,
            esp32Linked = companionState.linkState == CompanionLinkState.LINKED,
            recording = captureState.running,
            // Единственный источник профиля маршрутизации — routingPolicy «Системы» (P1-6/P1-7);
            // AI Hub пишет в ту же политику, поэтому HUD и карточка политики не расходятся.
            routingProfile = settingsState.routingPolicy.profile,
        )

    val avatarState =
        when {
            teleState.active != null -> AvatarState.CALL_ACTIVE
            captureState.running -> AvatarState.AMBIENT_REC
            else -> coreState.avatarState
        }

    BackHandler(
        enabled = overlay != null || (currentSpace == PotsySpace.LINK && linkTab != LINK_TAB_COMPANION) || currentSpace != PotsySpace.CORE,
    ) {
        when {
            overlay is ShellOverlay.OutgoingPreview -> {
                telephonyVm.cancelPreview()
                overlay = null
            }
            overlay != null -> overlay = null
            currentSpace == PotsySpace.LINK && linkTab != LINK_TAB_COMPANION -> linkTab = LINK_TAB_COMPANION
            else -> spaceName = PotsySpace.CORE.name
        }
    }

    PotsyTheme {
        Box(Modifier.fillMaxSize().background(colors.voidBlack)) {
            SpatialDeck(
                currentSpace = currentSpace,
                onSpaceChange = { space ->
                    spaceName = space.name
                    if (overlay != null) overlay = null
                },
                modifier = Modifier.fillMaxSize(),
                avatarState = avatarState,
                levels = repos.audioLevelBus.audioLevel,
                // Demo-заглушка PTT/захвата не публикует уровни — рисуем синтетику;
                // в prod уровни идут из реального захвата/TTS через AudioLevelBus.
                simulateAudio = repos.voicePtt.simulated && (coreState.pttActive || coreState.sending || avatarState == AvatarState.AMBIENT_REC),
            ) {
                when (space) {
                    PotsySpace.PULSE ->
                        PulseScreen(
                            state = pulseState,
                            onSelectWidget = pulseVm::selectWidget,
                            onAcceptSticker = pulseVm::acceptSticker,
                            onDeclineSticker = pulseVm::declineSticker,
                            onEditSticker = { id ->
                                stickersVm.openEdit(id)
                                spaceName = PotsySpace.STICKERS.name
                            },
                            onTogglePromise = pulseVm::togglePromise,
                            onOpenDigest = { overlay = ShellOverlay.Digest },
                            onOpenStickers = { spaceName = PotsySpace.STICKERS.name },
                            onOpenRecording = { id ->
                                recordingVm.load(id)
                                overlay = ShellOverlay.Recording(id)
                            },
                            onToggleCapture = pulseVm::onToggleCapture,
                            contentPadding = PaddingValues(start = dimens.lg, end = dimens.lg, top = dimens.hudContentTop, bottom = dimens.dockClearance + navBottom),
                        )
                    PotsySpace.CORE ->
                        CoreAgentScreen(
                            state = coreState,
                            onInputChange = coreVm::updateInput,
                            onSend = { coreVm.send() },
                            onToggleChip = coreVm::toggleChip,
                            onSelectProfile = coreVm::selectProfile,
                            onToggleTracePanel = coreVm::toggleTracePanel,
                            onToggleTraceRow = coreVm::toggleTraceRow,
                            onConfirmCall = coreVm::confirmCall,
                            onCancelCall = coreVm::cancelCall,
                            onAcceptProposal = coreVm::acceptProposal,
                            onDismissProposal = coreVm::dismissProposal,
                            onWikiLink = { target ->
                                vaultVm.openWikiLink(target)
                                spaceName = PotsySpace.VAULT.name
                            },
                            onClearHistory = coreVm::clearHistory,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = dimens.lg, end = dimens.lg, top = dimens.coreContentTop, bottom = dimens.dockClearance + navBottom),
                        )
                    PotsySpace.STICKERS ->
                        StickersScreen(
                            state = stickersState,
                            onSelectStatusTab = stickersVm::setStatusTab,
                            onSelectType = stickersVm::setTypeFilter,
                            onAccept = stickersVm::accept,
                            onDecline = stickersVm::decline,
                            onArchive = stickersVm::archive,
                            onRestore = stickersVm::restore,
                            onOpenEdit = stickersVm::openEdit,
                            onEditTitleChange = stickersVm::updateEditTitle,
                            onEditSubtitleChange = stickersVm::updateEditSubtitle,
                            onSaveEdit = { stickersVm.saveEdit(true) },
                            onCloseEdit = stickersVm::closeEdit,
                            contentPadding = PaddingValues(start = dimens.lg, end = dimens.lg, top = dimens.hudContentTop, bottom = dimens.dockClearance + navBottom),
                        )
                    PotsySpace.VAULT ->
                        VaultScreen(
                            state = vaultState,
                            onFolderUriChange = vaultVm::updateFolderUri,
                            onConnect = vaultVm::connect,
                            onToggleFolder = vaultVm::toggleFolder,
                            onOpenNote = vaultVm::open,
                            onWikiLink = vaultVm::openWikiLink,
                            onStartEdit = vaultVm::startEdit,
                            onEditorChange = vaultVm::updateEditor,
                            onSave = vaultVm::save,
                            onCancelEdit = vaultVm::cancelEdit,
                            onNewNotePathChange = vaultVm::updateNewNotePath,
                            onCreateNote = vaultVm::createNote,
                            onStartRename = vaultVm::startRename,
                            onRenameDraftChange = vaultVm::updateRenameDraft,
                            onConfirmRename = vaultVm::confirmRename,
                            onCancelRename = vaultVm::cancelRename,
                            onDelete = vaultVm::deleteOpen,
                            onSearchQueryChange = vaultVm::updateSearchQuery,
                            onSearchModeChange = vaultVm::setSearchModeByIndex,
                            onRunSearch = vaultVm::runSearch,
                            onReindex = vaultVm::reindex,
                            onOpenGraph = { overlay = ShellOverlay.Graph },
                            contentPadding = PaddingValues(start = dimens.lg, end = dimens.lg, top = dimens.hudContentTop, bottom = dimens.dockClearance + navBottom),
                        )
                    PotsySpace.LINK ->
                        LinkTabs(
                            linkTab = linkTab,
                            onSelectTab = { linkTab = it },
                            companionState = companionState,
                            companionVm = companionVm,
                            teleState = teleState,
                            telephonyVm = telephonyVm,
                            aiHubState = aiHubState,
                            aiHubVm = aiHubVm,
                            settingsState = settingsState,
                            settingsVm = settingsVm,
                            onOpenActiveCall = { overlay = ShellOverlay.ActiveCall },
                        )
                }
            }

            // Скрим под HUD: градиент от voidBlack к прозрачному, чтобы чипы читались на любом фоне (P1-6).
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .height(LocalPotsyDimens.current.hudScrimHeight)
                    .background(
                        Brush.verticalGradient(
                            listOf(
                                colors.voidBlack.copy(alpha = 0.94f),
                                colors.voidBlack.copy(alpha = 0.62f),
                                colors.voidBlack.copy(alpha = 0f),
                            ),
                        ),
                    ),
            )

            HudStatusBar(
                status = hudStatus,
                onSettingsClick = {
                    spaceName = PotsySpace.LINK.name
                    linkTab = LINK_TAB_SYSTEM
                    overlay = null
                },
                onEsp32Click = {
                    spaceName = PotsySpace.LINK.name
                    linkTab = LINK_TAB_COMPANION
                    overlay = null
                },
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            )

            MorphingCommandDock(
                currentSpace = currentSpace,
                onSpaceSelected = { space ->
                    spaceName = space.name
                    overlay = null
                },
                modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding(),
                pttActive = coreState.pttActive,
                pttEnabled = coreState.voiceReady,
                onPttPress = coreVm::onPttStart,
                onPttRelease = coreVm::onPttRelease,
                expanded = dockExpanded,
                onExpandedChange = { dockExpanded = it },
            )

            // Подсказка по RECORD_AUDIO над доком: должна быть видна из любого пространства,
            // потому что PTT-кнопка дока доступна везде (в Core её показывает сам экран).
            voiceDockNotice(coreState, currentSpace)?.let { notice ->
                Text(
                    text = notice,
                    style = LocalPotsyTypography.current.monoSmall,
                    color = colors.textPrimary,
                    modifier =
                        Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = dimens.xl)
                            .padding(bottom = LocalPotsyDimens.current.dockHeight + dimens.md)
                            .clip(LocalPotsyShapes.current.pill)
                            .background(colors.glassElevated.copy(alpha = 0.92f))
                            .padding(horizontal = dimens.space14, vertical = dimens.sm),
                )
            }

            AnimatedVisibility(
                visible = overlay != null,
                enter = fadeIn(tween(220)) + scaleIn(tween(260), initialScale = 0.92f),
                exit = fadeOut(tween(160)) + scaleOut(tween(180), targetScale = 0.94f),
            ) {
                // Overlay-экраны рисуются поверх всего, включая HUD: отступаем системные бары,
                // иначе заголовок и кнопка «← Назад» уходят под строку статуса (её тапы перехватывает статус-бар).
                Box(Modifier.fillMaxSize().background(colors.voidBlack).systemBarsPadding()) {
                    when (val current = overlay) {
                        is ShellOverlay.Digest ->
                            DailyDigestScreen(
                                state = pulseState,
                                onBack = { overlay = null },
                                onRatePoint = pulseVm::ratePoint,
                                onTogglePromise = pulseVm::togglePromise,
                                onExportPhrase = pulseVm::exportPhrase,
                                modifier = Modifier.fillMaxSize(),
                            )
                        is ShellOverlay.Recording ->
                            RecordingDetailScreen(
                                state = recordingState,
                                onBack = { overlay = null },
                                onTogglePlay = recordingVm::togglePlay,
                                onSeek = recordingVm::seek,
                                onSelectTab = recordingVm::selectTab,
                                onStartRename = recordingVm::startRename,
                                onRenameDraftChange = recordingVm::updateRenameDraft,
                                onSaveRename = recordingVm::saveRename,
                                onCancelRename = recordingVm::cancelRename,
                                onStartLink = recordingVm::startLink,
                                onCancelLink = recordingVm::cancelLink,
                                onLinkContact = recordingVm::linkToContact,
                                onAskAgent = {
                                    coreVm.askAbout(current.id)
                                    overlay = null
                                    spaceName = PotsySpace.CORE.name
                                },
                                onExport = recordingVm::exportToObsidian,
                                onRetranscribe = recordingVm::retranscribe,
                                modifier = Modifier.fillMaxSize(),
                            )
                        is ShellOverlay.Graph ->
                            VaultGraphScreen(
                                documents = vaultState.documents,
                                edges = vaultState.edges,
                                scale = vaultState.graphScale,
                                panX = vaultState.graphPanX,
                                panY = vaultState.graphPanY,
                                onPan = vaultVm::panGraph,
                                onZoom = vaultVm::zoomGraph,
                                onReset = vaultVm::resetGraph,
                                onOpenNote = { path ->
                                    vaultVm.open(path)
                                    overlay = null
                                },
                                onBack = { overlay = null },
                                modifier = Modifier.fillMaxSize(),
                            )
                        is ShellOverlay.OutgoingPreview ->
                            OutgoingCallPreviewScreen(
                                state = teleState,
                                vm = telephonyVm,
                                onBack = { overlay = null },
                                modifier = Modifier.fillMaxSize(),
                            )
                        is ShellOverlay.ActiveCall ->
                            ActiveAiCallScreen(
                                state = teleState,
                                vm = telephonyVm,
                                onBack = { overlay = null },
                                modifier = Modifier.fillMaxSize(),
                            )
                        null -> Unit
                    }
                }
            }
        }
    }
}

/** Текст-подсказка над доком: в Core ошибки/статусы рисует сам экран, в остальных — ободок. */
internal fun voiceDockNotice(state: CoreAgentUiState, currentSpace: PotsySpace): String? =
    if (currentSpace == PotsySpace.CORE) null else state.voiceDockNotice

@Composable
private fun LinkTabs(
    linkTab: Int,
    onSelectTab: (Int) -> Unit,
    companionState: com.potslab.potsy.feature.companion.CompanionUiState,
    companionVm: CompanionViewModel,
    teleState: com.potslab.potsy.feature.telephony.TelephonyUiState,
    telephonyVm: TelephonyViewModel,
    aiHubState: com.potslab.potsy.feature.aihub.AiHubUiState,
    aiHubVm: AiHubViewModel,
    settingsState: com.potslab.potsy.feature.settings.SettingsUiState,
    settingsVm: SettingsViewModel,
    onOpenActiveCall: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val navBottom = with(LocalDensity.current) { WindowInsets.navigationBars.getBottom(this).toDp() }
    val linkPadding = PaddingValues(start = dimens.lg, end = dimens.lg, top = dimens.sm, bottom = dimens.dockClearance + navBottom)
    Column(Modifier.fillMaxSize().padding(top = dimens.linkContentTop)) {
        NeonTabRow(
            tabs = LINK_TABS,
            selectedIndex = linkTab,
            onSelect = onSelectTab,
            modifier = Modifier.fillMaxWidth().padding(horizontal = dimens.lg),
            accent = colors.neonAmber,
        )
        Box(Modifier.fillMaxWidth().padding(top = dimens.sm)) {
            when (linkTab) {
                LINK_TAB_COMPANION -> CompanionScreen(state = companionState, vm = companionVm, contentPadding = linkPadding)
                LINK_TAB_CALLS -> TelephonyScreen(state = teleState, vm = telephonyVm, contentPadding = linkPadding, onOpenActiveCall = onOpenActiveCall)
                LINK_TAB_AI_HUB -> AiHubScreen(state = aiHubState, vm = aiHubVm, contentPadding = linkPadding)
                else -> SettingsScreen(state = settingsState, vm = settingsVm, contentPadding = linkPadding)
            }
        }
    }
}
