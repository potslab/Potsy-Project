package com.potslab.potsy

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.avatar.ParticleBudget
import com.potslab.potsy.core.designsystem.components.AudioReactiveSimulator
import com.potslab.potsy.core.designsystem.components.AudioWaveform
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.HudStatus
import com.potslab.potsy.core.designsystem.components.HudStatusBar
import com.potslab.potsy.core.designsystem.components.MarkdownLite
import com.potslab.potsy.core.designsystem.components.MorphingCommandDock
import com.potslab.potsy.core.designsystem.components.NeonTabRow
import com.potslab.potsy.core.designsystem.components.PotsyGlyph
import com.potslab.potsy.core.designsystem.components.PotsyGlyphIcon
import com.potslab.potsy.core.designsystem.components.SignalRing
import com.potslab.potsy.core.designsystem.components.SpatialDeck
import com.potslab.potsy.core.designsystem.components.WaveformSpeakerSegment
import com.potslab.potsy.core.designsystem.components.rememberPotsyHaptics
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.PotsyTheme
import com.potslab.potsy.core.designsystem.theme.isSystemReducedMotion
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.PotsySpace
import com.potslab.potsy.core.model.RoutingProfile
import kotlin.math.abs
import kotlin.math.sin
import kotlinx.coroutines.delay

private val DEMO_AMPLITUDES: List<Float> =
    List(72) { i ->
        val envelope = 0.55f + 0.45f * abs(sin(i * 0.11f))
        val wave = 0.35f + 0.65f * abs(sin(i * 0.37f + 0.4f))
        (envelope * wave).coerceIn(0.08f, 1f)
    }

private const val DEMO_NOTE: String =
    "---\n" +
        "title: Встреча с курьером\n" +
        "date: 2026-12-21\n" +
        "source: PHONE\n" +
        "tags: [meetings, courier]\n" +
        "---\n" +
        "\n" +
        "# Доставка и время\n" +
        "\n" +
        "Курьер уточнил время **доставки** к 15:30. Связанные заметки: " +
        "[[Daily/2026-12-21]] и [[Ideas/Вечерняя доставка|идея]].\n" +
        "\n" +
        "## Задачи\n" +
        "- [x] Подтвердить время\n" +
        "- [ ] Напомнить пользователю за 15 минут\n" +
        "\n" +
        "## Заметки\n" +
        "> Локальная модель обработала звонок без сети.\n" +
        "\n" +
        "1. Записать саммари\n" +
        "2. Создать стикер напоминания\n" +
        "\n" +
        "```kotlin\n" +
        "val summary = agent.summarize(transcript)\n" +
        "```\n" +
        "\n" +
        "---\n"

@Composable
fun DemoApp() {
    val systemReduced = isSystemReducedMotion()
    var reducedOverride by remember { mutableStateOf<Boolean?>(null) }
    val reduced = reducedOverride ?: systemReduced
    PotsyTheme(reducedMotion = reduced) {
        DemoShowcase(reduced = reduced, onReducedChange = { reducedOverride = it })
    }
}

