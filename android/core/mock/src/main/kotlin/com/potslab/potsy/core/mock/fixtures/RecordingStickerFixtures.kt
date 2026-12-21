package com.potslab.potsy.core.mock.fixtures

import com.potslab.potsy.core.model.AgentSource
import com.potslab.potsy.core.model.AgentTurn
import com.potslab.potsy.core.model.ArtifactCard
import com.potslab.potsy.core.model.ArtifactType
import com.potslab.potsy.core.model.AudioRoute
import com.potslab.potsy.core.model.CalendarEventDraft
import com.potslab.potsy.core.model.CallDraft
import com.potslab.potsy.core.model.ChatMessage
import com.potslab.potsy.core.model.ChatRole
import com.potslab.potsy.core.model.DailyDigest
import com.potslab.potsy.core.model.DigestPoint
import com.potslab.potsy.core.model.MeetingSummary
import com.potslab.potsy.core.model.PromiseItem
import com.potslab.potsy.core.model.QuoteCard
import com.potslab.potsy.core.model.RecordingSession
import com.potslab.potsy.core.model.RecordingSource
import com.potslab.potsy.core.model.SpeakerLabel
import com.potslab.potsy.core.model.SpeakerRole
import com.potslab.potsy.core.model.Sticker
import com.potslab.potsy.core.model.StickerStatus
import com.potslab.potsy.core.model.StickerType
import com.potslab.potsy.core.model.TaskItem
import com.potslab.potsy.core.model.ToolCallStatus
import com.potslab.potsy.core.model.ToolTrace
import com.potslab.potsy.core.model.TranscriptSegment

/** Богатые RU-фикстуры записей, стикеров, итогов дня и истории агента (docs/01 §3.7). */
object MockFixtures {
    const val TODAY = "2026-12-21"
    const val YESTERDAY = "2026-12-20"

    /** 2026-12-21 09:00 MSK. */
    const val BASE_EPOCH_MS = 1_797_832_800_000L
    const val HOUR_MS = 3_600_000L
    const val MINUTE_MS = 60_000L

    /** 2026-12-21 20:00 MSK — бронь столика. */
    const val DINNER_AT = 1_797_872_400_000L

    const val TZ_OFFSET_MIN = 180

    fun waveform(seed: Float, size: Int = 48): List<Float> =
        List(size) { i ->
            val x = i.toFloat() / size
            val base = 0.25f + 0.55f * kotlin.math.abs(kotlin.math.sin(x * 12.56f + seed))
            (base * (0.65f + 0.35f * kotlin.math.sin(x * 37f + seed * 3f))).coerceIn(0.05f, 1f)
        }

    val alexey = SpeakerLabel("Алексей", SpeakerRole.USER)
    val agent = SpeakerLabel("Агент", SpeakerRole.OTHER)
    val contact = SpeakerLabel("Собеседник", SpeakerRole.CONTACT)

