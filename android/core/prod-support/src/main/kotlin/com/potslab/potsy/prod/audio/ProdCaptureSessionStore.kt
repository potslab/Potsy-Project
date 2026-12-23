package com.potslab.potsy.prod.audio

import com.potslab.potsy.core.common.AppResult
import com.potslab.potsy.core.common.ClockProvider
import com.potslab.potsy.core.contracts.StickerRepository
import com.potslab.potsy.core.database.dao.RecordingDao
import com.potslab.potsy.core.database.dao.TranscriptDao
import com.potslab.potsy.core.database.entity.RecordingSessionEntity
import com.potslab.potsy.core.database.entity.TranscriptSegmentEntity
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.TranscriptSegment
import java.io.File
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/**
 * Prod-хранилище записанных сессий: строка `recording_sessions` + `transcript_segments` в Room,
 * Obsidian-совместимая заметка `Transcripts/YYYY-MM-DD-<sessionId>.md` во внутренней папке
 * транскриптов. После сохранения запускает авто-саммари/стикеры ([SessionSummarizer]);
 * при недоступности модели сессия помечается «не расшифровано» без падений.
 */
class ProdCaptureSessionStore(
    private val recordingDao: RecordingDao,
    private val transcriptDao: TranscriptDao,
    private val stickerRepository: StickerRepository,
    private val summarizer: SessionSummarizer,
    private val transcriptsDir: File,
    private val clock: ClockProvider,
) : CaptureSessionStore {

    private val json = Json { encodeDefaults = true }

    override suspend fun save(session: CapturedSession): String {
        val path = "Transcripts/${fileName(session)}"
        val title = defaultTitle(session)
        val entity = session.toEntity(title = title, summary = SUMMARY_PROCESSING, vaultPath = path, stickerCount = 0)
        recordingDao.upsert(entity)
        transcriptDao.insertAll(session.segments.map { it.toEntity() })
        runCatching { writeTranscriptFile(session, title = title, summary = null, path = path) }
        return path
    }

    override suspend fun postProcess(session: CapturedSession) {
        val transcriptText = transcriptText(session.segments)
        if (transcriptText.isBlank()) {
            markSummary(session, UNRECOGNIZED_TEXT, stickerCount = 0)
            return
        }
        val result =
            runCatching { summarizer.generate(session.sessionId, transcriptText) }
                .getOrElse { SummaryResult.Unavailable(SessionSummaryGenerator.REASON_MODEL) }
        when (result) {
            is SummaryResult.Unavailable -> markSummary(session, UNRECOGNIZED_TEXT, stickerCount = 0)
            is SummaryResult.Success -> {
                val created = mutableListOf<Sticker>()
                result.stickers.forEach { sticker ->
                    val res = runCatching { stickerRepository.create(sticker) }.getOrNull()
                    if (res is AppResult.Success) created += res.value
                }
                markSummary(session, result.summary.summary, stickerCount = created.size, title = result.summary.title)
                runCatching {
                    val existing = recordingDao.getById(session.sessionId)
                    val path = existing?.vaultPath ?: "Transcripts/${fileName(session)}"
                    writeTranscriptFile(
                        session = session,
                        title = result.summary.title,
                        summary = result.summary,
                        path = path,
                    )
                }
            }
        }
    }

    private suspend fun markSummary(
        session: CapturedSession,
        summary: String,
        stickerCount: Int,
        title: String? = null,
    ) {
        runCatching {
            val existing = recordingDao.getById(session.sessionId)
            val path = existing?.vaultPath ?: "Transcripts/${fileName(session)}"
            val base =
                existing ?: session.toEntity(
                    title = defaultTitle(session),
                    summary = summary,
                    vaultPath = path,
                    stickerCount = stickerCount,
                )
            recordingDao.upsert(
                base.copy(
                    title = title?.takeIf { it.isNotBlank() } ?: base.title,
                    summary = summary,
                    stickerCount = stickerCount,
                )
            )
        }
    }

    private fun writeTranscriptFile(
        session: CapturedSession,
        title: String,
        summary: MeetingSummary?,
        path: String,
    ) {
        val slug = path.substringAfterLast('/')
        val file = File(transcriptsDir, slug)
        file.parentFile?.mkdirs()
        val createdDate = Instant.ofEpochMilli(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        val updatedDate = Instant.ofEpochMilli(clock.nowMillis()).atZone(ZoneId.systemDefault()).toLocalDate()
        val durationMin = (session.durationMs / 60_000.0)
        val speakers = session.segments.map { it.speaker.name }.distinct().ifEmpty { listOf("Вы") }
        val text =
            buildString {
                appendLine("---")
                appendLine("title: ${title.replace('\n', ' ')}")
                appendLine("tags: transcript, запись")
                appendLine("updated: $updatedDate")
                appendLine("source: ${session.source.name}")
                appendLine("duration_min: ${String.format("%.1f", durationMin).trimEnd('0').trimEnd('.')}")
                appendLine("recording_id: ${session.sessionId}")
                appendLine("speakers: ${speakers.joinToString(", ")}")
                appendLine("started: $createdDate")
                appendLine("---")
                appendLine("# $title")
                appendLine()
                if (summary != null) {
                    appendLine("## Саммари")
                    appendLine(summary.summary)
                    if (summary.bullets.isNotEmpty()) {
                        appendLine()
                        summary.bullets.forEach { appendLine("- $it") }
                    }
                    if (summary.actionItems.isNotEmpty()) {
                        appendLine()
                        appendLine("## Действия")
                        summary.actionItems.forEach { appendLine("- [ ] $it") }
                    }
                    appendLine()
                }
                appendLine("## Стенограмма")
                session.segments.forEach { segment ->
                    appendLine("- **${segment.speaker.name}** [${formatTime(segment.startMs)}]: ${segment.text}")
                }
            }
        file.writeText(text)
    }

    private fun formatTime(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSec / 60
        val seconds = totalSec % 60
        return "%02d:%02d".format(minutes, seconds)
    }

    private fun transcriptText(segments: List<TranscriptSegment>): String =
        segments
            .filter { it.text.isNotBlank() && it.text != UNRECOGNIZED_TEXT }
            .joinToString("\n") { "${it.speaker.name}: ${it.text}" }

    private fun defaultTitle(session: CapturedSession): String {
        val firstText = session.segments.firstOrNull { it.text.isNotBlank() && it.text != UNRECOGNIZED_TEXT }?.text
        if (!firstText.isNullOrBlank()) return firstText.take(60).trim()
        return "Запись ${Instant.ofEpochMilli(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()}"
    }

    private fun fileName(session: CapturedSession): String {
        val date = Instant.ofEpochMilli(session.startedAt).atZone(ZoneId.systemDefault()).toLocalDate()
        return "$date-${session.sessionId}.md"
    }

    private fun CapturedSession.toEntity(
        title: String,
        summary: String,
        vaultPath: String,
        stickerCount: Int,
    ): RecordingSessionEntity {
        val speakers = segments.map { it.speaker }.distinct().ifEmpty { listOf(SpeakerLabel("Вы", SpeakerRole.USER)) }
        return RecordingSessionEntity(
            id = sessionId,
            title = title,
            source = source.name,
            route = route.name,
            startedAt = startedAt,
            durationMs = durationMs,
            summary = summary,
            tagsJson = json.encodeToString(ListSerializer(String.serializer()), emptyList()),
            waveformJson = json.encodeToString(ListSerializer(Float.serializer()), waveform),
            speakersJson = json.encodeToString(ListSerializer(SpeakerLabel.serializer()), speakers),
            vaultPath = vaultPath,
            stickerCount = stickerCount,
            createdAt = clock.nowMillis(),
        )
    }

    private fun TranscriptSegment.toEntity(): TranscriptSegmentEntity =
        TranscriptSegmentEntity(
            id = id,
            recordingId = recordingId,
            speakerName = speaker.name,
            speakerRole = speaker.role.name,
            text = text,
            startMs = startMs,
            endMs = endMs,
            confidence = confidence,
        )

    companion object {
        const val SUMMARY_PROCESSING = "Обработка…"
        const val UNRECOGNIZED_TEXT = "не расшифровано"
    }
}