@Composable
fun DemoShowcase(reduced: Boolean, onReducedChange: (Boolean) -> Unit) {
    val dimens = LocalPotsyDimens.current
    var currentSpace by remember { mutableStateOf(PotsySpace.CORE) }
    var avatarState by remember { mutableStateOf(AvatarState.IDLE) }
    var simulate by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf(AudioLevel.Silent) }
    var pttActive by remember { mutableStateOf(false) }
    var pttTick by remember { mutableIntStateOf(0) }
    var dockExpanded by remember { mutableStateOf(false) }
    val haptics = rememberPotsyHaptics()
    val colors = LocalPotsyColors.current

    LaunchedEffect(pttTick) {
        if (pttTick == 0) return@LaunchedEffect
        delay(1100)
        if (!simulate) avatarState = AvatarState.SPEAKING
        delay(1400)
        if (!simulate) avatarState = AvatarState.IDLE
    }

    val status =
        HudStatus(
            esp32Name = "ESP32",
            batteryPercent = 74,
            esp32Linked = true,
            recording = avatarState == AvatarState.AMBIENT_REC || avatarState == AvatarState.CALL_ACTIVE,
            routingProfile = RoutingProfile.AIR_GAP,
        )

    Box(Modifier.fillMaxSize()) {
        SpatialDeck(
            currentSpace = currentSpace,
            onSpaceChange = { currentSpace = it },
            modifier = Modifier.fillMaxSize(),
            avatarState = avatarState,
            simulateAudio = simulate,
            reducedMotion = reduced,
            haptics = haptics,
        ) {
            when (space) {
                PotsySpace.CORE ->
                    CoreDemoPage(
                        avatarState = avatarState,
                        onAvatarStateChange = {
                            simulate = false
                            avatarState = it
                        },
                        onSimulatorStateChange = { avatarState = it },
                        simulate = simulate,
                        onSimulateChange = { simulate = it },
                        level = level,
                        onLevel = { level = it },
                        reduced = reduced,
                        onReducedChange = onReducedChange,
                    )
                PotsySpace.PULSE -> PulseDemoPage()
                PotsySpace.STICKERS -> StickersDemoPage()
                PotsySpace.VAULT -> VaultDemoPage()
                PotsySpace.LINK -> LinkDemoPage()
            }
        }

        HudStatusBar(
            status = status,
            onSettingsClick = { currentSpace = PotsySpace.LINK },
            modifier = Modifier.align(Alignment.TopCenter),
            onEsp32Click = { currentSpace = PotsySpace.LINK },
        )

        MorphingCommandDock(
            currentSpace = currentSpace,
            onSpaceSelected = { currentSpace = it },
            modifier =
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = dimens.xl),
            pttActive = pttActive,
            onPttPress = {
                pttActive = true
                if (!simulate) avatarState = AvatarState.LISTENING
            },
            onPttRelease = {
                pttActive = false
                if (!simulate && avatarState == AvatarState.LISTENING) {
                    avatarState = AvatarState.THINKING
                    pttTick++
                }
            },
            expanded = dockExpanded,
            onExpandedChange = { dockExpanded = it },
            haptics = haptics,
        )

        Text(
            text = "K2 · ${currentSpace.label}",
            style = LocalPotsyTypography.current.monoMicro,
            color = colors.textMuted,
            modifier =
                Modifier.align(Alignment.BottomStart)
                    .navigationBarsPadding()
                    .padding(start = dimens.lg, bottom = dimens.space6),
        )
    }
}

@Composable
private fun PageColumn(content: @Composable () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val scroll = rememberScrollState()
    Column(
        modifier =
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.statusBars)
                .verticalScroll(scroll)
                .padding(top = dimens.coreContentTop, start = dimens.lg, end = dimens.lg, bottom = dimens.screenBottomInset),
        verticalArrangement = Arrangement.spacedBy(dimens.lg),
    ) {
        content()
    }
}

