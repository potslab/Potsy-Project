package com.potslab.potsy.feature.telephony

import android.Manifest
import android.app.role.RoleManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.potslab.potsy.core.designsystem.theme.LocalPotsyDimens
import com.potslab.potsy.core.designsystem.theme.DefaultPotsyDimens
import com.potslab.potsy.core.common.Formatters
import com.potslab.potsy.core.designsystem.avatar.PotsyParticleAvatar
import com.potslab.potsy.core.designsystem.components.GlassCard
import com.potslab.potsy.core.designsystem.components.NeonTabRow
import com.potslab.potsy.core.designsystem.components.PotsyBadge
import com.potslab.potsy.core.designsystem.components.PotsyButton
import com.potslab.potsy.core.designsystem.components.PotsyChip
import com.potslab.potsy.core.designsystem.components.PotsyOptionRow
import com.potslab.potsy.core.designsystem.components.PotsySectionHeader
import com.potslab.potsy.core.designsystem.components.PotsySwitchRow
import com.potslab.potsy.core.designsystem.components.PotsyTextField
import com.potslab.potsy.core.designsystem.components.PotsyWrapRow
import com.potslab.potsy.core.designsystem.theme.LocalPotsyColors
import com.potslab.potsy.core.designsystem.theme.LocalPotsyTypography
import com.potslab.potsy.core.model.AvatarState
import com.potslab.potsy.core.model.CallDirection
import com.potslab.potsy.core.model.CallLogEntry
import com.potslab.potsy.core.model.CallMode
import com.potslab.potsy.core.model.CallState
import com.potslab.potsy.core.model.CallTranscriptEntry
import com.potslab.potsy.core.model.ScheduledCall
import com.potslab.potsy.core.model.SpeakerRole

/**
 * LINK → Звонки: режимы A/B/C (VoIP/SIP, SIM-скрининг, плагин), SIP-настройки, выбор
 * TTS/STT, ограничения SIM, тумблер «Занят (автоприём агентом)» с приветствием,
 * черновик исходящего звонка, входящий вызов, а также вкладки «Журнал» и «Расписание».
 */
@Composable
fun TelephonyScreen(
    state: TelephonyUiState,
    vm: TelephonyViewModel,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.lg, bottom = DefaultPotsyDimens.screenBottomInset),
    onOpenActiveCall: () -> Unit = {},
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
                Text(text = "Звонки", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = "Режим: ${state.selectedMode.label} · секретарь: ${if (state.busyEnabled) "включён" else "выключен"}",
                    style = typography.monoMicro,
                    color = colors.neonCyan,
                )
            }
            PotsyBadge(text = "Звонки", color = colors.neonCyan)
        }
        if (state.message != null) PotsyBadge(text = state.message, color = colors.neonMint)

        NeonTabRow(
            tabs = TelephonyUiState.SUB_TABS,
            selectedIndex = state.subTab,
            onSelect = vm::setSubTab,
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )

        when (state.subTab) {
            0 -> ModesTab(state, vm, onOpenActiveCall)
            1 -> CallLogScreen(state, vm)
            else -> SecretaryScheduleScreen(state, vm)
        }
    }
}