    val recordings: List<RecordingSession> =
        listOf(
            RecordingSession(
                id = "rec_1",
                title = "Заказ столика в «Пряном»",
                source = RecordingSource.PHONE,
                route = AudioRoute.PHONE_MIC,
                startedAt = BASE_EPOCH_MS,
                durationMs = 12 * MINUTE_MS,
                summary = "Агент забронировал столик на двоих в ресторане «Пряный» на 20:00, подтвердил депозит и попросил стол у окна.",
                tags = listOf("звонки", "личное", "бронь"),
                waveform = waveform(0.4f),
                speakers = listOf(alexey, agent, SpeakerLabel("Администратор", SpeakerRole.CONTACT)),
                vaultPath = "Meetings/2026-12-21-restaurant.md",
                stickerCount = 3,
            ),
            RecordingSession(
                id = "rec_2",
                title = "Планёрка по продукту Potsy",
                source = RecordingSource.BT,
                route = AudioRoute.BT_HEADSET,
                startedAt = BASE_EPOCH_MS - 2 * HOUR_MS,
                durationMs = 48 * MINUTE_MS,
                summary = "Обсудили релиз 0.1.0: фокус на аватаре, BLE и AI Hub; Илья готовит макет до среды, демо для инвестора — к пятнице.",
                tags = listOf("работа", "продукт", "планёрка"),
                waveform = waveform(1.7f),
                speakers = listOf(alexey, SpeakerLabel("Марина", SpeakerRole.CONTACT), SpeakerLabel("Илья", SpeakerRole.CONTACT)),
                vaultPath = "Meetings/2026-12-21-planning.md",
                stickerCount = 3,
            ),
            RecordingSession(
                id = "rec_3",
                title = "Идея голосового секретаря",
                source = RecordingSource.PHONE,
                route = AudioRoute.PHONE_MIC,
                startedAt = BASE_EPOCH_MS - 5 * HOUR_MS,
                durationMs = 6 * MINUTE_MS,
                summary = "Мысль вслух: секретарь принимает входящие при режиме «Занят», записывает суть и присылает карточку с действиями на телефон и ESP32.",
                tags = listOf("идеи", "продукт", "секретарь"),
                waveform = waveform(2.9f),
                speakers = listOf(alexey),
                vaultPath = "Ideas/Голосовой секретарь.md",
                stickerCount = 1,
            ),
            RecordingSession(
                id = "rec_4",
                title = "Доставка: уточнение времени",
                source = RecordingSource.ESP32,
                route = AudioRoute.ESP32_HANDSFREE,
                startedAt = BASE_EPOCH_MS - 26 * HOUR_MS,
                durationMs = 3 * MINUTE_MS,
                summary = "Курьер Игорь уточнил время доставки: сегодня с 18:00 до 20:00, позвонит за 20 минут.",
                tags = listOf("звонки", "курьер", "доставка"),
                waveform = waveform(4.1f),
                speakers = listOf(alexey, SpeakerLabel("Курьер Игорь", SpeakerRole.CONTACT)),
                vaultPath = "Transcripts/2026-12-20-courier.md",
                stickerCount = 2,
            ),
            RecordingSession(
                id = "rec_5",
                title = "Встреча с инвестором",
                source = RecordingSource.PHONE,
                route = AudioRoute.PHONE_MIC,
                startedAt = BASE_EPOCH_MS - 28 * HOUR_MS,
                durationMs = 35 * MINUTE_MS,
                summary = "Инвестор Олег попросил живое демо на следующей неделе и юнит-экономику по локальным моделям.",
                tags = listOf("работа", "переговоры", "инвестор"),
                waveform = waveform(5.6f),
                speakers = listOf(alexey, SpeakerLabel("Олег", SpeakerRole.CONTACT)),
                vaultPath = "Meetings/2026-12-20-investor.md",
                stickerCount = 2,
            ),
            RecordingSession(
                id = "rec_6",
                title = "Вечерняя прогулка: мысли вслух",
                source = RecordingSource.ESP32,
                route = AudioRoute.ESP32_HANDSFREE,
                startedAt = BASE_EPOCH_MS - 31 * HOUR_MS,
                durationMs = 9 * MINUTE_MS,
                summary = "Размышления про баннер Potsy и фразу про интерфейс, который не мешает думать.",
                tags = listOf("личное", "идеи"),
                waveform = waveform(6.8f),
                speakers = listOf(alexey),
                vaultPath = "Ideas/Баннер Potsy.md",
                stickerCount = 2,
            ),
            RecordingSession(
                id = "rec_7",
                title = "Созвон команды по релизу 0.1.0",
                source = RecordingSource.BT,
                route = AudioRoute.BT_HEADSET,
                startedAt = BASE_EPOCH_MS - 52 * HOUR_MS,
                durationMs = 22 * MINUTE_MS,
                summary = "Собрали чек-лист релиза: прошивка для обеих плат, APK demo, обновление документации; забронировать переговорку на демо.",
                tags = listOf("работа", "релиз"),
                waveform = waveform(8.2f),
                speakers = listOf(alexey, SpeakerLabel("Марина", SpeakerRole.CONTACT)),
                vaultPath = "Meetings/2026-12-19-team.md",
                stickerCount = 2,
            ),
        )