@Composable
private fun CoreDemoPage(
    avatarState: AvatarState,
    onAvatarStateChange: (AvatarState) -> Unit,
    onSimulatorStateChange: (AvatarState) -> Unit,
    simulate: Boolean,
    onSimulateChange: (Boolean) -> Unit,
    level: AudioLevel,
    onLevel: (AudioLevel) -> Unit,
    reduced: Boolean,
    onReducedChange: (Boolean) -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PageColumn {
        // Место под hero-аватар: центр 0.30·H, бокс 280dp (низ ~0.30·H + 140dp),
        // плюс statusBars inset и 84dp шапки — отступ согласован с bounds hero.
        Spacer(Modifier.height(dimens.heroSpacerHeight))

        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(dimens.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (state in AvatarState.entries) {
                val selected = state == avatarState
                val accent = colors.semanticAccent(state)
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(dimens.radiusPill))
                            .background(if (selected) accent.copy(alpha = 0.18f) else Color.Transparent)
                            .border(dimens.borderThin, if (selected) accent else colors.glassStroke, RoundedCornerShape(dimens.radiusPill))
                            .clickable { onAvatarStateChange(state) }
                            .padding(horizontal = dimens.md, vertical = dimens.sm),
                ) {
                    Text(
                        text = state.name,
                        style = typography.monoMicro,
                        color = if (selected) accent else colors.textSecondary,
                    )
                }
            }
        }

        AudioReactiveSimulator(
            state = avatarState,
            onStateChange = onSimulatorStateChange,
            simulate = simulate,
            onSimulateChange = onSimulateChange,
            level = level,
            onLevel = onLevel,
        )

        GlassCard(Modifier.fillMaxWidth(), active = reduced) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Reduced Motion", style = typography.titleMedium, color = colors.textPrimary)
                    Text(
                        text = if (reduced) "Статичный мягкий режим включён" else "Анимации активны",
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                    )
                }
                Box(
                    modifier =
                        Modifier.clip(RoundedCornerShape(dimens.radiusPill))
                            .border(dimens.borderThin, colors.neonAmber, RoundedCornerShape(dimens.radiusPill))
                            .clickable { onReducedChange(!reduced) }
                            .padding(horizontal = dimens.md, vertical = dimens.sm),
                ) {
                    Text(
                        text = if (reduced) "Вкл" else "Выкл",
                        style = typography.monoMicro,
                        color = colors.neonAmber,
                    )
                }
            }
            Spacer(Modifier.height(dimens.sm))
            val tier = ParticleBudget.detectTier()
            Text(
                text =
                    "Бюджет частиц: тир ${tier.name} → ${ParticleBudget.budgetFor(tier)} " +
                        "(макс ${ParticleBudget.MAX_PARTICLES})",
                style = typography.monoMicro,
                color = colors.textMuted,
            )
        }

        NoteCard()

        RecordingCard()

        TabsCard()
    }
}

@Composable
private fun NoteCard() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    var lastLink by remember { mutableStateOf<String?>(null) }
    GlassCard(Modifier.fillMaxWidth()) {
        Text("MarkdownLite", style = typography.titleMedium, color = colors.textPrimary)
        Spacer(Modifier.height(dimens.sm))
        MarkdownLite(
            markdown = DEMO_NOTE,
            onWikiLinkClick = { target -> lastLink = target },
        )
        lastLink?.let { target ->
            Spacer(Modifier.height(dimens.sm))
            Text(
                text = "Открыт wikilink: $target",
                style = typography.monoSmall,
                color = colors.neonMint,
            )
        }
    }
}

@Composable
private fun RecordingCard() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    var progress by remember { mutableFloatStateOf(0.42f) }
    GlassCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Запись встречи", style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "12:41 · PHONE · LOCAL",
                    style = typography.monoMicro,
                    color = colors.neonMint,
                )
            }
            SignalRing(progress = 0.74f, modifier = Modifier.size(dimens.signalRingLarge), pulsing = true) {
                PotsyGlyphIcon(PotsyGlyph.RECORD, colors.neonPulseMagenta, Modifier.size(dimens.space14))
            }
        }
        Spacer(Modifier.height(dimens.md))
        AudioWaveform(
            amplitudes = DEMO_AMPLITUDES,
            progress = progress,
            onSeek = { progress = it },
            modifier = Modifier.fillMaxWidth(),
            speakerSegments =
                listOf(
                    WaveformSpeakerSegment(0.0f, 0.35f, colors.neonCyan),
                    WaveformSpeakerSegment(0.35f, 0.62f, colors.neonViolet),
                    WaveformSpeakerSegment(0.62f, 1.0f, colors.neonMint),
                ),
        )
        Spacer(Modifier.height(dimens.sm))
        Text(
            text = "Позиция: ${(progress * 100).toInt()}% — тап/драг по waveform",
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
    }
}

@Composable
private fun TabsCard() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    var tab by remember { mutableIntStateOf(0) }
    val tabs = listOf("Саммари", "Транскрипт", "Стикеры")
    GlassCard(Modifier.fillMaxWidth()) {
        NeonTabRow(tabs = tabs, selectedIndex = tab, onSelect = { tab = it })
        Spacer(Modifier.height(dimens.md))
        val body =
            when (tab) {
                0 -> "Курьер подтвердил доставку к 15:30; пользователю нужен стикер-напоминание."
                1 -> "«Алло, добрый день! Доставка сегодня после трёх…» — реплики с диаризацией."
                else -> "TASK: напомнить за 15 минут · PROMISE: подтвердить время · 2 стикера."
            }
        Text(body, style = typography.bodyMedium, color = colors.textPrimary)
    }
}