@Composable
private fun ModesTab(state: TelephonyUiState, vm: TelephonyViewModel, onOpenActiveCall: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val context = LocalContext.current
    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { vm.refreshRoles() }
    val roleLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { vm.refreshRoles() }
    val dialLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val callLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {}
    val permissionRows = remember(state.permissionsTick, state.roleState) { TelephonyPermissions.statusRows(context) }

    state.incoming?.let { call ->
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonAmber), active = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "ВХОДЯЩИЙ ЗВОНОК", style = typography.monoMicro, color = colors.neonPulseMagenta, modifier = Modifier.weight(1f))
                PotsyBadge(text = call.mode.label, color = colors.neonAmber)
            }
            Text(text = call.party.name, style = typography.headlineMedium, color = colors.textPrimary)
            Text(
                text = "${call.party.number ?: "номер скрыт"} · ${call.agentGreeting ?: "агент готов принятия"}",
                style = typography.monoSmall,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(dimens.space6))
            Row(horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                PotsyButton(text = "Ответить", onClick = vm::answerIncoming, accent = colors.neonMint, filled = true)
                PotsyButton(text = "Отклонить", onClick = vm::declineIncoming, accent = colors.danger)
            }
        }
    }

    state.active?.let { call ->
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonCyan), active = true) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(text = "АКТИВНЫЙ ЗВОНОК", style = typography.monoMicro, color = colors.neonPulseMagenta, modifier = Modifier.weight(1f))
                PotsyBadge(text = call.state.label, color = colors.neonMint)
            }
            Text(text = call.party.name, style = typography.titleMedium, color = colors.textPrimary)
            Text(
                text = "цель: ${call.goal ?: "—"} · линия: ${call.audioRoute.name}",
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(dimens.space6))
            PotsyWrapRow {
                PotsyButton(text = "Открыть звонок", onClick = onOpenActiveCall, accent = colors.neonCyan, filled = true)
                PotsyButton(text = "Перехватить", onClick = vm::intercept, accent = colors.neonAmber)
                PotsyButton(text = "Завершить", onClick = vm::endCall, accent = colors.danger)
            }
        }
    }

    PotsySectionHeader(
        title = "Режим работы телефонии",
        subtitle = "A — звонки через интернет · B — звонки по SIM со скринингом · C — внешний плагин",
        accent = colors.neonCyan,
    )
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
        PotsyOptionRow(
            options = CallMode.entries.map { it.label },
            selectedIndex = CallMode.entries.indexOf(state.selectedMode),
            onSelect = vm::selectModeByIndex,
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        when (state.selectedMode) {
            CallMode.SIP_VOIP -> {
                if (!state.voipEngineAvailable) {
                    Spacer(Modifier.height(dimens.xs))
                    PotsyBadge(text = "скоро", color = colors.neonAmber)
                }
                Spacer(Modifier.height(dimens.xs))
                Text(
                    text =
                        if (state.voipEngineAvailable) {
                            "Режим A (VoIP/SIP, полный дуплекс): агент и секретарь ведут звонок целиком."
                        } else {
                            "VoIP-звонки в этой сборке недоступны — подключим движок позже; настройки сохраняются на устройстве."
                        },
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
            CallMode.SIM_SCREENING ->
                Text(
                    text = "Режим B: система применяет правила «Занят»/календарь/списки, агент — суфлёр и уведомления. " +
                        "Захват SIM-аудио сторонним приложением невозможен: голосовой секретарь и запись работают в Режиме A.",
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
            CallMode.PLUGIN -> {
                if (!state.pluginEngineAvailable) {
                    Spacer(Modifier.height(dimens.xs))
                    PotsyBadge(text = "скоро", color = colors.neonAmber)
                }
                Spacer(Modifier.height(dimens.xs))
                Text(
                    text =
                        if (state.pluginEngineAvailable) {
                            "Режим C: телефония через внешний плагин на локальном устройстве."
                        } else {
                            "Плагин-телефония в этой сборке недоступна — подключим позже."
                        },
                    style = typography.bodyMedium,
                    color = colors.textSecondary,
                )
            }
        }
    }

    if (state.selectedMode == CallMode.SIP_VOIP) {
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.glassStroke)) {
            Text(text = "SIP-НАСТРОЙКИ", style = typography.monoMicro, color = colors.neonCyan)
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(value = state.sipHost, onValueChange = vm::updateSipHost, label = "SIP-сервер (host:port)", modifier = Modifier.fillMaxWidth(), accent = colors.neonCyan)
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(value = state.sipUser, onValueChange = vm::updateSipUser, label = "SIP-пользователь", modifier = Modifier.fillMaxWidth(), accent = colors.neonCyan)
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(value = state.sipPassword, onValueChange = vm::updateSipPassword, label = "SIP-пароль", modifier = Modifier.fillMaxWidth(), accent = colors.neonViolet)
            Spacer(Modifier.height(dimens.space6))
            Text(text = "Голос агента", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = TelephonyUiState.TTS_LABELS,
                selectedIndex = TelephonyUiState.TTS_VOICES.indexOf(state.ttsVoice).coerceAtLeast(0),
                onSelect = vm::setTtsVoiceByIndex,
                accent = colors.neonPulseMagenta,
            )
            Text(text = "Распознавание речи", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = TelephonyUiState.STT_LABELS,
                selectedIndex = TelephonyUiState.STT_VARIANTS.indexOf(state.sttVariant).coerceAtLeast(0),
                onSelect = vm::setSttVariantByIndex,
                accent = colors.neonMint,
            )
        }
    }

    if (state.selectedMode == CallMode.SIM_SCREENING) {
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonCyan)) {
            Text(text = "РОЛИ И ОГРАНИЧЕНИЯ SIM", style = typography.monoMicro, color = colors.neonAmber)
            Spacer(Modifier.height(dimens.space6))
            RoleBadge("Роль «Скрининг звонков»", state.roleState.hasCallScreeningRole)
            RoleBadge("Роль «Телефон» (по умолчанию)", state.roleState.hasDialerRole)
            permissionRows.forEach { (label, granted) -> RoleBadge(label, granted) }
            Spacer(Modifier.height(dimens.space6))
            Text(
                text = "Ограничения SIM: захват и запись SIM-аудио сторонним приложением невозможны (Режим B). Доступны скрининг входящих, журнал/контакты, суфлёр и ACTION_CALL/ACTION_DIAL. Для голосового секретаря нужен Режим A (VoIP/SIP).",
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            PotsySwitchRow(
                title = "Подтверждаю ограничения SIM",
                subtitle = "Агент не будет изменять настройки системы без явного действия",
                checked = state.simRestrictionsAck,
                onCheckedChange = vm::setSimRestrictionsAck,
                accent = colors.neonAmber,
            )
            Spacer(Modifier.height(dimens.xs))
            PotsyWrapRow {
                PotsyButton(
                    text = "Запросить разрешения",
                    onClick = { permissionLauncher.launch(TelephonyPermissions.runtimePermissions().toTypedArray()) },
                    accent = colors.neonMint,
                    filled = true,
                )
                PotsyButton(
                    text = "Роль «Скрининг звонков»",
                    onClick = {
                        val intent = TelephonyPermissions.roleRequestIntent(context, RoleManager.ROLE_CALL_SCREENING)
                        if (intent != null) roleLauncher.launch(intent) else vm.postMessage("Роль «Скрининг звонков» уже выдана или недоступна")
                    },
                    accent = colors.neonCyan,
                )
                PotsyButton(
                    text = "Роль «Телефон»",
                    onClick = {
                        val intent = TelephonyPermissions.roleRequestIntent(context, RoleManager.ROLE_DIALER)
                        if (intent != null) roleLauncher.launch(intent) else vm.postMessage("Роль «Телефон» уже выдана или недоступна")
                    },
                    accent = colors.neonCyan,
                )
                PotsyButton(text = "Обновить статусы", onClick = vm::refreshRoles, accent = colors.neonAmber)
                if (state.supportsSimulation) {
                    PotsyButton(
                        text = "Смоделировать входящий звонок (Курьер)",
                        onClick = vm::simulateIncomingCall,
                        accent = colors.neonAmber,
                    )
                }
            }
        }
    }

    if (state.selectedMode == CallMode.SIM_SCREENING) {
        ScreeningListsCard(state, vm)
    }

    if (state.selectedMode == CallMode.PLUGIN) {
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan)) {
            Text(text = "ПЛАГИН-ТЕЛЕФОНИЯ", style = typography.monoMicro, color = colors.neonViolet)
            Text(
                text =
                    if (state.pluginEngineAvailable) {
                        "Звонки идут через внешнего провайдера-плагина на этом устройстве."
                    } else {
                        "Внешний провайдер подключается плагином; в этой сборке плагин недоступен."
                    },
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            Spacer(Modifier.height(dimens.space6))
            PotsyWrapRow {
                PotsyButton(text = "Подключить плагин", onClick = { vm.selectMode(CallMode.PLUGIN) }, accent = colors.neonViolet, filled = true)
                PotsyButton(text = "Исходящий звонок", onClick = vm::prepareCall, accent = colors.neonCyan)
            }
        }
    }

    PotsySectionHeader(
        title = "Секретарь · Занят",
        subtitle = "Автоприём входящих агентом с приветствием",
        accent = colors.neonPulseMagenta,
    )
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonAmber)) {
        PotsySwitchRow(
            title = "Занят (автоприём агентом)",
            subtitle = if (state.busyEnabled) "Агент отвечает на входящие: ${state.secretary.greetingTemplate}" else "Звонки поступают как обычно",
            checked = state.busyEnabled,
            onCheckedChange = vm::setBusy,
            accent = colors.neonPulseMagenta,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(
            value = state.greetingDraft,
            onValueChange = vm::updateGreeting,
            label = "Приветствие агента",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonPulseMagenta,
            singleLine = false,
            minLines = 2,
        )
        Spacer(Modifier.height(dimens.space6))
        PotsyButton(text = "Сохранить приветствие", onClick = vm::saveGreeting, accent = colors.neonMint, filled = true)
        Spacer(Modifier.height(dimens.xs))
        Text(
            text = "лимит ${state.secretary.maxDurationSec} с · стикеры: ${if (state.secretary.createStickers) "да" else "нет"} · ESP32: ${if (state.secretary.notifyCompanion) "да" else "нет"}",
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
    }

    PotsySectionHeader(
        title = "Новый исходящий звонок",
        subtitle = "Кому звонить и зачем — агент сформирует предпросмотр",
        accent = colors.neonCyan,
    )
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
        PotsyTextField(
            value = state.contactQuery,
            onValueChange = vm::updateContactQuery,
            placeholder = "Найти контакт по имени/телефону/организации",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonCyan,
        )
        Spacer(Modifier.height(dimens.space6))
        val contacts = state.filteringContacts.take(5)
        if (contacts.isNotEmpty()) {
            PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                contacts.forEach { contact ->
                    PotsyChip(
                        text = contact.name,
                        selected = state.draftContactName == contact.name,
                        onClick = { vm.pickContact(contact) },
                        accent = colors.neonMint,
                    )
                }
            }
            Spacer(Modifier.height(dimens.space6))
        }
        PotsyTextField(value = state.draftContactName, onValueChange = vm::updateDraftName, label = "Контакт / имя", modifier = Modifier.fillMaxWidth(), accent = colors.neonCyan)
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(value = state.draftPhone, onValueChange = vm::updateDraftPhone, label = "Номер (необязательно)", modifier = Modifier.fillMaxWidth(), accent = colors.neonCyan)
        Spacer(Modifier.height(dimens.space6))
        PotsyTextField(value = state.draftGoal, onValueChange = vm::updateDraftGoal, label = "Цель звонка", modifier = Modifier.fillMaxWidth(), accent = colors.neonViolet, singleLine = false, minLines = 2)
        Spacer(Modifier.height(dimens.sm))
        PotsyButton(text = "Подготовить звонок", onClick = vm::prepareCall, accent = colors.neonCyan, filled = true)
        val phone = state.draftPhone.trim()
        if (phone.isNotEmpty()) {
            Spacer(Modifier.height(dimens.space6))
            PotsyWrapRow {
                PotsyButton(
                    text = "Позвонить по SIM",
                    onClick = {
                        if (TelephonyPermissions.has(context, Manifest.permission.CALL_PHONE)) {
                            runCatching { callLauncher.launch(SimDialIntents.callIntent(phone)) }
                                .onFailure { dialLauncher.launch(SimDialIntents.dialIntent(phone)) }
                        } else {
                            dialLauncher.launch(SimDialIntents.dialIntent(phone))
                            vm.postMessage("Нет разрешения CALL_PHONE — открыт системный набор номера")
                        }
                    },
                    accent = colors.neonMint,
                    filled = true,
                )
                PotsyButton(
                    text = "Набрать (dialer)",
                    onClick = { dialLauncher.launch(SimDialIntents.dialIntent(phone)) },
                    accent = colors.neonAmber,
                )
            }
        }
    }
}

