package com.potslab.potsy.feature.companion

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySliderRow
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CompanionButton
import com.potslab.potsy.core.model.CompanionButtonAction
import com.potslab.potsy.core.model.CompanionButtonProfile
import com.potslab.potsy.core.model.CompanionLinkState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * LINK → Компаньон: BLE-поиск и спаривание по 6-значному коду, живое превью экрана
 * ESP32-S3 (часы/аватар/баблы/батарея/буфер/версия), профили кнопок, назначение действий,
 * яркость/таймаут/тема, «Найти устройство», OTA и показ уведомления звонка.
 */
@Composable
fun CompanionScreen(
    state: CompanionUiState,
    vm: CompanionViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.lg, bottom = DefaultPotsyDimens.screenBottomInset),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val scroll = rememberScrollState()
    val context = LocalContext.current
    val blePermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            if (result.isNotEmpty() && result.values.all { it }) vm.startPairingMode() else vm.onBlePermissionsDenied()
        }
    val startPairingWithPermissions: () -> Unit = {
        val required =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                listOf(
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_ADVERTISE,
                )
            } else {
                emptyList()
            }
        val missing = required.filter { context.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) vm.startPairingMode() else blePermissionLauncher.launch(missing.toTypedArray())
    }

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
                Text(text = "Компаньон", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Potsy Link · ESP32-S3 · ${state.linkState.name}",
                    style = typography.monoMicro,
                    color = colors.neonMint,
                )
            }
            PotsyBadge(
                text = state.linkState.name,
                color =
                    when (state.linkState) {
                        CompanionLinkState.LINKED -> colors.neonMint
                        CompanionLinkState.SCANNING, CompanionLinkState.PAIRING -> colors.neonAmber
                        CompanionLinkState.ERROR -> colors.danger
                        CompanionLinkState.OFFLINE -> colors.textMuted
                    },
            )
        }
        if (state.message != null) {
            PotsyBadge(text = state.message, color = colors.neonMint)
        }

        PreviewCard(state)

        val device = state.device
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan)) {
            Text(text = "УСТРОЙСТВО", style = typography.monoMicro, color = colors.neonMint)
            Spacer(Modifier.height(dimens.space6))
            if (device != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    Column(Modifier.weight(1f)) {
                        Text(text = device.name, style = typography.titleMedium, color = colors.textPrimary)
                        Text(
                            text = "${device.address} · RSSI ${device.rssi} dBm",
                            style = typography.monoMicro,
                            color = colors.neonCyan,
                        )
                        Text(
                            text =
                                "прошивка ${device.firmwareVersion} · батарея ${device.batteryPct}% · " +
                                    "буфер ${device.bufferBytes / 1024} КБ",
                            style = typography.monoMicro,
                            color = colors.textSecondary,
                        )
                        Text(
                            text = "профиль: ${device.buttonProfile.label} · спарен: ${if (device.paired) "да" else "нет"}",
                            style = typography.monoMicro,
                            color = colors.textSecondary,
                        )
                    }
                    PotsyBadge(text = "ПОДКЛЮЧЁН", color = colors.neonMint)
                }
                Spacer(Modifier.height(dimens.sm))
                PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    PotsyButton(text = "Найти устройство", onClick = vm::findDevice, accent = colors.neonCyan, filled = true)
                    PotsyButton(text = "OTA", onClick = vm::requestOtaInfo, accent = colors.neonViolet)
                    PotsyButton(text = "Отвязать", onClick = vm::forgetDevice, accent = colors.danger)
                    PotsyButton(text = "Перезагрузить", onClick = vm::rebootDevice, accent = colors.neonAmber)
                }
                state.otaInfo?.let { ota ->
                    Spacer(Modifier.height(dimens.space6))
                    Text(
                        text = "OTA: версия ${ota.fw ?: "—"} · слот ${ota.slot ?: "—"} · свободно ${(ota.free ?: 0) / 1024} КБ",
                        style = typography.monoMicro,
                        color = colors.neonViolet,
                    )
                }
            } else {
                Text(
                    text = "Устройство не спарено. Запустите поиск BLE и введите 6-значный код с экрана кубика.",
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }

        PotsySectionHeader(
            title = "Режим привязки Potsy Link",
            subtitle = "Телефон — GATT server · системный диалог кода на Android",
            accent = colors.neonMint,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonAmber)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                PotsyButton(
                    text = if (state.pairingMode) "Выключить режим привязки" else "Включить режим привязки",
                    onClick = { if (state.pairingMode) vm.cancelPairingMode() else startPairingWithPermissions() },
                    accent = if (state.pairingMode) colors.neonAmber else colors.neonMint,
                    filled = true,
                )
                Text(
                    text = "состояние: ${state.linkState.name}",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
            if (state.pairingMode) {
                Spacer(Modifier.height(dimens.sm))
                Text(
                    text = "Введите код с экрана устройства",
                    style = typography.bodyMedium,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(dimens.space6))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                    PotsyTextField(
                        value = state.pairingCode,
                        onValueChange = vm::updatePairingCode,
                        placeholder = "6 цифр",
                        label = "Код с экрана устройства",
                        modifier = Modifier.weight(1f),
                        accent = colors.neonAmber,
                    )
                    PotsyButton(text = "Подтвердить", onClick = vm::submitPairingCode, accent = colors.neonMint, filled = true)
                }
                Spacer(Modifier.height(dimens.xs))
                Text(
                    text = "Тот же код вводится в системном диалоге сопряжения Android (LE Secure Connections).",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
        }

        PotsySectionHeader(
            title = "BLE-поиск и спаривание",
            subtitle = "Сканирование NimBLE · код подтверждения 6 цифр",
            accent = colors.neonCyan,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                PotsyButton(
                    text = if (state.scanning) "Поиск…" else "Искать устройства",
                    onClick = vm::startScan,
                    accent = colors.neonCyan,
                    filled = true,
                    enabled = !state.scanning,
                )
                Text(
                    text = "найдено: ${state.scanResults.size}",
                    style = typography.monoMicro,
                    color = colors.textSecondary,
                )
            }
            Spacer(Modifier.height(dimens.sm))
            state.scanResults.forEach { candidate ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = dimens.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(dimens.sm),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(text = candidate.name, style = typography.bodyMedium, color = colors.textPrimary)
                        Text(
                            text = "${candidate.address} · ${candidate.rssi} dBm · батарея ${candidate.batteryPct}% · fw ${candidate.firmwareVersion}",
                            style = typography.monoMicro,
                            color = colors.textSecondary,
                        )
                    }
                    if (candidate.paired && candidate.id == device?.id) {
                        PotsyBadge(text = "СПАРЕН", color = colors.neonMint)
                    } else {
                        PotsyButton(
                            text = if (state.pairingTargetId == candidate.id) "Выбрано" else "Спарить",
                            onClick = { vm.beginPair(candidate.id) },
                            accent = colors.neonMint,
                            filled = state.pairingTargetId == candidate.id,
                        )
                    }
                }
            }
            val target = state.pairingTargetId
            if (target != null) {
                Spacer(Modifier.height(dimens.sm))
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                    PotsyTextField(
                        value = state.pairingCode,
                        onValueChange = vm::updatePairingCode,
                        placeholder = "6-значный код",
                        label = "Код с экрана устройства",
                        modifier = Modifier.weight(1f),
                        accent = colors.neonAmber,
                    )
                    PotsyButton(text = "Подтвердить", onClick = vm::submitPair, accent = colors.neonMint, filled = true)
                    PotsyButton(text = "Отмена", onClick = vm::cancelPair, accent = colors.textSecondary)
                }
            }
        }

        PotsySectionHeader(
            title = "Экран и кнопки устройства",
            subtitle = "Профиль кнопок, действия, яркость, таймаут, тема",
            accent = colors.neonAmber,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonMint)) {
            Text(text = "ПРОФИЛЬ КНОПОК", style = typography.monoMicro, color = colors.neonAmber)
            Spacer(Modifier.height(dimens.space6))
            PotsyOptionRow(
                options = CompanionButtonProfile.entries.map { it.label },
                selectedIndex = CompanionButtonProfile.entries.indexOf(state.buttonProfile),
                onSelect = vm::selectButtonProfileByIndex,
                accent = colors.neonAmber,
            )
            Spacer(Modifier.height(dimens.space6))
            CompanionButton.entries.forEach { button ->
                Text(
                    text = "Кнопка ${button.label} → ${state.buttonActions[button]?.label ?: "—"}",
                    style = typography.monoSmall,
                    color = colors.textSecondary,
                )
                PotsyOptionRow(
                    options = CompanionButtonAction.entries.map { it.label },
                    selectedIndex = CompanionButtonAction.entries.indexOf(state.buttonActions[button]),
                    onSelect = { index -> vm.assignAction(button, CompanionButtonAction.entries[index]) },
                    accent = colors.neonCyan,
                )
            }
            Spacer(Modifier.height(dimens.space6))
            PotsySliderRow(
                label = "Яркость экрана",
                value = state.brightness.toFloat(),
                onValueChange = { value -> vm.setBrightness(value.toInt()) },
                range = 1f..5f,
                valueLabel = "${state.brightness} / 5",
                accent = colors.neonAmber,
            )
            Text(text = "Таймаут экрана", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = CompanionUiState.TIMEOUTS.map { "${it} с" },
                selectedIndex = CompanionUiState.TIMEOUTS.indexOf(state.screenTimeoutSec).coerceAtLeast(0),
                onSelect = vm::setScreenTimeoutByIndex,
                accent = colors.neonCyan,
            )
            Text(text = "Тема интерфейса устройства", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = CompanionUiState.THEMES,
                selectedIndex = CompanionUiState.THEMES.indexOf(state.theme).coerceAtLeast(0),
                onSelect = vm::setThemeByIndex,
                accent = colors.neonViolet,
            )
        }

        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonAmber)) {
            Text(text = "УВЕДОМЛЕНИЯ НА УСТРОЙСТВЕ", style = typography.monoMicro, color = colors.neonPulseMagenta)
            Spacer(Modifier.height(dimens.space6))
            PotsyWrapRow {
                PotsyButton(
                    text = "Показать звонок на устройстве",
                    onClick = vm::notifyIncomingCallOnDevice,
                    accent = colors.neonPulseMagenta,
                    filled = true,
                )
                PotsyButton(text = "Обновить превью", onClick = vm::simulatePreviewState, accent = colors.neonCyan)
            }
        }

        if (state.eventLog.isNotEmpty()) {
            PotsySectionHeader(title = "Журнал событий BLE", subtitle = "последние ${state.eventLog.size}", accent = colors.neonViolet)
            GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.glassStroke)) {
                state.eventLog.forEach { line ->
                    Text(text = "· $line", style = typography.monoMicro, color = colors.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun PreviewCard(state: CompanionUiState) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val preview = state.preview
    val clockText =
        rememberClockText(preview.clockEpochSec, preview.tzOffsetMin)
    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        borderColors = listOf(colors.neonCyan, colors.neonViolet),
        active = true,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Text(text = "ЖИВОЕ ПРЕВЬЮ ЭКРАНА 240×240", style = typography.monoMicro, color = colors.neonCyan, modifier = Modifier.weight(1f))
            PotsyBadge(text = "экран: ${preview.screen}", color = colors.neonViolet)
        }
        Spacer(Modifier.height(dimens.sm))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.md)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(dimens.space2)) {
                Text(text = clockText, style = typography.displayLarge.copy(color = colors.neonCyan), color = colors.neonCyan)
                Text(text = preview.title, style = typography.titleMedium, color = colors.textPrimary)
                preview.subtitle?.let { subtitle ->
                    Text(text = subtitle, style = typography.bodyMedium, color = colors.textSecondary)
                }
                preview.transcriptLine?.let { line ->
                    Text(text = "💬 $line", style = typography.monoMicro, color = colors.neonMint)
                }
                preview.callParty?.let { party ->
                    PotsyBadge(text = "ЗВОНОК: $party · ${preview.callState?.name ?: "RINGING"}", color = colors.neonPulseMagenta)
                }
                PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                    PotsyBadge(text = "аватар: ${preview.avatar.name}", color = avatarColor(preview.avatar, colors))
                    if (preview.stickerBadge > 0) PotsyBadge(text = "стикеры: ${preview.stickerBadge}", color = colors.neonAmber)
                    if (preview.unreadBadge > 0) PotsyBadge(text = "непрочитано: ${preview.unreadBadge}", color = colors.neonViolet)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(dimens.xs), horizontalAlignment = Alignment.End) {
                PotsyBadge(text = "батарея ${preview.batteryPct}%", color = if (preview.batteryPct > 30) colors.neonMint else colors.danger)
                PotsyBadge(text = "буфер ${state.device?.bufferBytes?.div(1024) ?: 0} КБ", color = colors.neonCyan)
                PotsyBadge(text = "fw ${preview.firmwareVersion}", color = colors.neonViolet)
                PotsyBadge(text = "LINK ${preview.link.name}", color = if (preview.link == CompanionLinkState.LINKED) colors.neonMint else colors.textMuted)
            }
        }
        preview.lastChatText?.let { chat ->
            Spacer(Modifier.height(dimens.space6))
            Text(text = "Последний чат: $chat", style = typography.monoMicro, color = colors.textSecondary)
        }
    }
}

private fun avatarColor(avatar: AvatarState, colors: com.potslab.potsy.core.designsystem.theme.PotsyColors) =
    colors.semanticAccent(avatar)

@Composable
private fun rememberClockText(epochSec: Long, tzOffsetMin: Int): String {
    val formatter = SimpleDateFormat("HH:mm", Locale.getDefault()).apply {
        timeZone = TimeZone.getTimeZone("GMT")
    }
    return formatter.format(Date((epochSec + tzOffsetMin * 60L) * 1000L))
}
