package com.potslab.potsy.core.designsystem.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.LocalPotsyShapes
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.designsystem.theme.LocalReducedMotion
import com.potslab.potsy.core.designsystem.theme.kineticTextStyle
import com.potslab.potsy.core.model.RoutingProfile

/** Модель верхнего HUD (docs/02 §5): ESP32/батарея, REC, профиль, настройки. */
@Immutable
data class HudStatus(
    val esp32Name: String = "ESP32",
    val batteryPercent: Int = 74,
    val esp32Linked: Boolean = true,
    val recording: Boolean = false,
    val routingProfile: RoutingProfile = RoutingProfile.AIR_GAP,
)

@Composable
fun HudStatusBar(
    status: HudStatus,
    onSettingsClick: () -> Unit,
    modifier: Modifier = Modifier,
    onEsp32Click: (() -> Unit)? = null,
) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val dimens = LocalPotsyDimens.current
    val shapes = LocalPotsyShapes.current
    val reduced = LocalReducedMotion.current

    val toneColor = colors.routingAccent(status.routingProfile)
    val batteryColor = if (status.esp32Linked) colors.neonMint else colors.textMuted
    val linkColor = if (status.esp32Linked) colors.neonMint else colors.neonAmber
    val linkLabel = if (status.esp32Linked) "в сети" else "не в сети"

    // Пульс REC живёт только пока идёт запись и анимации не отключены.
    val recPulse: Float =
        if (status.recording && !reduced) {
            val recTransition = rememberInfiniteTransition(label = "hudRec")
            val pulse by
                recTransition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1f,
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(durationMillis = 900, easing = LinearEasing),
                            repeatMode = RepeatMode.Reverse,
                        ),
                    label = "recPulse",
                )
            pulse
        } else {
            1f
        }

    // HUD сам держит safe area status bar (edge-to-edge у всех потребителей).
    Row(
        modifier =
            modifier.fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .padding(horizontal = dimens.lg, vertical = dimens.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(dimens.sm),
    ) {
        // ESP32 батарея и статус связи — два отдельных чипа (не «Potsy 74% LINKED» одной строкой).
        Row(
            modifier =
                Modifier.clip(shapes.pill)
                    .background(colors.glassElevated.copy(alpha = 0.62f))
                    .border(1.dp, colors.glassStroke, shapes.pill)
                    .heightIn(min = 32.dp)
                    .let { base ->
                        onEsp32Click?.let { onEsp -> base.clickable(onClick = onEsp) } ?: base
                    }
                    .padding(horizontal = dimens.md, vertical = dimens.space6),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dimens.space6),
        ) {
            Box(
                Modifier.size(7.dp)
                    .clip(shapes.circle)
                    .background(batteryColor)
            )
            Text(
                text = "${status.esp32Name} · ${status.batteryPercent}%",
                style = typography.monoMicro,
                color = batteryColor,
            )
        }

        Row(
            modifier =
                Modifier.clip(shapes.pill)
                    .background(linkColor.copy(alpha = 0.10f))
                    .border(1.dp, linkColor.copy(alpha = 0.45f), shapes.pill)
                    .padding(horizontal = dimens.md, vertical = dimens.space6),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(dimens.space6),
        ) {
            Box(
                Modifier.size(7.dp)
                    .clip(shapes.circle)
                    .background(linkColor)
            )
            Text(
                text = linkLabel,
                style = kineticTextStyle(typography.monoMicro, active = status.esp32Linked, reducedMotion = reduced),
                color = linkColor,
            )
        }

        if (status.recording) {
            Row(
                modifier =
                    Modifier.clip(shapes.pill)
                        .background(colors.neonPulseMagenta.copy(alpha = 0.14f))
                        .border(1.dp, colors.neonPulseMagenta.copy(alpha = 0.45f), shapes.pill)
                        .padding(horizontal = dimens.md, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    Modifier.size(7.dp)
                        .clip(shapes.circle)
                        .background(colors.neonPulseMagenta.copy(alpha = recPulse))
                )
                Text(
                    text = "REC",
                    style = kineticTextStyle(typography.monoMicro, active = status.recording, reducedMotion = reduced),
                    color = colors.neonPulseMagenta,
                )
            }
        }

        Spacer(Modifier.weight(1f))

        Row(
            modifier =
                Modifier.clip(shapes.pill)
                    .background(toneColor.copy(alpha = 0.10f))
                    .border(1.dp, toneColor.copy(alpha = 0.45f), shapes.pill)
                    .padding(horizontal = dimens.md, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(text = status.routingProfile.label, style = typography.monoMicro, color = toneColor)
        }

        // Кнопка настроек: touch target ≥ 48dp.
        Box(
            modifier =
                Modifier.size(dimens.touchTarget)
                    .clip(shapes.circle)
                    .clickable(onClickLabel = "Настройки", role = Role.Button, onClick = onSettingsClick),
            contentAlignment = Alignment.Center,
        ) {
            PotsyGlyphIcon(
                glyph = PotsyGlyph.SETTINGS,
                color = colors.textSecondary,
                modifier = Modifier.size(22.dp),
                contentDescription = "Настройки",
            )
        }
    }
}