@Composable
private fun ScreeningListsCard(state: TelephonyUiState, vm: TelephonyViewModel) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val policy = state.screeningPolicy
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonMint, colors.neonCyan)) {
        Text(text = "СПИСКИ И НЕИЗВЕСТНЫЕ НОМЕРА", style = typography.monoMicro, color = colors.neonMint)
        Text(
            text = "Правила скрининга: белый список → чёрный список → контакт → «Занят» → календарь → неизвестные. " +
                "Номера сравниваются по последним 10 цифрам (разные коды страны — один номер).",
            style = typography.monoMicro,
            color = colors.textSecondary,
        )
        Spacer(Modifier.height(dimens.space6))
        Text(text = "Чёрный список (отклонять)", style = typography.monoSmall, color = colors.danger)
        PotsyTextField(
            value = state.blacklistDraft,
            onValueChange = vm::updateBlacklistDraft,
            placeholder = "+7 (926) 000-00-00",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.danger,
        )
        Spacer(Modifier.height(dimens.xs))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyButton(text = "Добавить в чёрный", onClick = vm::addToBlacklist, accent = colors.danger, filled = true)
            policy.blacklist.forEach { number ->
                PotsyChip(text = "✕ $number", selected = false, onClick = { vm.removeFromBlacklist(number) }, accent = colors.danger)
            }
        }
        Spacer(Modifier.height(dimens.sm))
        Text(text = "Белый список (всегда пропускать)", style = typography.monoSmall, color = colors.neonMint)
        PotsyTextField(
            value = state.whitelistDraft,
            onValueChange = vm::updateWhitelistDraft,
            placeholder = "+7 (495) 120-20-20",
            modifier = Modifier.fillMaxWidth(),
            accent = colors.neonMint,
        )
        Spacer(Modifier.height(dimens.xs))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyButton(text = "Добавить в белый", onClick = vm::addToWhitelist, accent = colors.neonMint, filled = true)
            policy.whitelist.forEach { number ->
                PotsyChip(text = "✕ $number", selected = false, onClick = { vm.removeFromWhitelist(number) }, accent = colors.neonMint)
            }
        }
        Spacer(Modifier.height(dimens.sm))
        Text(text = "Неизвестные номера", style = typography.monoSmall, color = colors.textSecondary)
        PotsyOptionRow(
            options = TelephonyUiState.UNKNOWN_POLICY_OPTIONS,
            selectedIndex = policy.unknownCallerPolicy.ordinal.coerceIn(0, TelephonyUiState.UNKNOWN_POLICY_OPTIONS.lastIndex),
            onSelect = vm::setUnknownCallerPolicyByIndex,
            accent = colors.neonAmber,
        )
    }
}

