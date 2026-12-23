package com.potslab.potsy.feature.pulse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySwitchRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.DigestPoint
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.QuoteCard

/**
 * Экран «Итоги дня» (Pulse → виджет «Итоги дня»): статистика, тезисы с 👍/👎,
 * фокус на завтра, обещания и экспорт графической карточки «Фраза дня».
 */
@Composable
fun DailyDigestScreen(
    state: PulseUiState,
    onBack: () -> Unit,
    onRatePoint: (String, Int) -> Unit,
    onTogglePromise: (String) -> Unit,
    onExportPhrase: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.xl, bottom = DefaultPotsyDimens.xl),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val scroll = rememberScrollState()
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .verticalScroll(scroll)
                .padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.space14),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyButton(text = "← Назад", onClick = onBack, accent = colors.textSecondary)
            Column(Modifier.weight(1f)) {
                Text(text = "Итоги дня", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = state.digest?.date ?: "—",
                    style = typography.monoMicro,
                    color = colors.neonCyan,
                )
            }
            PotsyBadge(text = "DIGEST", color = colors.neonCyan)
        }

        val digest = state.digest
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.space10), modifier = Modifier.fillMaxWidth()) {
            StatCard("Запись", "${digest?.recordingMinutes ?: 0} мин", colors.neonCyan, Modifier.weight(1f))
            StatCard("Разговоры", "${digest?.conversations ?: 0}", colors.neonViolet, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.space10), modifier = Modifier.fillMaxWidth()) {
            StatCard("Серия дней", "${digest?.streakDays ?: 0}", colors.neonMint, Modifier.weight(1f))
            StatCard("Записей", "${digest?.recordingsCount ?: state.recordings.size}", colors.neonAmber, Modifier.weight(1f))
        }

        PotsySectionHeader(
            title = "Ключевые тезисы",
            subtitle = "Оцените полезность — 👍 / 👎",
            accent = colors.neonViolet,
        )
        state.digestPoints.forEach { point ->
            DigestPointCard(point = point, onRate = { onRatePoint(point.id, it) })
        }

        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(colors.neonCyan, colors.neonViolet),
            active = true,
        ) {
            Text(text = "ФОКУС НА ЗАВТРА", style = typography.monoMicro, color = colors.neonCyan)
            Spacer(Modifier.height(dimens.space6))
            Text(
                text = digest?.focusTomorrow ?: "Планов на завтра пока нет",
                style = typography.bodyLarge,
                color = colors.textPrimary,
            )
        }

        PotsySectionHeader(
            title = "Держу слово",
            subtitle = "Обещания из разговоров и встреч",
            accent = colors.neonMint,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan)) {
            state.promises.forEach { promise ->
                PromiseRow(promise, onTogglePromise)
            }
        }

        PhraseOfDayCard(
            phrase = state.phrase,
            exported = state.exportedPhrase,
            message = state.message,
            onExport = onExportPhrase,
        )
    }
}

@Composable
private fun StatCard(label: String, value: String, accent: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = modifier,
        borderColors = listOf(accent, accent.copy(alpha = 0.4f)),
        contentPadding = PaddingValues(dimens.space14),
    ) {
        Text(text = label.uppercase(), style = typography.monoMicro, color = colors.textSecondary)
        Spacer(Modifier.height(dimens.xs))
        Text(text = value, style = typography.headlineMedium, color = accent)
    }
}

@Composable
private fun DigestPointCard(point: DigestPoint, onRate: (Int) -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val accent =
        when (point.rating) {
            1 -> colors.neonMint
            -1 -> colors.danger
            else -> colors.neonViolet
        }
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(accent.copy(alpha = 0.75f), accent.copy(alpha = 0.3f)),
    ) {
        Text(text = point.text, style = typography.bodyMedium, color = colors.textPrimary)
        Spacer(Modifier.height(dimens.space6))
        Row(horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyChip(
                text = "👍 Полезно",
                selected = point.rating == 1,
                onClick = { onRate(1) },
                accent = colors.neonMint,
            )
            PotsyChip(
                text = "👎 Мимо",
                selected = point.rating == -1,
                onClick = { onRate(-1) },
                accent = colors.danger,
            )
        }
    }
}

@Composable
private fun PromiseRow(promise: PromiseItem, onTogglePromise: (String) -> Unit) {
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PotsySwitchRow(
        title = promise.text,
        subtitle =
            listOfNotNull(
                promise.contact?.let { "Контакту: $it" },
                promise.dueAt?.let { "до ${Formatters.formatDate(it)}" },
            ).joinToString(" · "),
        checked = promise.fulfilled,
        onCheckedChange = { onTogglePromise(promise.id) },
        accent = colors.neonMint,
    )
    if (promise.fulfilled) {
        Text(text = "Выполнено", style = typography.monoMicro, color = colors.neonMint)
    }
}

@Composable
private fun PhraseOfDayCard(
    phrase: QuoteCard?,
    exported: Boolean,
    message: String?,
    onExport: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonPulseMagenta, colors.neonViolet, colors.neonAmber),
        active = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = "ФРАЗА ДНЯ", style = typography.monoMicro, color = colors.neonPulseMagenta, modifier = Modifier.weight(1f))
            PotsyBadge(text = "QUOTE CARD", color = colors.neonViolet)
        }
        Spacer(Modifier.height(dimens.sm))
        Text(
            text = "«${phrase?.text ?: "…"}»",
            style = typography.titleMedium,
            color = colors.textPrimary,
        )
        Spacer(Modifier.height(dimens.space6))
        Text(
            text = listOfNotNull(phrase?.author, phrase?.context).joinToString(" · "),
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(dimens.space10))
        PotsyButton(
            text = if (exported) "Карточка сохранена" else "Экспортировать карточку",
            onClick = onExport,
            accent = colors.neonPulseMagenta,
            filled = !exported,
            glyph = if (exported) com.potslab.potsy.core.designsystem.components.PotsyGlyph.CHECK else null,
        )
        if (message != null) {
            Spacer(Modifier.height(dimens.space6))
            Text(text = message, style = typography.monoMicro, color = colors.neonMint)
        }
    }
}