    val transcripts: Map<String, List<TranscriptSegment>> =
        mapOf(
            "rec_1" to
                listOf(
                    TranscriptSegment("seg_1_1", "rec_1", alexey, "Закажи, пожалуйста, столик в «Пряном» на вечер, на двоих.", 0, 4_200, 0.96f),
                    TranscriptSegment("seg_1_2", "rec_1", agent, "Звоню в ресторан «Пряный» и уточняю свободные окна на 20:00.", 4_800, 8_900, 0.93f),
                    TranscriptSegment("seg_1_3", "rec_1", SpeakerLabel("Администратор", SpeakerRole.CONTACT), "Добрый вечер! На 20:00 есть столик у окна, депозит 1 000 рублей.", 9_500, 14_200, 0.91f),
                    TranscriptSegment("seg_1_4", "rec_1", agent, "Бронирую на двоих на 20:00, депозит подтверждён. Пришлю карточку.", 14_800, 19_500, 0.94f),
                ),
            "rec_2" to
                listOf(
                    TranscriptSegment("seg_2_1", "rec_2", SpeakerLabel("Марина", SpeakerRole.CONTACT), "Главный риск релиза — успеть с аватаром и BLE на обеих платах.", 0, 6_500, 0.92f),
                    TranscriptSegment("seg_2_2", "rec_2", alexey, "Давай зафиксируем: аватар, AI Hub и прошивка — приоритет P0.", 7_000, 12_400, 0.95f),
                    TranscriptSegment("seg_2_3", "rec_2", SpeakerLabel("Илья", SpeakerRole.CONTACT), "Макет AI Hub пришлю до среды, успею к демо.", 13_000, 17_800, 0.91f),
                    TranscriptSegment("seg_2_4", "rec_2", alexey, "Демо инвестору готовим к пятнице, переговорку забронирую.", 18_500, 23_000, 0.94f),
                    TranscriptSegment("seg_2_5", "rec_2", SpeakerLabel("Марина", SpeakerRole.CONTACT), "Не забудь про тесты миграции и FTS-поиск.", 23_500, 28_000, 0.9f),
                ),
            "rec_3" to
                listOf(
                    TranscriptSegment("seg_3_1", "rec_3", alexey, "А что если входящий звонок при «Занят» примет агент-секретарь?", 0, 5_000, 0.94f),
                    TranscriptSegment("seg_3_2", "rec_3", alexey, "Он поздоровается, выяснит, кто звонит и что нужно, запишет саммари.", 5_500, 10_200, 0.92f),
                    TranscriptSegment("seg_3_3", "rec_3", alexey, "А на ESP32 придёт уведомление с текстом и кнопками «Ответить / Перезвонить».", 10_800, 16_000, 0.91f),
                ),
            "rec_4" to
                listOf(
                    TranscriptSegment("seg_4_1", "rec_4", SpeakerLabel("Курьер Игорь", SpeakerRole.CONTACT), "Здравствуйте, доставка сегодня с 18:00 до 20:00, удобно?", 0, 4_000, 0.9f),
                    TranscriptSegment("seg_4_2", "rec_4", alexey, "Да, удобно, звоните за 20 минут.", 4_500, 7_200, 0.95f),
                    TranscriptSegment("seg_4_3", "rec_4", SpeakerLabel("Курьер Игорь", SpeakerRole.CONTACT), "Хорошо, буду в 19:30.", 7_600, 10_000, 0.92f),
                ),
            "rec_5" to
                listOf(
                    TranscriptSegment("seg_5_1", "rec_5", SpeakerLabel("Олег", SpeakerRole.CONTACT), "Покажите живое демо на следующей неделе.", 0, 5_000, 0.93f),
                    TranscriptSegment("seg_5_2", "rec_5", alexey, "Да, покажем агента, звонок и BLE-компаньон.", 5_500, 10_000, 0.94f),
                    TranscriptSegment("seg_5_3", "rec_5", SpeakerLabel("Олег", SpeakerRole.CONTACT), "И пришлите юнит-экономику по локальным моделям.", 10_500, 15_000, 0.91f),
                    TranscriptSegment("seg_5_4", "rec_5", alexey, "Подготовлю и отправлю до четверга.", 15_500, 20_000, 0.93f),
                ),
            "rec_6" to
                listOf(
                    TranscriptSegment("seg_6_1", "rec_6", alexey, "Баннер должен быть тёмным, с тонким неоном и аватаром из частиц.", 0, 5_500, 0.9f),
                    TranscriptSegment("seg_6_2", "rec_6", alexey, "Лучший интерфейс — тот, который не мешает думать.", 6_000, 10_500, 0.93f),
                    TranscriptSegment("seg_6_3", "rec_6", alexey, "Надо вынести это в цитату дня.", 11_000, 14_000, 0.92f),
                ),
            "rec_7" to
                listOf(
                    TranscriptSegment("seg_7_1", "rec_7", SpeakerLabel("Марина", SpeakerRole.CONTACT), "Забронируй переговорку на демо в пятницу.", 0, 5_000, 0.92f),
                    TranscriptSegment("seg_7_2", "rec_7", alexey, "Хорошо, забронирую на 15:00.", 5_500, 8_500, 0.94f),
                    TranscriptSegment("seg_7_3", "rec_7", SpeakerLabel("Марина", SpeakerRole.CONTACT), "Скорость — это привычка. Не растягиваем релиз.", 9_000, 13_500, 0.91f),
                    TranscriptSegment("seg_7_4", "rec_7", alexey, "Принято, сегодня собираем обе прошивки.", 14_000, 18_000, 0.93f),
                ),
        )

