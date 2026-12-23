package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class CallState(val label: String) {
    IDLE("Ожидание"),
    RINGING("Входящий"),
    DIALING("Набор номера"),
    ACTIVE_AGENT("Агент отвечает"),
    ACTIVE_USER("Разговор"),
    ENDED("Завершён"),
}

@Serializable
enum class CallDirection { INCOMING, OUTGOING }

@Serializable
enum class CallMode(val label: String) {
    SIP_VOIP("VoIP/SIP"),
    SIM_SCREENING("SIM (скрининг)"),
    PLUGIN("Плагин"),
}

@Serializable
enum class CallAction(val label: String) {
    ANSWER("Ответить"),
    DECLINE("Отклонить"),
    END("Завершить"),
    INTERCEPT("Перехватить"),
    SPEAKER("Громкая связь"),
    CALLBACK("Перезвонить"),
}

@Serializable
data class CallParty(
    val name: String,
    val number: String? = null,
    val contactId: String? = null,
)

@Serializable
data class CallSession(
    val id: String,
    val party: CallParty,
    val direction: CallDirection,
    val mode: CallMode,
    val state: CallState = CallState.IDLE,
    val startedAt: Long = 0,
    val endedAt: Long? = null,
    val goal: String? = null,
    val summary: String = "",
    val handsfree: Boolean = false,
    val audioRoute: AudioRoute = AudioRoute.PHONE_MIC,
    val speakerOn: Boolean = false,
    val agentGreeting: String? = null,
    val isSecretary: Boolean = false,
    val durationMs: Long = 0,
    val draftId: String? = null,
    val recorded: Boolean = true,
)

@Serializable
data class CallTranscriptEntry(
    val id: String,
    val callId: String,
    val speaker: String,
    val role: SpeakerRole,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val timestamp: Long = 0,
)

@Serializable
data class SecretarySettings(
    val busyAutoAnswerEnabled: Boolean = false,
    val greetingTemplate: String = "Здравствуйте! Я ассистент Алексея. Чем могу помочь?",
    val maxDurationSec: Int = 120,
    val createStickers: Boolean = true,
    val notifyCompanion: Boolean = true,
)

@Serializable
data class ScheduledCall(
    val id: String,
    val contactName: String,
    val phoneNumber: String? = null,
    val goal: String,
    val scheduledAt: Long,
    val repeatRule: String? = null,
    val enabled: Boolean = true,
    val mode: CallMode = CallMode.SIP_VOIP,
    val status: String = "scheduled",
    val maxDurationSec: Int = 120,
)

@Serializable
data class CallLogEntry(
    val id: String,
    val party: CallParty,
    val direction: CallDirection,
    val mode: CallMode,
    val state: CallState,
    val startedAt: Long,
    val durationMs: Long,
    val summary: String = "",
    val stickerIds: List<String> = emptyList(),
    val recorded: Boolean = true,
)

@Serializable
data class Contact(
    val id: String,
    val name: String,
    val phoneNumber: String,
    val organization: String? = null,
    val notes: String? = null,
)

@Serializable
data class ScreeningDecision(
    val callId: String,
    val action: CallAction,
    val reason: String,
    val rule: String? = null,
)

@Serializable
data class TelephonyRoleState(
    val hasCallScreeningRole: Boolean = false,
    val hasDialerRole: Boolean = false,
    val hasContactsPermission: Boolean = false,
    val hasCallLogPermission: Boolean = false,
    val hasRecordAudioPermission: Boolean = false,
)