@Composable
private fun RoleBadge(name: String, granted: Boolean) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
        Text(text = name, style = typography.monoSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
        PotsyBadge(text = if (granted) "РАЗРЕШЕНО" else "НЕ ВЫДАНО", color = if (granted) colors.neonMint else colors.danger)
    }
}

/** Вкладка «Журнал»: история звонков с итогами, длительностью и стикерами. */
@Composable
fun CallLogScreen(
    state: TelephonyUiState,
    vm: TelephonyViewModel,
    modifier: Modifier = Modifier,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(dimens.space10)) {
        PotsySectionHeader(
            title = "Журнал звонков",
            subtitle = "Записей: ${state.callLog.size} · повторный звонок из записи",
            accent = colors.neonAmber,
        )
        if (state.callLog.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(text = "Журнал пуст. Совершите звонок — он появится здесь.", style = typography.bodyMedium, color = colors.textSecondary)
            }
        }
        state.callLog.forEach { entry -> CallLogCard(entry = entry, onReuse = { vm.reuseLogEntry(entry) }) }
    }
}

@Composable
private fun CallLogCard(entry: CallLogEntry, onReuse: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.glassStroke)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            Column(Modifier.weight(1f)) {
                Text(text = entry.party.name, style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text =
                        "${if (entry.direction == CallDirection.INCOMING) "↙ входящий" else "↗ исходящий"} · " +
                            "${entry.mode.label} · ${Formatters.formatDuration(entry.durationMs)} · " +
                            "${Formatters.formatDate(entry.startedAt)}",
                    style = typography.monoMicro,
                    color = colors.neonAmber,
                )
            }
            PotsyBadge(text = entry.state.label, color = if (entry.state == CallState.ENDED) colors.textSecondary else colors.neonMint)
        }
        if (entry.summary.isNotBlank()) {
            Spacer(Modifier.height(dimens.xs))
            Text(text = entry.summary, style = typography.bodyMedium, color = colors.textSecondary)
        }
        Spacer(Modifier.height(dimens.space6))
        PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
            if (entry.stickerIds.isNotEmpty()) PotsyBadge(text = "стикеры: ${entry.stickerIds.size}", color = colors.neonViolet)
            if (entry.recorded) PotsyBadge(text = "запись сохранена", color = colors.neonMint)
            PotsyButton(text = "Позвонить снова", onClick = onReuse, accent = colors.neonCyan)
        }
    }
}

