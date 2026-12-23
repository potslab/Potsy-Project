package com.potslab.potsy.feature.aihub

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
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.NeonTabRow
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsyProgress
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySliderRow
import com.potslab.potsy.core.designsystem.components.PotsySwitchRow
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.GigaAmVariant
import com.potslab.potsy.core.model.LiteRtModelInfo
import com.potslab.potsy.core.model.ModelDownloadState
import com.potslab.potsy.core.model.OpenAiProvider
import com.potslab.potsy.core.model.PiperVoice
import com.potslab.potsy.core.model.RoutingProfile
import com.potslab.potsy.core.model.SttEngine
import com.potslab.potsy.core.model.TtsEngine

/**
 * AI Hub (пространство LINK → вкладка «AI Hub»): профили маршрутизации, OpenAI-compatible
 * провайдеры, LiteRT-LM с HF-браузером и бенчмарком, Embeddings, STT GigaAM-v4 и TTS Piper.
 */
@Composable
fun AiHubScreen(
    state: AiHubUiState,
    vm: AiHubViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.lg, bottom = DefaultPotsyDimens.screenBottomInset),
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
        verticalArrangement = Arrangement.spacedBy(dimens.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = "AI Hub", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Профиль: ${state.routingProfile.label} · Main: ${state.mainConfig.model}",
                    style = typography.monoMicro,
                    color = colors.neonAmber,
                )
            }
            PotsyBadge(text = "AI HUB", color = colors.neonAmber)
        }
        if (state.message != null) {
            PotsyBadge(text = state.message, color = colors.neonMint)
        }
        NeonTabRow(
            tabs = AiHubUiState.SECTIONS,
            selectedIndex = state.section,
            onSelect = vm::selectSection,
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonAmber,
        )
        when (state.section) {
            0 -> RoutingSection(state, vm)
            1 -> LlmSection(state, vm)
            2 -> LiteRtSection(state, vm)
            3 -> EmbeddingsSection(state, vm)
            4 -> SttSection(state, vm)
            else -> TtsSection(state, vm)
        }
    }
}

@Composable
private fun RoutingSection(state: AiHubUiState, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PotsySectionHeader(
        title = "Профили маршрутизации",
        subtitle = "Air-Gap Local · Локально → облако · Облако → локально · Гибридный",
        accent = colors.neonAmber,
    )
    RoutingProfile.entries.forEach { profile ->
        val active = profile == state.routingProfile
        GlassCard(
            modifier = Modifier.fillMaxWidth(),
            borderColors = listOf(colors.neonAmber, if (active) colors.neonCyan else colors.glassStroke),
            active = active,
            onClick = { vm.setRoutingProfile(profile) },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                Text(text = profile.label, style = typography.titleMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
                PotsyBadge(text = profile.name, color = colors.neonAmber)
                if (active) PotsyBadge(text = "АКТИВЕН", color = colors.neonMint)
            }
            Text(text = routingDescription(profile), style = typography.bodyMedium, color = colors.textSecondary)
        }
    }
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
        Text(text = "ТЕКУЩИЕ МАРШРУТЫ", style = typography.monoMicro, color = colors.neonCyan)
        Spacer(Modifier.height(dimens.space6))
        Text(
            text = "Main: ${state.mainConfig.providerName} · ${state.mainConfig.model} · temp ${state.mainConfig.temperature}",
            style = typography.monoSmall,
            color = colors.textPrimary,
        )
        Text(
            text = "Background: ${state.backgroundConfig.providerName} · ${state.backgroundConfig.model}",
            style = typography.monoSmall,
            color = colors.textSecondary,
        )
        Text(
            text = "Провайдеров в каталоге: ${state.providers.size} · Включено: ${state.providers.count { it.enabled }}",
            style = typography.monoMicro,
            color = colors.textMuted,
        )
    }
}