    fun summaries(): Map<String, MeetingSummary> =
        recordings.associate { rec ->
            rec.id to
                MeetingSummary(
                    title = rec.title,
                    summary = rec.summary,
                    bullets = transcripts[rec.id].orEmpty().take(3).map { "${it.speaker.name}: ${it.text}" },
                    actionItems = stickers.filter { it.recordingId == rec.id && it.type == StickerType.TASK }.map { it.title },
                    generatedAt = rec.startedAt + rec.durationMs,
                )
        }

    val promises: List<PromiseItem> =
        listOf(
            PromiseItem("pr_1", "Отправить Илье макет AI Hub до среды", BASE_EPOCH_MS + 2 * 24 * HOUR_MS, contact = "Илья"),
            PromiseItem("pr_2", "Забронировать переговорку на демо в пятницу", BASE_EPOCH_MS + 4 * 24 * HOUR_MS, contact = "Марина"),
            PromiseItem("pr_3", "Подготовить юнит-экономику по локальным моделям", BASE_EPOCH_MS + 3 * 24 * HOUR_MS, contact = "Олег"),
            PromiseItem("pr_4", "Перезвонить курьеру Игорю, если доставка задержится", BASE_EPOCH_MS + 10 * HOUR_MS, contact = "Курьер Игорь", fulfilled = true),
        )