/** Вкладка «Расписание»: когда/кому/цель/повтор/лимит и список запланированных звонков. */
@Composable
fun SecretaryScheduleScreen(
    state: TelephonyUiState,
    vm: TelephonyViewModel,
    modifier: Modifier = Modifier,
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(dimens.space10)) {
        PotsySectionHeader(
            title = "Расписание звонков секретаря",
            subtitle = "Когда позвонить · кому · цель · повтор · лимит разговора",
            accent = colors.neonViolet,
        )
        GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan)) {
            Text(text = "НОВОЕ НАПОМИНАНИЕ-ЗВОНОК", style = typography.monoMicro, color = colors.neonViolet)
            Spacer(Modifier.height(dimens.space6))
            PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                state.contacts.take(3).forEach { contact ->
                    PotsyChip(
                        text = contact.name,
                        selected = state.scheduleContact == contact.name,
                        onClick = { vm.pickScheduleContact(contact) },
                        accent = colors.neonMint,
                    )
                }
            }
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(value = state.scheduleContact, onValueChange = vm::updateScheduleContact, label = "Кому (контакт)", modifier = Modifier.fillMaxWidth(), accent = colors.neonViolet)
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(value = state.schedulePhone, onValueChange = vm::updateSchedulePhone, label = "Телефон", modifier = Modifier.fillMaxWidth(), accent = colors.neonViolet)
            Spacer(Modifier.height(dimens.space6))
            PotsyTextField(value = state.scheduleGoal, onValueChange = vm::updateScheduleGoal, label = "Цель звонка", modifier = Modifier.fillMaxWidth(), accent = colors.neonViolet, singleLine = false, minLines = 2)
            Spacer(Modifier.height(dimens.space6))
            Text(text = "Когда позвонить", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = TelephonyUiState.WHEN_OPTIONS,
                selectedIndex = state.scheduleWhenIndex,
                onSelect = vm::setScheduleWhenByIndex,
                accent = colors.neonCyan,
            )
            Text(text = "Повтор", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = TelephonyUiState.REPEAT_OPTIONS,
                selectedIndex = state.scheduleRepeatIndex,
                onSelect = vm::setScheduleRepeatByIndex,
                accent = colors.neonAmber,
            )
            Text(text = "Лимит разговора", style = typography.monoSmall, color = colors.textSecondary)
            PotsyOptionRow(
                options = TelephonyUiState.LIMIT_OPTIONS,
                selectedIndex = state.scheduleLimitIndex,
                onSelect = vm::setScheduleLimitByIndex,
                accent = colors.neonPulseMagenta,
            )
            Spacer(Modifier.height(dimens.sm))
            PotsyButton(text = "Запланировать звонок", onClick = vm::createSchedule, accent = colors.neonViolet, filled = true)
        }

        if (state.schedules.isEmpty()) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(text = "Запланированных звонков нет.", style = typography.bodyMedium, color = colors.textSecondary)
            }
        }
        state.schedules.forEach { schedule -> ScheduleCard(schedule = schedule, limitLabel = TelephonyUiState.LIMIT_OPTIONS[state.scheduleLimitIndex], onCancel = { vm.cancelSchedule(schedule.id) }) }
    }
}