private fun routingDescription(profile: RoutingProfile): String =
    when (profile) {
        RoutingProfile.AIR_GAP -> "Всё локально: LiteRT-LM, GigaAM-v4, Piper. Облачные запросы заблокированы."
        RoutingProfile.LOCAL_CLOUD -> "Основная работа на устройстве, тяжёлые задачи уходят в облако."
        RoutingProfile.CLOUD_LOCAL -> "Основная модель в облаке, последовательные задачи — локально."
        RoutingProfile.HYBRID -> "Агент сам выбирает локальную или облачную модель по типу задачи."
    }

@Composable
private fun LlmSection(state: AiHubUiState, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PotsySectionHeader(
        title = "OpenAI-compatible провайдеры",
        subtitle = "Base URL, ключ, заголовки, таймаут, тест подключения и выбор моделей",
        accent = colors.neonCyan,
    )
    PotsyButton(text = "+ Добавить провайдера", onClick = vm::startNewProvider, accent = colors.neonCyan, filled = true)

    val draft = state.providerDraft
    if (draft != null) {
        ProviderDraftCard(state = state, draft = draft, vm = vm)
    }

    state.providers.forEach { provider ->
        ProviderCard(state = state, provider = provider, vm = vm)
    }

    if (state.modelsProviderId != null) {
        val providerId = state.modelsProviderId
        val models = state.providerModels[providerId].orEmpty()
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonCyan), active = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "МОДЕЛИ $providerId (${models.size})",
                    style = typography.monoMicro,
                    color = colors.neonAmber,
                    modifier = Modifier.weight(1f),
                )
                PotsyButton(text = "Закрыть", onClick = vm::closeModels, accent = colors.textSecondary)
            }
            if (models.isEmpty()) {
                Text(text = "Провайдер не вернул список моделей", style = typography.bodyMedium, color = colors.textSecondary)
            }
            models.forEach { model ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    Text(text = model, style = typography.monoSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                    PotsyButton(text = "Main", onClick = { vm.selectMainModel(providerId, model) }, accent = colors.neonCyan)
                    PotsyButton(text = "Background", onClick = { vm.selectBackgroundModel(providerId, model) }, accent = colors.neonViolet)
                }
            }
        }
    }
}

@Composable
private fun ProviderCard(state: AiHubUiState, provider: OpenAiProvider, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val test = state.providerTestResults[provider.id]
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonCyan, colors.glassStroke),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            Column(Modifier.weight(1f)) {
                Text(text = provider.name, style = typography.titleMedium, color = colors.textPrimary)
                Text(text = provider.baseUrl, style = typography.monoMicro, color = colors.neonCyan)
            }
            PotsyBadge(text = if (provider.enabled) "ВКЛ" else "ВЫКЛ", color = if (provider.enabled) colors.neonMint else colors.textMuted)
        }
        Text(
            text =
                "ключ: ${if (provider.apiKey.isBlank()) "не задан" else "••••••"} · " +
                    "заголовков: ${provider.headers.size} · таймаут: ${provider.timeoutSec} с",
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
        if (test != null) {
            Spacer(Modifier.height(dimens.xs))
            Text(
                text = "${if (test.ok) "✓" else "✕"} ${test.message} · ${test.latencyMs} мс · моделей: ${test.modelsFound}",
                style = typography.monoMicro,
                color = if (test.ok) colors.neonMint else colors.danger,
            )
        }
        Spacer(Modifier.height(dimens.sm))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyButton(
                text = if (state.testingProviderId == provider.id) "Проверка…" else "Тест",
                onClick = { vm.testProvider(provider.id) },
                accent = colors.neonCyan,
                filled = true,
                enabled = state.testingProviderId == null,
            )
            PotsyButton(text = "Модели", onClick = { vm.loadModels(provider.id) }, accent = colors.neonAmber)
            PotsyButton(text = "Изменить", onClick = { vm.editProvider(provider.id) }, accent = colors.neonViolet)
            PotsyButton(text = "Удалить", onClick = { vm.deleteProvider(provider.id) }, accent = colors.danger)
        }
    }
}

