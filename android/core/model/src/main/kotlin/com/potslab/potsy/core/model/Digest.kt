package com.potslab.potsy.core.model

import kotlinx.serialization.Serializable

@Serializable
data class DigestPoint(
    val id: String,
    val text: String,
    val rating: Int = 0,
)

@Serializable
data class DailyDigest(
    val date: String,
    val recordingMinutes: Int,
    val conversations: Int,
    val streakDays: Int,
    val keyPoints: List<DigestPoint>,
    val focusTomorrow: String,
    val promises: List<PromiseItem> = emptyList(),
    val phraseOfDay: QuoteCard,
    val newStickersCount: Int = 0,
    val recordingsCount: Int = 0,
)

@Serializable
data class PulseFeed(
    val recordings: List<RecordingSession>,
    val digest: DailyDigest,
    val pendingStickers: List<Sticker>,
    val promises: List<PromiseItem>,
    val phraseOfDay: QuoteCard,
)