@Composable
private fun ScheduleCard(schedule: ScheduledCall, limitLabel: String, onCancel: () -> Unit) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonAmber)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(text = schedule.contactName, style = typography.titleMedium, color = colors.textPrimary)
                Text(
                    text = "${Formatters.formatDate(schedule.scheduledAt)} · повтор: ${schedule.repeatRule ?: "один раз"} · лимит: $limitLabel",
                    style = typography.monoMicro,
                    color = colors.neonViolet,
                )
            }
            val statusLabel =
                when (schedule.status) {
                    "scheduled" -> "Запланирован"
                    "running" -> "Идёт"
                    "done" -> "Выполнен"
                    "cancelled" -> "Отменён"
                    else -> "Запланирован"
                }
            PotsyBadge(text = statusLabel, color = if (schedule.enabled) colors.neonMint else colors.textMuted)
        }
        Text(text = "цель: ${schedule.goal}", style = typography.bodyMedium, color = colors.textSecondary)
        Spacer(Modifier.height(dimens.xs))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            PotsyBadge(text = schedule.mode.label, color = colors.neonCyan)
            Spacer(Modifier.weight(1f))
            PotsyButton(text = "Отменить", onClick = onCancel, accent = colors.danger)
        }
    }
}

/** Overlay-экран предпросмотра исходящего звонка с подтверждением/отменой. */
@Composable
fun OutgoingCallPreviewScreen(
    state: TelephonyUiState,
    vm: TelephonyViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.xl, bottom = DefaultPotsyDimens.xl),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val preview = state.outgoingPreview
    val unavailableReason =
        preview?.let {
            previewUnavailableReason(
                mode = it.mode,
                voipAvailable = state.voipEngineAvailable,
                pluginAvailable = state.pluginEngineAvailable,
                hasPhoneNumber = !it.party.number.isNullOrBlank(),
            )
        }
    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(contentPadding),
            verticalArrangement = Arrangement.spacedBy(dimens.md),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                PotsyButton(text = "← Назад", onClick = { vm.cancelPreview(); onBack() }, accent = colors.textSecondary)
                Column(Modifier.weight(1f)) {
                    Text(text = "Предпросмотр звонка", style = typography.headlineMedium, color = colors.textPrimary)
                    Text(text = "Проверьте детали и подтвердите", style = typography.monoMicro, color = colors.neonAmber)
                }
                if (preview != null) PotsyBadge(text = "CALL DRAFT", color = colors.neonAmber)
            }
            if (preview == null) {
                GlassCard(Modifier.fillMaxWidth()) {
                    Text(text = "Черновик звонка не готов", style = typography.bodyMedium, color = colors.textSecondary)
                }
            } else {
                GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonAmber, colors.neonCyan), active = true) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
                        Text(text = "КОМУ", style = typography.monoMicro, color = colors.neonCyan, modifier = Modifier.weight(1f))
                        PotsyBadge(text = preview.mode.label, color = colors.neonCyan)
                    }
                    Text(text = preview.party.name, style = typography.headlineMedium, color = colors.textPrimary)
                    Text(
                        text = preview.party.number ?: "номер будет выбран из контакта",
                        style = typography.monoSmall,
                        color = colors.neonCyan,
                    )
                    Spacer(Modifier.height(dimens.sm))
                    Text(text = "ЦЕЛЬ ЗВОНКА", style = typography.monoMicro, color = colors.neonAmber)
                    Text(text = preview.goal ?: "—", style = typography.bodyLarge, color = colors.textPrimary)
                }

                GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
                    Text(text = "РАЗРЕШЁННЫЕ ДАННЫЕ", style = typography.monoMicro, color = colors.neonCyan)
                    Text(
                        text = "Что агенту можно называть собеседнику",
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                    )
                    Spacer(Modifier.height(dimens.space6))
                    PotsyWrapRow(horizontalArrangement = Arrangement.spacedBy(dimens.space6), verticalArrangement = Arrangement.spacedBy(dimens.space6)) {
                        CallPreviewOptions.ALLOWED_DATA.forEach { label ->
                            PotsyChip(
                                text = label,
                                selected = label in state.allowedData,
                                onClick = { vm.toggleAllowedData(label) },
                                accent = colors.neonCyan,
                            )
                        }
                    }
                    Text(
                        text =
                            if (state.allowedData.isEmpty()) {
                                "Ничего не выбрано — агент назовёт только приветствие и цель"
                            } else {
                                "Выбрано: ${state.allowedData.joinToString(", ")}"
                            },
                        style = typography.monoMicro,
                        color = colors.textSecondary,
                    )
                }

                GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonAmber)) {
                    Text(text = "ЛИМИТ РАЗГОВОРА", style = typography.monoMicro, color = colors.neonPulseMagenta)
                    Spacer(Modifier.height(dimens.space6))
                    PotsyOptionRow(
                        options = CallPreviewOptions.LIMIT_LABELS,
                        selectedIndex = state.callLimitIndex.coerceIn(0, CallPreviewOptions.LIMIT_LABELS.lastIndex),
                        onSelect = vm::setCallLimitByIndex,
                        accent = colors.neonPulseMagenta,
                    )
                    Spacer(Modifier.height(dimens.space6))
                    Text(text = "Голос агента", style = typography.monoSmall, color = colors.textSecondary)
                    PotsyOptionRow(
                        options = TelephonyUiState.TTS_LABELS,
                        selectedIndex = TelephonyUiState.TTS_VOICES.indexOf(state.ttsVoice).coerceAtLeast(0),
                        onSelect = vm::setTtsVoiceByIndex,
                        accent = colors.neonAmber,
                    )
                    Text(text = "Распознавание речи", style = typography.monoSmall, color = colors.textSecondary)
                    PotsyOptionRow(
                        options = TelephonyUiState.STT_LABELS,
                        selectedIndex = TelephonyUiState.STT_VARIANTS.indexOf(state.sttVariant).coerceAtLeast(0),
                        onSelect = vm::setSttVariantByIndex,
                        accent = colors.neonMint,
                    )
                    if (preview.mode == CallMode.SIM_SCREENING) {
                        Text(
                            text = "SIM: системный набор, аудио у пользователя — агент подсказывает реплики",
                            style = typography.monoMicro,
                            color = colors.textSecondary,
                        )
                    }
                }

                GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan)) {
                    Text(text = "ПРИВЕТСТВИЕ", style = typography.monoMicro, color = colors.neonViolet)
                    Spacer(Modifier.height(dimens.xs))
                    Text(
                        text = outgoingGreetingTemplate(preview.party.name, preview.goal),
                        style = typography.bodyMedium,
                        color = colors.textPrimary,
                    )
                }
            }
        }

        if (preview != null) {
            // CTA в фиксированной нижней панели (thumb-zone) с учётом системной навигации.
            Column(
                modifier =
                    Modifier.fillMaxWidth()
                        .background(colors.obsidianSurface)
                        .navigationBarsPadding()
                        .padding(horizontal = dimens.lg, vertical = dimens.md),
                verticalArrangement = Arrangement.spacedBy(dimens.sm),
            ) {
                if (unavailableReason != null) {
                    Text(
                        text = unavailableReason,
                        style = typography.monoSmall,
                        color = colors.neonAmber,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(dimens.md)) {
                    PotsyButton(
                        text = "Подтвердить и позвонить",
                        onClick = vm::confirmCall,
                        accent = colors.neonMint,
                        filled = true,
                        enabled = unavailableReason == null,
                        modifier = Modifier.weight(1f),
                    )
                    PotsyButton(
                        text = "Отмена",
                        onClick = { vm.cancelPreview(); onBack() },
                        accent = colors.danger,
                    )
                }
            }
        }
    }
}