@Composable
private fun ProviderDraftCard(state: AiHubUiState, draft: OpenAiProvider, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan), active = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (state.providerDraftIsNew) "НОВЫЙ ПРОВАЙДЕР" else "РЕДАКТИРОВАНИЕ ${draft.name}",
                style = typography.monoMicro,
                color = colors.neonViolet,
                modifier = Modifier.weight(1f),
            )
            PotsyButton(text = "Отмена", onClick = vm::cancelProviderDraft, accent = colors.textSecondary)
        }
        Spacer(Modifier.height(dimens.sm))
        PotsyTextField(
            value = draft.name,
            onValueChange = { value -> vm.updateDraft { it.copy(name = value) } },
            label = "Название",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = draft.baseUrl,
            onValueChange = { value -> vm.updateDraft { it.copy(baseUrl = value) } },
            label = "Base URL (например https://api.openai.com/v1)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = draft.apiKey,
            onValueChange = { value -> vm.updateDraft { it.copy(apiKey = value) } },
            label = "API Key (хранится в защищённом хранилище)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonViolet,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = state.providerDraftHeaders,
            onValueChange = vm::updateDraftHeaders,
            label = "Заголовки (Key: Value, по одному в строке)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonAmber,
            singleLine = false,
            minLines = 2,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsySliderRow(
            label = "Таймаут, с",
            value = draft.timeoutSec.toFloat(),
            onValueChange = { value -> vm.updateDraft { it.copy(timeoutSec = value.toInt()) } },
            range = 5f..300f,
            valueLabel = "${draft.timeoutSec} с",
            accent = colors.neonAmber,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyButton(text = "Сохранить провайдера", onClick = vm::saveProvider, accent = colors.neonMint, filled = true)
    }
}

