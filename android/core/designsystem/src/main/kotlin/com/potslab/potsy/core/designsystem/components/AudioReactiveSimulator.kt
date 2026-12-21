package com.potslab.potsy.core.designsystem.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.common.AudioLevelBus
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion
import com.potslab.potsy.core.model.AudioLevel
import com.potslab.potsy.core.model.AvatarState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/**
 * Демо-панель / переключатель симуляции речи для аватара (docs/02 §5):
 * гоняет цикл `IDLE → LISTENING → THINKING → SPEAKING`, публикует
 * синтетические FFT-полосы (30 Гц, [AudioLevelBus.syntheticLevel]) в [onLevel]
 * и показывает текущие уровни. Ручной выбор фазы — по чипам.
 */
@Composable
fun AudioReactiveSimulator(
    state: AvatarState,
    onStateChange: (AvatarState) -> Unit,
    simulate: Boolean,
    onSimulateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    level: AudioLevel = AudioLevel.Silent,
    onLevel: ((AudioLevel) -> Unit)? = null,
    cycleStates: List<AvatarState> =
        listOf(
            AvatarState.IDLE,
            AvatarState.LISTENING,
            AvatarState.THINKING,
            AvatarState.SPEAKING,
        ),
    cycleMillis: Long = 2600L,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current
    val reduced = LocalReducedMotion.current

    val latestOnStateChange by rememberUpdatedState(onStateChange)
    val latestOnLevel by rememberUpdatedState(onLevel)
    val latestState by rememberUpdatedState(state)

    LaunchedEffect(simulate, cycleStates, cycleMillis) {
        if (!simulate || cycleStates.isEmpty()) return@LaunchedEffect
        var index = cycleStates.indexOf(latestState).coerceAtLeast(0)
        while (isActive) {
            val phase = cycleStates[index % cycleStates.size]
            latestOnStateChange(phase)
            val frames = (cycleMillis / 33L).coerceAtLeast(1L)
            var tick = 0L
            for (frame in 0 until frames) {
                val synthetic = AudioLevelBus.syntheticLevel(phase, tick)
                latestOnLevel?.invoke(synthetic)
                tick++
                delay(33L)
            }
            index++
        }
    }

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        active = simulate,
        borderColors = colors.gradientAgent,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Audio Reactivity", style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = if (simulate) "Симуляция речи · 30 Гц" else "Реакция на звук выключена",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
            SimulatorToggle(enabled = simulate, onToggle = onSimulateChange)
        }

        Spacer(Modifier.height(dimens.md))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            for (phase in cycleStates) {
                val selected = phase == state
                val accent = colors.semanticAccent(phase)
                Box(
                    modifier =
                        Modifier.weight(1f)
                            .clip(shapes.sm)
                            .background(if (selected) accent.copy(alpha = 0.16f) else Color.Transparent)
                            .border(1.dp, if (selected) accent.copy(alpha = 0.7f) else colors.glassStroke, shapes.sm)
                            .clickable { onStateChange(phase) }
                            .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = shortPhaseLabel(phase),
                        style = typography.monoMicro,
                        color = if (selected) accent else colors.textSecondary,
                    )
                }
            }
        }

        Spacer(Modifier.height(dimens.md))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            LevelBar("RMS", level.rms, colors.neonCyan, Modifier.weight(1f))
            LevelBar("LOW", level.low, colors.neonMint, Modifier.weight(1f))
            LevelBar("MID", level.mid, colors.neonViolet, Modifier.weight(1f))
            LevelBar("HIGH", level.high, colors.neonAmber, Modifier.weight(1f))
        }

        if (reduced) {
            Spacer(Modifier.height(dimens.sm))
            Text(
                text = "Reduced Motion: аватар статичен",
                style = typography.monoMicro,
                color = colors.neonAmber,
            )
        }
    }
}

private fun shortPhaseLabel(state: AvatarState): String =
    when (state) {
        AvatarState.IDLE -> "IDLE"
        AvatarState.LISTENING -> "LISTEN"
        AvatarState.THINKING -> "THINK"
        AvatarState.SPEAKING -> "SPEAK"
        AvatarState.AMBIENT_REC -> "REC"
        AvatarState.CALL_ACTIVE -> "CALL"
        AvatarState.OFFLINE_ERROR -> "ERROR"
    }

@Composable
private fun SimulatorToggle(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val colors = LocalPotsyColors.current
    val shapes = LocalPotsyShapes.current
    val reduced = LocalReducedMotion.current
    val knobOffset by
        animateDpAsState(
            targetValue = if (enabled) 22.dp else 3.dp,
            animationSpec = tween(durationMillis = if (reduced) 0 else 180),
            label = "simToggleKnob",
        )
    Box(
        modifier =
            Modifier.width(46.dp)
                .height(26.dp)
                .clip(shapes.pill)
                .background(
                    if (enabled) colors.neonCyan.copy(alpha = 0.25f) else colors.glassStroke,
                    shapes.pill,
                )
                .border(
                    1.dp,
                    if (enabled) colors.neonCyan.copy(alpha = 0.7f) else colors.glassStroke,
                    shapes.pill,
                )
                .toggleable(value = enabled, role = Role.Switch, onValueChange = onToggle)
                .semantics { contentDescription = "Симуляция речи" },
    ) {
        Box(
            Modifier.offset(x = knobOffset)
                .padding(top = 3.dp)
                .size(20.dp)
                .clip(shapes.circle)
                .background(if (enabled) colors.neonCyan else colors.textSecondary)
        )
    }
}

@Composable
private fun LevelBar(label: String, value: Float, color: Color, modifier: Modifier = Modifier) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val shapes = LocalPotsyShapes.current
    val fraction = value.coerceIn(0f, 1f)
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = typography.monoMicro, color = colors.textMuted)
            Spacer(Modifier.weight(1f))
            Text(
                text = "${(fraction * 100).toInt()}",
                style = typography.monoMicro,
                color = if (fraction > 0.02f) color else colors.textMuted,
            )
        }
        Spacer(Modifier.height(4.dp))
        Box(
            Modifier.fillMaxWidth()
                .height(4.dp)
                .clip(shapes.pill)
                .background(colors.glassStroke)
        ) {
            if (fraction > 0f) {
                Box(
                    Modifier.fillMaxWidth(fraction)
                        .height(4.dp)
                        .clip(shapes.pill)
                        .background(color)
                )
            }
        }
    }
}