@Composable
private fun PulseDemoPage() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PageColumn {
        Spacer(Modifier.height(dimens.signalRingLarge))
        GlassCard(Modifier.fillMaxWidth(), active = true) {
            Text("Итоги дня", style = typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(dimens.space6))
            Text(
                text = "5 записей · 18 стикеров · 2 обещания · фокус вечера — доставка",
                style = typography.bodyMedium,
                color = colors.textSecondary,
            )
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Text("Новые стикеры", style = typography.titleMedium, color = colors.textPrimary)
            Spacer(Modifier.height(dimens.space6))
            Text(
                text = "TASK · Напомнить за 15 минут\nPROMISE · Подтвердить время доставки",
                style = typography.monoSmall,
                color = colors.neonMint,
            )
        }
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Фраза дня", style = typography.titleMedium, color = colors.textPrimary)
                    Text(
                        text = "«Порядок — это память, которую не нужно держать в голове»",
                        style = typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
                SignalRing(progress = 0.65f, modifier = Modifier.size(dimens.signalRingMedium), color = colors.neonViolet) {
                    PotsyGlyphIcon(PotsyGlyph.PULSE, colors.neonViolet, Modifier.size(dimens.space14))
                }
            }
        }
    }
}

@Composable
private fun StickersDemoPage() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val items =
        listOf(
            Triple("TASK", "Напомнить за 15 минут", colors.neonCyan),
            Triple("PROMISE", "Подтвердить время доставки", colors.neonMint),
            Triple("CALL_DRAFT", "Перезвонить курьеру в 15:00", colors.neonAmber),
            Triple("NOTE_IDEA", "Вечерняя доставка", colors.neonViolet),
        )
    PageColumn {
        Spacer(Modifier.height(dimens.signalRingLarge))
        for ((type, text, accent) in items) {
            GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(accent, accent.copy(alpha = 0.4f))) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(type, style = typography.monoMicro, color = accent)
                        Spacer(Modifier.height(dimens.xs))
                        Text(text, style = typography.bodyMedium, color = colors.textPrimary)
                    }
                    SignalRing(progress = 0.86f, modifier = Modifier.size(dimens.signalRingSmall), color = accent)
                }
            }
        }
    }
}

@Composable
private fun VaultDemoPage() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PageColumn {
        Spacer(Modifier.height(dimens.signalRingLarge))
        GlassCard(Modifier.fillMaxWidth(), active = true) {
            Text("Vault · Daily/2026-12-21.md", style = typography.monoSmall, color = colors.textSecondary)
            Spacer(Modifier.height(dimens.sm))
            MarkdownLite(markdown = DEMO_NOTE, onWikiLinkClick = {})
        }
    }
}

@Composable
private fun LinkDemoPage() {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    var tab by remember { mutableIntStateOf(0) }
    PageColumn {
        Spacer(Modifier.height(dimens.signalRingLarge))
        GlassCard(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("ESP32-S3 · Cube", style = typography.titleMedium, color = colors.textPrimary)
                    Text(
                        text = "LINKED · fw 0.1.0 · буфер 12 КБ",
                        style = typography.monoMicro,
                        color = colors.neonMint,
                    )
                }
                SignalRing(progress = 0.74f, modifier = Modifier.size(dimens.touchTarget), color = colors.neonMint) {
                    Text("74%", style = typography.monoMicro, color = colors.neonMint)
                }
            }
        }
        GlassCard(Modifier.fillMaxWidth()) {
            NeonTabRow(
                tabs = listOf("Компаньон", "Звонки", "AI Hub", "Система"),
                selectedIndex = tab,
                onSelect = { tab = it },
                accent = colors.neonAmber,
            )
            Spacer(Modifier.height(dimens.md))
            Text(
                text =
                    when (tab) {
                        0 -> "Спаривание по 6-значному коду, профиль кнопок 3+тач."
                        1 -> "Режимы A/B/C, SIP, секретарь и расписание звонков."
                        2 -> "Профили маршрутизации, LLM/STT/TTS-каталоги, бенчмарк."
                        else -> "Разрешения инструментов, MCP, приватность и Air-Gap."
                    },
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
        }
    }
}