@Composable
private fun LiteRtSection(state: AiHubUiState, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PotsySectionHeader(
        title = "LiteRT-LM (локальный LLM)",
        subtitle = "SAF-импорт .litertlm · браузер HuggingFace · SHA-256 · бенчмарк",
        accent = colors.neonViolet,
    )
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan)) {
        Text(text = "ИМПОРТ ИЗ SAF", style = typography.monoMicro, color = colors.neonViolet)
        Spacer(Modifier.height(dimens.space6))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyTextField(
                value = state.safImportUri,
                onValueChange = vm::updateSafImportUri,
                placeholder = "content://…/model.litertlm",
                modifier = Modifier.weight(1f),
                accent = colors.neonViolet,
            )
            PotsyButton(text = "Импортировать", onClick = vm::importSafModel, accent = colors.neonViolet, filled = true)
        }
        Spacer(Modifier.height(dimens.sm))
        PotsyTextField(
            value = state.hfToken,
            onValueChange = vm::setHfToken,
            label = "HF-токен (для приватных репозиториев)",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
    }

    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
        Text(text = "БРАУЗЕР HF-МОДЕЛЕЙ", style = typography.monoMicro, color = colors.neonCyan)
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = state.catalogQuery,
            onValueChange = vm::updateCatalogQuery,
            placeholder = "Поиск: qwen, gemma, tool calling…",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        val items = state.liteRtCatalog
        if (items.isEmpty()) {
            Text(text = "Ничего не найдено по запросу «${state.catalogQuery}»", style = typography.bodyMedium, color = colors.textSecondary)
        }
        items.forEach { model -> LiteRtModelCard(state = state, model = model, vm = vm) }
    }

    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonViolet)) {
        Text(text = "ПАРАМЕТРЫ ЗАПУСКА", style = typography.monoMicro, color = colors.neonAmber)
        Spacer(Modifier.height(dimens.xs))
        PotsyOptionRow(
            options = listOf("Auto NPU → GPU → CPU", "GPU", "CPU"),
            selectedIndex = if (state.backendAuto) 0 else 2,
            onSelect = { vm.setBackendAuto(it == 0) },
            accent = colors.neonAmber,
        )
        Spacer(Modifier.height(dimens.space6))
        Text(text = "Контекст: ${state.contextTokens} токенов", style = typography.monoSmall, color = colors.textSecondary)
        PotsyOptionRow(
            options = listOf("2048", "4096", "8192", "16384"),
            selectedIndex = listOf(2048, 4096, 8192, 16384).indexOf(state.contextTokens).coerceAtLeast(0),
            onSelect = { vm.setContextTokens(listOf(2048, 4096, 8192, 16384)[it]) },
            accent = colors.neonCyan,
        )
        PotsySliderRow(
            label = "Temperature",
            value = state.temperature,
            onValueChange = vm::setTemperature,
            range = 0f..2f,
            valueLabel = String.format("%.2f", state.temperature),
            accent = colors.neonAmber,
        )
        PotsySwitchRow(
            title = "Автовыгрузка неактивной модели",
            subtitle = "Освобождать RAM после простоя",
            checked = state.autoUnload,
            onCheckedChange = vm::setAutoUnload,
            accent = colors.neonAmber,
        )
    }

    val benchmark = state.benchmark
    if (benchmark != null) {
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan), active = true) {
            Text(text = "БЕНЧМАРК · ${benchmark.modelId}", style = typography.monoMicro, color = colors.neonMint)
            Text(
                text = "TTFT ${benchmark.ttftMs} мс · ${benchmark.tokensPerSecond} tok/s · RAM ${benchmark.ramMb} МБ · ${benchmark.backend}",
                style = typography.bodyMedium,
                color = colors.textPrimary,
            )
        }
    }

    PotsySectionHeader(title = "Установленные модели", subtitle = "${state.installed.size} шт.", accent = colors.neonMint)
    if (state.installed.isEmpty()) {
        GlassCard(Modifier.fillMaxWidth()) {
            Text(text = "Установленных моделей нет. Скачайте из браузера или импортируйте .litertlm.", style = typography.bodyMedium, color = colors.textSecondary)
        }
    }
    state.installed.forEach { model ->
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.glassStroke)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                Column(Modifier.weight(1f)) {
                    Text(text = model.name, style = typography.bodyMedium, color = colors.textPrimary)
                    Text(
                        text = "${model.layer.name} · ${model.sizeMb} МБ · ${model.path}",
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                    )
                }
                if (model.active) PotsyBadge(text = "АКТИВНА", color = colors.neonMint)
                PotsyButton(text = "Удалить", onClick = { vm.deleteModel(model.id) }, accent = colors.danger)
            }
        }
    }
}

@Composable
private fun LiteRtModelCard(state: AiHubUiState, model: LiteRtModelInfo, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val download = state.downloads[model.id]
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            Column(Modifier.weight(1f)) {
                Text(text = model.name, style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "${model.paramsLabel} · ${model.sizeMb} МБ · RAM ${model.ramRequiredMb} МБ · ${model.quantization}",
                    style = typography.monoMicro,
                    color = colors.neonCyan,
                )
            }
            PotsyBadge(text = if (model.supportsTools) "TOOL CALLING" else "NO TOOLS", color = if (model.supportsTools) colors.neonMint else colors.textMuted)
        }
        Text(text = "HF: ${model.hfRepo} · ${model.fileName}", style = typography.monoMicro, color = colors.textSecondary)
        Text(text = "SHA-256: ${model.sha256.take(16)}…", style = typography.monoMicro, color = colors.textMuted)
        Text(text = "Бэкенд: ${model.backendLabel}", style = typography.monoMicro, color = colors.textSecondary)
        if (download != null) {
            Spacer(Modifier.height(dimens.space6))
            DownloadRow(state = download, onPause = { vm.pauseDownload(model.id) }, onResume = { vm.resumeDownload(model.id) }, onDelete = { vm.deleteModel(model.id) })
        }
        Spacer(Modifier.height(dimens.sm))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyButton(text = "Скачать", onClick = { vm.downloadLiteRt(model) }, accent = colors.neonCyan, filled = true)
            PotsyButton(
                text = if (state.benchmarkingId == model.id) "Бенчмарк…" else "Бенчмарк",
                onClick = { vm.runBenchmark(model.id) },
                accent = colors.neonAmber,
                enabled = state.benchmarkingId == null,
            )
            PotsyButton(text = "Удалить", onClick = { vm.deleteModel(model.id) }, accent = colors.danger)
        }
    }
}

