package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class RecordingSource { PHONE, BT, ESP32 }

@Serializable
enum class AudioRoute { PHONE_MIC, PHONE_SPEAKER, BT_HEADSET, ESP32_HANDSFREE }

@Serializable
enum class SpeakerRole(val label: String) {
    USER("Пользователь"),
    CONTACT("Собеседник"),
    OTHER("Другое"),
}

@Serializable
data class SpeakerLabel(
    val name: String,
    val role: SpeakerRole,
)

@Serializable
data class RecordingSession(
    val id: String,
    val title: String,
    val source: RecordingSource,
    val route: AudioRoute = AudioRoute.PHONE_MIC,
    val startedAt: Long,
    val durationMs: Long,
    val summary: String,
    val tags: List<String> = emptyList(),
    val waveform: List<Float> = emptyList(),
    val speakers: List<SpeakerLabel> = emptyList(),
    val vaultPath: String? = null,
    val stickerCount: Int = 0,
)

@Serializable
data class TranscriptSegment(
    val id: String,
    val recordingId: String,
    val speaker: SpeakerLabel,
    val text: String,
    val startMs: Long,
    val endMs: Long,
    val confidence: Float = 1f,
)

@Serializable
data class MeetingSummary(
    val title: String,
    val summary: String,
    val bullets: List<String> = emptyList(),
    val actionItems: List<String> = emptyList(),
    val generatedAt: Long = 0,
)

@Serializable
data class RecordingDetail(
    val session: RecordingSession,
    val segments: List<TranscriptSegment>,
    val summary: MeetingSummary,
    val stickers: List<Sticker> = emptyList(),
)

@Serializable
data class AudioPipelineState(
    val running: Boolean = false,
    val source: RecordingSource? = null,
    val sessionId: String? = null,
    val elapsedMs: Long = 0,
    val vadActive: Boolean = false,
    val chunksCaptured: Int = 0,
    val route: AudioRoute = AudioRoute.PHONE_MIC,
)

sealed class CaptureEvent {
    data class Started(val sessionId: String, val source: RecordingSource) : CaptureEvent()

    data class Level(val level: AudioLevel) : CaptureEvent()

    data class Segment(val segment: TranscriptSegment) : CaptureEvent()

    data class VaultSaved(val path: String) : CaptureEvent()

    data class Stopped(val sessionId: String, val durationMs: Long) : CaptureEvent()

    data class Error(val message: String) : CaptureEvent()
}