    val stickers: List<Sticker> =
        listOf(
            Sticker(
                id = "stk_101",
                type = StickerType.CALL_DRAFT,
                status = StickerStatus.PENDING,
                title = "Позвонить в «Пряный»",
                subtitle = "Подтвердить бронь на 20:00",
                confidence = 0.87f,
                recordingId = "rec_1",
                createdAt = BASE_EPOCH_MS + 5 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS + 5 * MINUTE_MS,
                callDraft = CallDraft("call_draft_1", "Ресторан «Пряный»", "8 (495) 120-20-20", "Забронировать столик на двоих на 20:00", DINNER_AT),
                sourceQuote = "Закажи, пожалуйста, столик в «Пряном» на вечер, на двоих.",
            ),
            Sticker(
                id = "stk_102",
                type = StickerType.CALENDAR_EVENT,
                status = StickerStatus.PENDING,
                title = "Ужин в «Пряном»",
                subtitle = "Сегодня, 20:00, стол у окна",
                confidence = 0.91f,
                recordingId = "rec_1",
                createdAt = BASE_EPOCH_MS + 12 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS + 12 * MINUTE_MS,
                calendarEvent = CalendarEventDraft("cal_1", "Ужин в «Пряном»", DINNER_AT, DINNER_AT + 2 * HOUR_MS, "ул. Тверская, 12", "Стол на двоих у окна, депозит 1 000 ₽"),
            ),
            Sticker(
                id = "stk_103",
                type = StickerType.NOTE_IDEA,
                status = StickerStatus.ACCEPTED,
                title = "Секретарь на входящих",
                subtitle = "Идея: автоприём при «Занят» с саммари и карточкой",
                confidence = 0.82f,
                recordingId = "rec_3",
                createdAt = BASE_EPOCH_MS - 4 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 3 * HOUR_MS,
                notePath = "Ideas/Голосовой секретарь.md",
            ),
            Sticker(
                id = "stk_104",
                type = StickerType.CONTACT,
                status = StickerStatus.PENDING,
                title = "Добавить контакт «Пряный»",
                subtitle = "Администратор Мария, 8 (495) 120-20-20",
                confidence = 0.78f,
                recordingId = "rec_1",
                createdAt = BASE_EPOCH_MS + 15 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS + 15 * MINUTE_MS,
                contactName = "Мария, «Пряный»",
                contactPhone = "8 (495) 120-20-20",
            ),
            Sticker(
                id = "stk_105",
                type = StickerType.PROMISE,
                status = StickerStatus.PENDING,
                title = "Отправить Илье макет до среды",
                subtitle = "Обещание с планёрки",
                confidence = 0.89f,
                recordingId = "rec_2",
                createdAt = BASE_EPOCH_MS - 2 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 2 * HOUR_MS,
                promise = PromiseItem("pr_1", "Отправить Илье макет AI Hub до среды", BASE_EPOCH_MS + 2 * 24 * HOUR_MS, contact = "Илья"),
                sourceQuote = "Макет AI Hub пришлю до среды, успею к демо.",
            ),
            Sticker(
                id = "stk_106",
                type = StickerType.TASK,
                status = StickerStatus.PENDING,
                title = "Подготовить демо для инвестора",
                subtitle = "До пятницы, приоритет высокий",
                confidence = 0.84f,
                recordingId = "rec_5",
                createdAt = BASE_EPOCH_MS - 27 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 27 * HOUR_MS,
                task = TaskItem("task_1", "Подготовить демо для инвестора", BASE_EPOCH_MS + 4 * 24 * HOUR_MS, "high"),
            ),
            Sticker(
                id = "stk_107",
                type = StickerType.QUOTE,
                status = StickerStatus.PENDING,
                title = "«Лучший интерфейс — тот, который не мешает думать»",
                subtitle = "Фраза дня",
                confidence = 0.93f,
                recordingId = "rec_6",
                createdAt = BASE_EPOCH_MS - 30 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 30 * HOUR_MS,
                quote = QuoteCard("q_1", "Лучший интерфейс — тот, который не мешает думать.", "Алексей", "Прогулка"),
            ),
            Sticker(
                id = "stk_108",
                type = StickerType.CALENDAR_EVENT,
                status = StickerStatus.ACCEPTED,
                title = "Планёрка команды",
                subtitle = "Завтра, 10:00",
                confidence = 0.86f,
                recordingId = "rec_2",
                createdAt = BASE_EPOCH_MS - 2 * HOUR_MS - 30 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS - 2 * HOUR_MS,
                calendarEvent = CalendarEventDraft("cal_2", "Планёрка команды", BASE_EPOCH_MS + 24 * HOUR_MS + HOUR_MS, BASE_EPOCH_MS + 24 * HOUR_MS + HOUR_MS + 30 * MINUTE_MS),
            ),
            Sticker(
                id = "stk_109",
                type = StickerType.CONTACT,
                status = StickerStatus.ACCEPTED,
                title = "Курьер Игорь",
                subtitle = "Доставка, 8 (926) 000-11-22",
                confidence = 0.81f,
                recordingId = "rec_4",
                createdAt = BASE_EPOCH_MS - 26 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 25 * HOUR_MS,
                contactName = "Курьер Игорь",
                contactPhone = "8 (926) 000-11-22",
            ),
            Sticker(
                id = "stk_110",
                type = StickerType.TASK,
                status = StickerStatus.ACCEPTED,
                title = "Забронировать переговорку на демо",
                subtitle = "Пятница, 15:00",
                confidence = 0.8f,
                recordingId = "rec_7",
                createdAt = BASE_EPOCH_MS - 51 * HOUR_MS,
                updatedAt = BASE_EPOCH_MS - 50 * HOUR_MS,
                task = TaskItem("task_2", "Забронировать переговорку на демо", BASE_EPOCH_MS + 4 * 24 * HOUR_MS, "normal"),
            ),
            Sticker(
                id = "stk_111",
                type = StickerType.NOTE_IDEA,
                status = StickerStatus.PENDING,
                title = "Баннер Potsy: тёмный неон",
                subtitle = "Дополнить заметку про баннер",
                confidence = 0.74f,
                recordingId = "rec_6",
                createdAt = BASE_EPOCH_MS - 30 * HOUR_MS + 5 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS - 30 * HOUR_MS + 5 * MINUTE_MS,
                notePath = "Ideas/Баннер Potsy.md",
            ),
            Sticker(
                id = "stk_112",
                type = StickerType.PROMISE,
                status = StickerStatus.ACCEPTED,
                title = "Забронировать переговорку",
                subtitle = "Обещание Марине",
                confidence = 0.88f,
                recordingId = "rec_7",
                createdAt = BASE_EPOCH_MS - 51 * HOUR_MS + 5 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS - 50 * HOUR_MS,
                promise = PromiseItem("pr_2", "Забронировать переговорку на демо в пятницу", BASE_EPOCH_MS + 4 * 24 * HOUR_MS, contact = "Марина", fulfilled = false),
            ),
            Sticker(
                id = "stk_113",
                type = StickerType.QUOTE,
                status = StickerStatus.ACCEPTED,
                title = "«Скорость — это привычка»",
                subtitle = "Цитата с созвона",
                confidence = 0.79f,
                recordingId = "rec_7",
                createdAt = BASE_EPOCH_MS - 51 * HOUR_MS + 10 * MINUTE_MS,
                updatedAt = BASE_EPOCH_MS - 50 * HOUR_MS,
                quote = QuoteCard("q_2", "Скорость — это привычка.", "Марина", "Созвон по релизу"),
            ),
        )