@Composable
private fun DownloadRow(
    state: ModelDownloadState,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onDelete: () -> Unit,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val progress = downloadProgress(state)
    Column(verticalArrangement = Arrangement.spacedBy(dimens.xs)) {
        when (state) {
            is ModelDownloadState.Downloading -> {
                PotsyProgress(progress = state.progress, accent = colors.neonCyan)
                Text(
                    text = "${(state.progress * 100).toInt()}% · ${String.format("%.1f", state.downloadedMb)}/${String.format("%.0f", state.totalMb)} МБ · ${state.bytesPerSec / 1024} КБ/с · ETA ${state.etaSec} с",
                    style = typography.monoMicro,
                    color = colors.neonCyan,
                )
                PotsyButton(text = "Пауза", onClick = onPause, accent = colors.neonAmber)
            }
            is ModelDownloadState.Paused -> {
                PotsyProgress(progress = state.progress, accent = colors.neonAmber)
                Text(text = "Пауза · ${(state.progress * 100).toInt()}%", style = typography.monoMicro, color = colors.neonAmber)
                PotsyButton(text = "Продолжить", onClick = onResume, accent = colors.neonCyan, filled = true)
            }
            is ModelDownloadState.Installed -> {
                PotsyBadge(text = "УСТАНОВЛЕНО · ${state.path}", color = colors.neonMint)
                PotsyButton(text = "Удалить", onClick = onDelete, accent = colors.danger)
            }
            is ModelDownloadState.Failed -> Text(text = "Ошибка: ${state.message}", style = typography.monoMicro, color = colors.danger)
            is ModelDownloadState.Queued -> Text(text = "В очереди: ${state.name}", style = typography.monoMicro, color = colors.textSecondary)
            is ModelDownloadState.Deleted -> Text(text = "Удалено", style = typography.monoMicro, color = colors.textMuted)
        }
        if (progress != null && state !is ModelDownloadState.Downloading && state !is ModelDownloadState.Paused) {
            PotsyProgress(progress = progress, accent = colors.neonMint)
        }
    }
}

@Composable
private fun EmbeddingsSection(state: AiHubUiState, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    PotsySectionHeader(
        title = "Embeddings",
        subtitle = "Локальные векторы для гибридного RAG (FTS5 + косинусная близость)",
        accent = colors.neonCyan,
    )
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet), active = true) {
        Text(text = "АКТИВНАЯ МОДЕЛЬ", style = typography.monoMicro, color = colors.neonCyan)
        Spacer(Modifier.height(dimens.space6))
        Text(text = state.embeddingModel.ifBlank { "не выбрана" }, style = typography.titleMedium, color = colors.textPrimary)
        Text(
            text = "Размерность: 384 · нормализация L2 · хранение в локальной БД SQLite",
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
    }
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.glassStroke)) {
        Text(text = "ДОСТУПНЫЕ МОДЕЛИ", style = typography.monoMicro, color = colors.neonViolet)
        Spacer(Modifier.height(dimens.space6))
        listOf("bge-small-ru-int8", "e5-small-multilingual-int8", "openai:text-embedding-3-small").forEach { model ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                Text(text = model, style = typography.monoSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
                PotsyBadge(
                    text = if (model == state.embeddingModel) "ВЫБРАНА" else "ДОСТУПНА",
                    color = if (model == state.embeddingModel) colors.neonMint else colors.textMuted,
                )
            }
        }
        Spacer(Modifier.height(dimens.space6))
        Text(
            text = "Переиндексация выполняется в Vault → «Переиндексировать».",
            style = typography.monoMicro,
            color = colors.textMuted,
        )
    }
}