/** Overlay-экран активного AI-звонка: аватар CALL_ACTIVE, живой транскрипт, перехват и маршрут. */
@Composable
fun ActiveAiCallScreen(
    state: TelephonyUiState,
    vm: TelephonyViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(start = DefaultPotsyDimens.lg, end = DefaultPotsyDimens.lg, top = DefaultPotsyDimens.xl, bottom = DefaultPotsyDimens.xl),
) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val call = state.active
    val clockMs = callClockMs(call, state.transcript)
    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding),
        verticalArrangement = Arrangement.spacedBy(dimens.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.sm)) {
            PotsyButton(text = "← Свернуть", onClick = onBack, accent = colors.textSecondary)
            Column(Modifier.weight(1f)) {
                Text(text = call?.party?.name ?: "Активный звонок", style = typography.headlineMedium, color = colors.textPrimary)
                Text(
                    text = Formatters.formatDuration(clockMs),
                    style = typography.monoMicro,
                    color = colors.neonPulseMagenta,
                )
            }
            // Один статус-чип вместо бейджа + строки состояния + режима.
            if (call != null) PotsyBadge(text = callStatusLabel(call), color = colors.neonAmber)
        }
        PotsyParticleAvatar(
            state = AvatarState.CALL_ACTIVE,
            modifier = Modifier.size(dimens.callAvatarSize),
        )
        if (call == null) {
            GlassCard(Modifier.fillMaxWidth()) {
                Text(text = "Активный звонок завершён.", style = typography.bodyMedium, color = colors.textSecondary)
            }
        } else {
            GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonPulseMagenta, colors.neonAmber), active = true) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(text = "ЦЕЛЬ", style = typography.monoMicro, color = colors.neonAmber, modifier = Modifier.weight(1f))
                    Text(text = call.mode.label, style = typography.monoMicro, color = colors.textSecondary)
                }
                Text(text = call.goal ?: "—", style = typography.bodyLarge, color = colors.textPrimary)
                if (call.agentGreeting != null) {
                    Spacer(Modifier.height(dimens.xs))
                    Text(text = "Приветствие: ${call.agentGreeting}", style = typography.bodyMedium, color = colors.textSecondary)
                }
                Spacer(Modifier.height(dimens.space6))
                Text(text = "МАРШРУТ АУДИО", style = typography.monoMicro, color = colors.neonCyan)
                // Единственный контрол маршрута: строка-дубль «Маршрут аудио: …» и бейдж убраны.
                PotsyOptionRow(
                    options = TelephonyUiState.ROUTE_OPTIONS,
                    selectedIndex = TelephonyUiState.routeIndex(call.audioRoute),
                    onSelect = vm::setAudioRouteByIndex,
                    accent = colors.neonCyan,
                )
            }

            state.screening?.let { decision ->
                var detailsExpanded by remember { mutableStateOf(false) }
                GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonViolet, colors.neonCyan)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(text = "РЕШЕНИЕ СКРИНИНГА", style = typography.monoMicro, color = colors.neonViolet, modifier = Modifier.weight(1f))
                        PotsyBadge(text = decision.action.label, color = colors.neonViolet)
                    }
                    Text(text = decision.reason, style = typography.bodyMedium, color = colors.textSecondary)
                    screeningRuleLabel(decision.rule)?.let { ruleLabel ->
                        Text(
                            text = if (detailsExpanded) "Правило: $ruleLabel" else "Детали",
                            style = typography.monoMicro,
                            color = colors.neonViolet,
                            modifier = Modifier.clickable { detailsExpanded = !detailsExpanded },
                        )
                    }
                }
            }

            PotsySectionHeader(
                title = "Живой транскрипт",
                subtitle = "реплики агента и собеседника в реальном времени",
                accent = colors.neonCyan,
            )
            GlassCard(Modifier.fillMaxWidth(), borderColors = listOf(colors.neonCyan, colors.neonViolet)) {
                if (state.transcript.isEmpty()) {
                    Text(text = "Ожидание первой реплики…", style = typography.bodyMedium, color = colors.textSecondary)
                }
                state.transcript.forEach { entry -> TranscriptRow(entry, clockMs) }
            }

            PotsyWrapRow {
                PotsyButton(text = "Перехватить", onClick = vm::intercept, accent = colors.neonAmber, filled = true)
                PotsyButton(text = "Handsfree", onClick = vm::toggleHandsfree, accent = colors.neonCyan, filled = call.handsfree)
                PotsyButton(text = "Завершить", onClick = vm::endCall, accent = colors.danger)
            }
        }
    }
}

@Composable
private fun TranscriptRow(entry: CallTranscriptEntry, clockMs: Long) {
    val dimens = LocalPotsyDimens.current
    val colors = LocalPotsyColors.current
    val typography = LocalPotsyTypography.current
    val accent =
        when (entry.role) {
            SpeakerRole.USER -> colors.neonCyan
            SpeakerRole.CONTACT -> colors.neonMint
            SpeakerRole.OTHER -> colors.neonAmber
        }
    Column(verticalArrangement = Arrangement.spacedBy(dimens.space2), modifier = Modifier.fillMaxWidth().padding(vertical = dimens.xs)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(dimens.space6)) {
            Text(text = entry.speaker, style = typography.monoSmall, color = accent)
            Text(
                text = Formatters.formatDuration(transcriptTimecodeMs(entry.startMs, clockMs)),
                style = typography.monoMicro,
                color = colors.textSecondary,
            )
            Spacer(Modifier.weight(1f))
            PotsyBadge(text = entry.role.label, color = accent)
        }
        Text(text = entry.text, style = typography.bodyMedium, color = colors.textPrimary)
    }
}