    val phraseOfDay: QuoteCard =
        QuoteCard("q_1", "Лучший интерфейс — тот, который не мешает думать.", "Алексей", "Прогулка 20 декабря")

    val dailyDigest: DailyDigest =
        DailyDigest(
            date = TODAY,
            recordingMinutes = 148,
            conversations = 7,
            streakDays = 12,
            keyPoints =
                listOf(
                    DigestPoint("kp_1", "Столик в «Пряном» забронирован на 20:00", rating = 1),
                    DigestPoint("kp_2", "Релиз 0.1.0: аватар, AI Hub и прошивка — приоритет P0", rating = 1),
                    DigestPoint("kp_3", "Макет AI Hub от Ильи — до среды", rating = 0),
                    DigestPoint("kp_4", "Демо инвестору — к пятнице", rating = 0),
                ),
            focusTomorrow = "Забронировать переговорку на демо и собрать APK 0.1.0",
            promises = promises,
            phraseOfDay = phraseOfDay,
            newStickersCount = stickers.count { it.status == StickerStatus.PENDING },
            recordingsCount = recordings.size,
        )

    val chatHistory: List<ChatMessage> =
        listOf(
            ChatMessage("msg_1", ChatRole.USER, "Что важного было сегодня?", BASE_EPOCH_MS + 3 * HOUR_MS, turnId = "turn_seed_1"),
            ChatMessage(
                "msg_2",
                ChatRole.ASSISTANT,
                "Сегодня 7 записей на 148 минут. Главное: столик в «Пряном» на 20:00, планёрка по Potsy и идея голосового секретаря.",
                BASE_EPOCH_MS + 3 * HOUR_MS + 1_200,
                source = AgentSource.LOCAL,
                turnId = "turn_seed_1",
            ),
        )