@Composable
private fun SttSection(state: AiHubUiState, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val stt = state.sttSettings
    val vad = state.vadSettings
    PotsySectionHeader(
        title = "STT · GigaAM-v4",
        subtitle = "CTC int8 · RNN-T int8 · Multilingual-v2 · потоковый/чанковый · VAD · диаризация",
        accent = colors.neonMint,
    )
    PotsyOptionRow(
        options = listOf("GigaAM-v4 локально", "Облачный /v1/audio/transcriptions"),
        selectedIndex = if (stt.engine == SttEngine.GIGAAM_LOCAL) 0 else 1,
        onSelect = { vm.selectSttEngine(if (it == 0) SttEngine.GIGAAM_LOCAL else SttEngine.OPENAI_CLOUD) },
        accent = colors.neonMint,
    )

    state.gigaAmCatalog.forEach { variant ->
        SttVariantCard(state = state, variant = variant, active = variant.id == stt.variantId, vm = vm)
    }

    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan)) {
        Text(text = "РЕЖИМ РАСПОЗНАВАНИЯ", style = typography.monoMicro, color = colors.neonMint)
        PotsySwitchRow(
            title = "Потоковый режим",
            subtitle = if (stt.streaming) "Стриминг чанками по ${stt.chunkMs} мс" else "Чанковый режим (файл после остановки)",
            checked = stt.streaming,
            onCheckedChange = { value -> vm.updateStt { it.copy(streaming = value) } },
            accent = colors.neonMint,
        )
        PotsyOptionRow(
            options = listOf("500 мс", "1000 мс", "1500 мс"),
            selectedIndex = listOf(500, 1000, 1500).indexOf(stt.chunkMs).coerceAtLeast(0),
            onSelect = { vm.updateStt { s -> s.copy(chunkMs = listOf(500, 1000, 1500)[it]) } },
            accent = colors.neonCyan,
        )
        PotsySwitchRow(
            title = "VAD (детекция речи)",
            subtitle = "Порог ${String.format("%.2f", vad.threshold)} · пауза склейки ${vad.silencePauseMs} мс",
            checked = stt.vadEnabled,
            onCheckedChange = { value -> vm.updateStt { it.copy(vadEnabled = value) } },
            accent = colors.neonMint,
        )
        PotsySliderRow(
            label = "Порог VAD",
            value = vad.threshold,
            onValueChange = { value -> vm.updateVad { it.copy(threshold = value) } },
            range = 0.1f..0.9f,
            valueLabel = String.format("%.2f", vad.threshold),
            accent = colors.neonMint,
        )
        PotsySliderRow(
            label = "Пауза склейки, мс",
            value = vad.silencePauseMs.toFloat(),
            onValueChange = { value -> vm.updateVad { it.copy(silencePauseMs = value.toInt()) } },
            range = 200f..2000f,
            valueLabel = "${vad.silencePauseMs} мс",
            accent = colors.neonCyan,
        )
        PotsySliderRow(
            label = "Склейка слов, мс",
            value = vad.mergeGapMs.toFloat(),
            onValueChange = { value -> vm.updateVad { it.copy(mergeGapMs = value.toInt()) } },
            range = 100f..1000f,
            valueLabel = "${vad.mergeGapMs} мс",
            accent = colors.neonViolet,
        )
        PotsySwitchRow(
            title = "Диаризация спикеров",
            subtitle = "Разделение по ролям USER / CONTACT / OTHER",
            checked = stt.diarization,
            onCheckedChange = { value -> vm.updateStt { it.copy(diarization = value) } },
            accent = colors.neonViolet,
        )
        Spacer(Modifier.height(dimens.xs))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyButton(
                text = if (stt.myVoiceSampleRecorded) "Образец «Мой голос» записан ✓" else "Записать образец «Мой голос»",
                onClick = vm::toggleMyVoiceSample,
                accent = colors.neonMint,
                filled = stt.myVoiceSampleRecorded,
            )
        }
        Spacer(Modifier.height(dimens.xs))
        PotsySwitchRow(
            title = "Облачный fallback /v1/audio/transcriptions",
            subtitle = "При недоступности локальной модели",
            checked = stt.cloudFallback,
            onCheckedChange = { value -> vm.updateStt { it.copy(cloudFallback = value) } },
            accent = colors.neonAmber,
        )
    }
}

@Composable
private fun SttVariantCard(state: AiHubUiState, variant: GigaAmVariant, active: Boolean, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val download = state.downloads[variant.id]
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(if (active) colors.neonMint else colors.glassStroke, colors.neonCyan),
        active = active,
        onClick = { vm.selectSttVariant(variant.id) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            Column(Modifier.weight(1f)) {
                Text(text = variant.name, style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "${variant.kind} · ${variant.sizeMb} МБ · ${variant.accuracyLabel}",
                    style = typography.monoMicro,
                    color = colors.neonMint,
                )
            }
            if (active) PotsyBadge(text = "ВЫБРАНА", color = colors.neonMint)
            if (variant.installed) PotsyBadge(text = "УСТАНОВЛЕНА", color = colors.neonCyan)
        }
        if (variant.description.isNotBlank()) {
            Text(text = variant.description, style = typography.bodyMedium, color = colors.textSecondary)
        }
        if (download != null) {
            Spacer(Modifier.height(dimens.space6))
            DownloadRow(
                state = download,
                onPause = { vm.pauseDownload(variant.id) },
                onResume = { vm.resumeDownload(variant.id) },
                onDelete = { vm.deleteModel(variant.id) },
            )
        }
        Spacer(Modifier.height(dimens.space6))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyButton(text = "Скачать", onClick = { vm.downloadGigaAm(variant) }, accent = colors.neonMint, filled = true)
            PotsyButton(text = "Удалить", onClick = { vm.deleteModel(variant.id) }, accent = colors.danger)
        }
    }
}