    val toolTraces: List<ToolTrace> =
        listOf(
            ToolTrace(
                id = "trace_seed_1",
                turnId = "turn_seed_1",
                name = "search_transcripts",
                summary = "Найдено 7 записей за сегодня",
                status = ToolCallStatus.SUCCEEDED,
                startedAt = BASE_EPOCH_MS + 3 * HOUR_MS + 100,
                durationMs = 310,
                argumentsJson = """{"query":"сегодня","limit":10}""",
                resultPreview = """{"hits":7}""",
            ),
            ToolTrace(
                id = "trace_seed_2",
                turnId = "turn_seed_1",
                name = "vault_read_note",
                summary = "Итоги дня 21 декабря",
                status = ToolCallStatus.SUCCEEDED,
                startedAt = BASE_EPOCH_MS + 3 * HOUR_MS + 500,
                durationMs = 180,
                argumentsJson = """{"path":"Daily/2026-12-21.md"}""",
                resultPreview = """{"title":"Итоги дня 21 декабря"}""",
            ),
        )

    val artifacts: List<ArtifactCard> =
        listOf(
            ArtifactCard(
                id = "art_seed_1",
                type = ArtifactType.PLAN,
                title = "План релиза 0.1.0",
                subtitle = "Из планёрки по продукту",
                markdown =
                    """
                    ## План релиза 0.1.0
                    - **P0**: 3D-аватар и анимации
                    - **P0**: AI Hub (LiteRT-LM, GigaAM-v4, Piper)
                    - **P0**: прошивка для кубика и zhengchen
                    - **P1**: демо инвестору в пятницу
                    """.trimIndent(),
                createdAt = BASE_EPOCH_MS - 2 * HOUR_MS,
            ),
        )

    val turns: List<AgentTurn> =
        listOf(
            AgentTurn(
                id = "turn_seed_1",
                userText = "Что важного было сегодня?",
                assistantText = chatHistory.last().text,
                source = AgentSource.LOCAL,
                traces = toolTraces,
                artifacts = emptyList(),
                status = com.potslab.potsy.core.model.TurnStatus.DONE,
                startedAt = BASE_EPOCH_MS + 3 * HOUR_MS,
            ),
        )

    fun recordingById(id: String): RecordingSession? = recordings.firstOrNull { it.id == id }

    fun segmentsFor(recordingId: String): List<TranscriptSegment> = transcripts[recordingId].orEmpty()

    fun pendingStickers(): List<Sticker> = stickers.filter { it.status == StickerStatus.PENDING }

    fun stickerById(id: String): Sticker? = stickers.firstOrNull { it.id == id }
}