@Composable
private fun TtsSection(state: AiHubUiState, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val tts = state.ttsSettings
    PotsySectionHeader(
        title = "TTS · Piper",
        subtitle = "Каталог голосов · язык/качество · превью · скорость · облачный /v1/audio/speech",
        accent = colors.neonPulseMagenta,
    )
    PotsyOptionRow(
        options = listOf("Piper локально", "Облачный /v1/audio/speech"),
        selectedIndex = if (tts.engine == TtsEngine.PIPER_LOCAL) 0 else 1,
        onSelect = { vm.selectTtsEngine(if (it == 0) TtsEngine.PIPER_LOCAL else TtsEngine.OPENAI_CLOUD) },
        accent = colors.neonPulseMagenta,
    )

    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonAmber)) {
        Text(text = "ФИЛЬТР ГOЛОСОВ", style = typography.monoMicro, color = colors.neonPulseMagenta)
        Spacer(Modifier.height(dimens.xs))
        Text(text = "Язык", style = typography.monoMicro, color = colors.textSecondary)
        PotsyOptionRow(
            options = listOf("Все", "ru", "en", "de"),
            selectedIndex = when (state.piperLang) { null -> 0; "ru" -> 1; "en" -> 2; "de" -> 3; else -> 0 },
            onSelect = { index -> vm.filterPiper(if (index == 0) null else listOf("ru", "en", "de")[index - 1], state.piperQuality) },
            accent = colors.neonPulseMagenta,
        )
        Text(text = "Качество", style = typography.monoMicro, color = colors.textSecondary)
        PotsyOptionRow(
            options = listOf("Все", "low", "medium", "high"),
            selectedIndex = when (state.piperQuality) { null -> 0; "low" -> 1; "medium" -> 2; "high" -> 3; else -> 0 },
            onSelect = { index -> vm.filterPiper(state.piperLang, if (index == 0) null else listOf("low", "medium", "high")[index - 1]) },
            accent = colors.neonAmber,
        )
    }

    state.piperCatalog.forEach { voice ->
        PiperVoiceCard(state = state, voice = voice, active = voice.id == tts.voiceId, vm = vm)
    }

    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonCyan)) {
        Text(text = "ПАРАМЕТРЫ СИНТЕЗА", style = typography.monoMicro, color = colors.neonAmber)
        Text(text = "Активный голос: ${tts.voiceId}", style = typography.monoSmall, color = colors.textPrimary)
        PotsySliderRow(
            label = "Скорость речи",
            value = tts.speed,
            onValueChange = { value -> vm.updateTts { it.copy(speed = value) } },
            range = 0.5f..2.0f,
            valueLabel = String.format("%.2f×", tts.speed),
            accent = colors.neonAmber,
        )
        Text(text = "Пауза между фразами: ${tts.pauseMs} мс", style = typography.monoSmall, color = colors.textSecondary)
        PotsyOptionRow(
            options = listOf("0 мс", "150 мс", "300 мс", "500 мс"),
            selectedIndex = listOf(0, 150, 300, 500).indexOf(tts.pauseMs).coerceAtLeast(0),
            onSelect = { vm.updateTts { s -> s.copy(pauseMs = listOf(0, 150, 300, 500)[it]) } },
            accent = colors.neonCyan,
        )
        PotsySwitchRow(
            title = "Облачный fallback /v1/audio/speech",
            subtitle = "Синтез через OpenAI-compatible эндпоинт",
            checked = tts.cloudFallback,
            onCheckedChange = { value -> vm.updateTts { it.copy(cloudFallback = value) } },
            accent = colors.neonAmber,
        )
    }
}

@Composable
private fun PiperVoiceCard(state: AiHubUiState, voice: PiperVoice, active: Boolean, vm: AiHubViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val download = state.downloads[voice.id]
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(if (active) colors.neonPulseMagenta else colors.glassStroke, colors.neonAmber),
        active = active,
        onClick = { vm.selectVoice(voice.id) },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            Column(Modifier.weight(1f)) {
                Text(text = voice.name, style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "${voice.lang} · ${voice.quality} · ${voice.sizeMb} МБ · ${voice.sampleRate} Гц",
                    style = typography.monoMicro,
                    color = colors.neonPulseMagenta,
                )
            }
            if (active) PotsyBadge(text = "АКТИВЕН", color = colors.neonMint)
            if (voice.installed) PotsyBadge(text = "УСТАНОВЛЕН", color = colors.neonCyan)
        }
        if (voice.description.isNotBlank()) {
            Text(text = voice.description, style = typography.bodyMedium, color = colors.textSecondary)
        }
        if (download != null) {
            Spacer(Modifier.height(dimens.space6))
            DownloadRow(
                state = download,
                onPause = { vm.pauseDownload(voice.id) },
                onResume = { vm.resumeDownload(voice.id) },
                onDelete = { vm.deleteModel(voice.id) },
            )
        }
        Spacer(Modifier.height(dimens.space6))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyButton(
                text = if (state.previewingVoice == voice.id) "Превью…" else "Превью",
                onClick = { vm.previewVoice(voice) },
                accent = colors.neonCyan,
                enabled = state.previewingVoice == null,
            )
            PotsyButton(text = "Скачать", onClick = { vm.downloadPiper(voice) }, accent = colors.neonPulseMagenta, filled = true)
            PotsyButton(text = "Удалить", onClick = { vm.deleteModel(voice.id) }, accent = colors.danger)
        }
    }
}
