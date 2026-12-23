package com.potslab.potsy.core.mock.fixtures

import com.potslab.potsy.core.model.VaultDocument
import com.potslab.potsy.core.model.VaultEdge
import com.potslab.potsy.core.mock.fixtures.MockFixtures.BASE_EPOCH_MS
import com.potslab.potsy.core.mock.fixtures.MockFixtures.HOUR_MS
import com.potslab.potsy.core.mock.fixtures.MockFixtures.TZ_OFFSET_MIN
import java.time.Instant
import java.time.ZoneOffset

/** Vault-фикстуры: 20 заметок в 7 папках, YAML frontmatter, [[wikilinks]], граф 20 узлов / 20+ рёбер. */
object VaultFixtures {
    private val WIKILINK = Regex("""\[\[([^\]|#]+)(?:[#|][^\]]*)?]]""")

    private fun note(
        path: String,
        title: String,
        tags: List<String>,
        body: String,
        updatedAt: Long = BASE_EPOCH_MS,
        extraFrontmatter: Map<String, String> = emptyMap(),
    ): VaultDocument {
        val frontmatter =
            linkedMapOf(
                "title" to title,
                "tags" to tags.joinToString(", "),
                "updated" to isoDate(updatedAt),
            ) + extraFrontmatter
        val content =
            buildString {
                appendLine("---")
                frontmatter.forEach { (k, v) -> appendLine("$k: $v") }
                appendLine("---")
                appendLine()
                appendLine("# $title")
                appendLine()
                appendLine(body.trim())
                appendLine()
            }
        val links = WIKILINK.findAll(body).map { it.groupValues[1].trim() }.distinct().toList()
        return VaultDocument(
            path = path,
            title = title,
            content = content,
            frontmatter = frontmatter,
            links = links,
            updatedAt = updatedAt,
            tags = tags,
        )
    }

    /** Дата обновления в ISO (`yyyy-MM-dd`) в часовом поясе фикстур — совпадает с `updatedAt`. */
    private fun isoDate(epochMs: Long): String =
        Instant.ofEpochMilli(epochMs).atOffset(ZoneOffset.ofTotalSeconds(TZ_OFFSET_MIN * 60)).toLocalDate().toString()

    val documents: List<VaultDocument> =
        listOf(
            note(
                path = "Daily/2026-12-21.md",
                title = "Итоги дня 21 декабря",
                tags = listOf("daily", "итоги"),
                updatedAt = BASE_EPOCH_MS + 5 * HOUR_MS,
                body =
                    """
                    Сегодня 7 записей и 148 минут аудио. Главное событие — [[Заказ столика в Пряном]] и [[Планёрка по продукту Potsy]].
                    Ключевые тезисы: релиз 0.1.0, аватар из частиц, AI Hub и прошивка для обеих плат.
                    Идея дня: [[Голосовой секретарь]]. Фраза дня: «Лучший интерфейс — тот, который не мешает думать.»
                    Связанные карточки: [[Забронировать переговорку]] и [[Отправить макет Илье]].
                    """.trimIndent(),
            ),
            note(
                path = "Daily/2026-12-20.md",
                title = "Итоги дня 20 декабря",
                tags = listOf("daily", "итоги"),
                updatedAt = BASE_EPOCH_MS - 20 * HOUR_MS,
                body =
                    """
                    Встреча с инвестором: см. [[Встреча с инвестором (заметка)]]. Попросили демо и юнит-экономику.
                    Курьер уточнил доставку на 19:30. Задачи на завтра: [[Подготовить демо]] и [[Забронировать переговорку]].
                    Размышления про [[Баннер Potsy]].
                    """.trimIndent(),
            ),
            note(
                path = "Transcripts/2026-12-21-restaurant.md",
                title = "Транскрипт: звонок в «Пряный»",
                tags = listOf("transcript", "звонки"),
                updatedAt = BASE_EPOCH_MS + 10 * 60_000,
                extraFrontmatter = mapOf("source" to "PHONE", "duration_min" to "12"),
                body =
                    """
                    Алексей: Закажи, пожалуйста, столик в «Пряном» на вечер, на двоих.
                    Агент: Звоню в ресторан «Пряный» и уточняю свободные окна на 20:00.
                    Администратор: Добрый вечер! На 20:00 есть столик у окна, депозит 1 000 рублей.
                    Агент: Бронирую на двоих на 20:00, депозит подтверждён.
                    Итог: [[Заказ столика в Пряном]]. Задача: [[Позвонить в Пряный]].
                    """.trimIndent(),
            ),
            note(
                path = "Transcripts/2026-12-21-planning.md",
                title = "Транскрипт: планёрка по продукту",
                tags = listOf("transcript", "работа"),
                updatedAt = BASE_EPOCH_MS - HOUR_MS,
                extraFrontmatter = mapOf("source" to "BT", "duration_min" to "48"),
                body =
                    """
                    Марина: Главный риск релиза — успеть с аватаром и BLE на обеих платах.
                    Алексей: Аватар, AI Hub и прошивка — приоритет P0.
                    Илья: Макет AI Hub пришлю до среды.
                    Итог: [[Планёрка по продукту Potsy]]. Обещание: [[Отправить макет Илье]].
                    """.trimIndent(),
            ),
            note(
                path = "Transcripts/2026-12-20-investor.md",
                title = "Транскрипт: встреча с инвестором",
                tags = listOf("transcript", "инвестор"),
                updatedAt = BASE_EPOCH_MS - 26 * HOUR_MS,
                extraFrontmatter = mapOf("source" to "PHONE", "duration_min" to "35"),
                body =
                    """
                    Олег: Покажите живое демо на следующей неделе.
                    Алексей: Покажем агента, звонок и BLE-компаньон.
                    Олег: И пришлите юнит-экономику по локальным моделям.
                    Итог: [[Встреча с инвестором (заметка)]]. Задача: [[Подготовить демо]].
                    """.trimIndent(),
            ),
            note(
                path = "Transcripts/2026-12-20-courier.md",
                title = "Транскрипт: доставка, уточнение времени",
                tags = listOf("transcript", "курьер"),
                updatedAt = BASE_EPOCH_MS - 25 * HOUR_MS,
                extraFrontmatter = mapOf("source" to "ESP32", "duration_min" to "3"),
                body =
                    """
                    Курьер Игорь: Доставка сегодня с 18:00 до 20:00, удобно?
                    Алексей: Да, удобно, звоните за 20 минут.
                    Курьер Игорь: Хорошо, буду в 19:30.
                    Связано: [[Итоги дня 20 декабря]].
                    """.trimIndent(),
            ),
            note(
                path = "Meetings/2026-12-21-restaurant.md",
                title = "Заказ столика в Пряном",
                tags = listOf("встреча", "бронь"),
                updatedAt = BASE_EPOCH_MS + 15 * 60_000,
                extraFrontmatter = mapOf("type" to "meeting", "date" to "2026-12-21"),
                body =
                    """
                    Ресторан «Пряный», ул. Тверская, 12. Столик на двоих на 20:00, стол у окна, депозит 1 000 ₽.
                    Подробности в [[Транскрипт: звонок в «Пряный»]]. Напомнить: [[Позвонить в Пряный]].
                    Итоги дня: [[Итоги дня 21 декабря]].
                    """.trimIndent(),
            ),
            note(
                path = "Meetings/2026-12-21-planning.md",
                title = "Планёрка по продукту Potsy",
                tags = listOf("встреча", "продукт"),
                updatedAt = BASE_EPOCH_MS - HOUR_MS,
                extraFrontmatter = mapOf("type" to "meeting", "date" to "2026-12-21"),
                body =
                    """
                    Приоритеты релиза 0.1.0: 3D-аватар, AI Hub (LiteRT-LM, GigaAM-v4, Piper), прошивка для кубика и zhengchen.
                    Илья готовит макет к среде — см. [[Отправить макет Илье]]. Демо инвестору в пятницу — [[Забронировать переговорку]].
                    Транскрипт: [[Транскрипт: планёрка по продукту]]. Связано с [[Итоги дня 21 декабря]].
                    """.trimIndent(),
            ),
            note(
                path = "Meetings/2026-12-20-investor.md",
                title = "Встреча с инвестором (заметка)",
                tags = listOf("встреча", "инвестор"),
                updatedAt = BASE_EPOCH_MS - 26 * HOUR_MS,
                extraFrontmatter = mapOf("type" to "meeting", "date" to "2026-12-20"),
                body =
                    """
                    Инвестор Олег: демо на следующей неделе и юнит-экономика локальных моделей.
                    Подготовить: [[Подготовить демо]] и [[Забронировать переговорку]].
                    Транскрипт: [[Транскрипт: встреча с инвестором]]. Итоги: [[Итоги дня 20 декабря]].
                    """.trimIndent(),
            ),
            note(
                path = "Meetings/2026-12-19-team.md",
                title = "Созвон команды: релиз 0.1.0",
                tags = listOf("встреча", "релиз"),
                updatedAt = BASE_EPOCH_MS - 50 * HOUR_MS,
                extraFrontmatter = mapOf("type" to "meeting", "date" to "2026-12-19"),
                body =
                    """
                    Чек-лист релиза: обе прошивки, APK demo, документация и обновление схемы БД.
                    Забронировать переговорку на демо в пятницу 15:00 — [[Забронировать переговорку]].
                    См. также [[Планёрка по продукту Potsy]] и [[Второй мозг]].
                    """.trimIndent(),
            ),
            note(
                path = "Ideas/Голосовой секретарь.md",
                title = "Голосовой секретарь",
                tags = listOf("идеи", "продукт"),
                updatedAt = BASE_EPOCH_MS - 3 * HOUR_MS,
                extraFrontmatter = mapOf("status" to "exploring"),
                body =
                    """
                    Входящий звонок при режиме «Занят» принимает агент-секретарь: здоровается, выясняет кто звонит и что нужно,
                    записывает саммари и создаёт карточки действий. На ESP32 приходит уведомление с текстом и кнопками.
                    Связано: [[Второй мозг]], [[Планёрка по продукту Potsy]].
                    """.trimIndent(),
            ),
            note(
                path = "Ideas/Баннер Potsy.md",
                title = "Баннер Potsy",
                tags = listOf("идеи", "дизайн"),
                updatedAt = BASE_EPOCH_MS - 29 * HOUR_MS,
                body =
                    """
                    Тёмный фон VoidBlack, тонкий неон Cyan→Violet, аватар из частиц и минимум текста.
                    Цитата: «Лучший интерфейс — тот, который не мешает думать.»
                    Связано: [[Итоги дня 20 декабря]] и [[Второй мозг]].
                    """.trimIndent(),
            ),
            note(
                path = "Ideas/Второй мозг.md",
                title = "Второй мозг",
                tags = listOf("идеи", "архитектура"),
                updatedAt = BASE_EPOCH_MS - 27 * HOUR_MS,
                body =
                    """
                    Local-First хранилище: Obsidian-совместимый Vault, гибридный RAG (FTS5 + векторы + RRF),
                    стикеры действий и голосовой секретарь. Связано: [[Голосовой секретарь]], [[Баннер Potsy]].
                    """.trimIndent(),
            ),
            note(
                path = "Promises/Отправить макет Илье.md",
                title = "Отправить макет Илье",
                tags = listOf("обещание", "работа"),
                updatedAt = BASE_EPOCH_MS - HOUR_MS,
                extraFrontmatter = mapOf("due" to "2026-12-23", "contact" to "Илья", "status" to "open"),
                body =
                    """
                    Обещание с [[Планёрка по продукту Potsy]]: макет AI Hub до среды.
                    Транскрипт: [[Транскрипт: планёрка по продукту]].
                    """.trimIndent(),
            ),
            note(
                path = "Promises/Забронировать переговорку.md",
                title = "Забронировать переговорку",
                tags = listOf("обещание", "работа"),
                updatedAt = BASE_EPOCH_MS - 50 * HOUR_MS,
                extraFrontmatter = mapOf("due" to "2026-12-25", "contact" to "Марина", "status" to "open"),
                body =
                    """
                    Обещание Марине: переговорка на демо в пятницу 15:00. См. [[Созвон команды: релиз 0.1.0]].
                    Связано с [[Встреча с инвестором (заметка)]].
                    """.trimIndent(),
            ),
            note(
                path = "Tasks/Подготовить демо.md",
                title = "Подготовить демо",
                tags = listOf("задача", "инвестор"),
                updatedAt = BASE_EPOCH_MS - 25 * HOUR_MS,
                extraFrontmatter = mapOf("due" to "2026-12-25", "priority" to "high", "status" to "open"),
                body =
                    """
                    Показать агенту, звонок и BLE-компаньон. Источник: [[Встреча с инвестором (заметка)]].
                    Дополнительно: [[Забронировать переговорку]].
                    """.trimIndent(),
            ),
            note(
                path = "Tasks/Купить молоко.md",
                title = "Купить молоко",
                tags = listOf("задача", "дом"),
                updatedAt = BASE_EPOCH_MS - 30 * HOUR_MS,
                extraFrontmatter = mapOf("priority" to "normal", "status" to "open"),
                body =
                    """
                    Простая задача из фоновой записи. Связано с [[Итоги дня 20 декабря]].
                    """.trimIndent(),
            ),
            note(
                path = "Tasks/Позвонить в Пряный.md",
                title = "Позвонить в Пряный",
                tags = listOf("задача", "звонки"),
                updatedAt = BASE_EPOCH_MS + 15 * 60_000,
                extraFrontmatter = mapOf("due" to "2026-12-21", "priority" to "high", "status" to "open"),
                body =
                    """
                    Подтвердить бронь на 20:00. Источник: [[Заказ столика в Пряном]] и [[Транскрипт: звонок в «Пряный»]].
                    """.trimIndent(),
            ),
            note(
                path = "Audio/2026-12-21-planning.md",
                title = "Аудио: планёрка 21 декабря",
                tags = listOf("audio"),
                updatedAt = BASE_EPOCH_MS - HOUR_MS,
                extraFrontmatter = mapOf("duration_min" to "48", "source" to "BT"),
                body =
                    """
                    Ссылка на запись rec_2. Расшифровка: [[Транскрипт: планёрка по продукту]].
                    Заметка: [[Планёрка по продукту Potsy]].
                    """.trimIndent(),
            ),
            note(
                path = "Audio/2026-12-20-investor.md",
                title = "Аудио: встреча с инвестором",
                tags = listOf("audio"),
                updatedAt = BASE_EPOCH_MS - 26 * HOUR_MS,
                extraFrontmatter = mapOf("duration_min" to "35", "source" to "PHONE"),
                body =
                    """
                    Ссылка на запись rec_5. Расшифровка: [[Транскрипт: встреча с инвестором]].
                    Заметка: [[Встреча с инвестором (заметка)]].
                    """.trimIndent(),
            ),
        )

    /** Разрешение [[wikilink]] в путь заметки Vault (по пути, имени файла или заголовку). */
    fun resolveLink(
        link: String,
        docs: List<VaultDocument> = documents,
        fromPath: String? = null,
    ): String? {
        val clean = link.trim().removeSuffix(".md")
        val fromFolder = fromPath?.substringBeforeLast('/', missingDelimiterValue = "")
        return docs
            .firstOrNull { it.path == link || it.path == "$clean.md" }
            ?.path
            ?: docs.firstOrNull { it.title.equals(clean, ignoreCase = true) }?.path
            ?: docs
                .firstOrNull {
                    it.path.substringAfterLast('/').removeSuffix(".md").equals(clean, ignoreCase = true) &&
                        (fromFolder == null || it.path.substringBeforeLast('/', "") == fromFolder)
                }
                ?.path
            ?: docs
                .firstOrNull {
                    it.path.substringAfterLast('/').removeSuffix(".md").equals(clean, ignoreCase = true)
                }
                ?.path
    }

    val edges: List<VaultEdge> =
        documents
            .flatMap { doc ->
                doc.links.mapNotNull { link ->
                    resolveLink(link, documents, doc.path)
                        ?.takeIf { it != doc.path }
                        ?.let { target -> VaultEdge(doc.path, target) }
                }
            }
            .distinctBy { it.sourcePath to it.targetPath }

    // Явные рёбра графа, гарантирующие связность (20+).
    val explicitEdges: List<VaultEdge> =
        listOf(
            VaultEdge("Daily/2026-12-21.md", "Meetings/2026-12-21-restaurant.md"),
            VaultEdge("Daily/2026-12-21.md", "Meetings/2026-12-21-planning.md"),
            VaultEdge("Daily/2026-12-21.md", "Ideas/Голосовой секретарь.md"),
            VaultEdge("Daily/2026-12-20.md", "Meetings/2026-12-20-investor.md"),
            VaultEdge("Transcripts/2026-12-21-restaurant.md", "Meetings/2026-12-21-restaurant.md"),
            VaultEdge("Transcripts/2026-12-21-planning.md", "Meetings/2026-12-21-planning.md"),
            VaultEdge("Transcripts/2026-12-20-investor.md", "Meetings/2026-12-20-investor.md"),
            VaultEdge("Meetings/2026-12-21-planning.md", "Promises/Отправить макет Илье.md"),
            VaultEdge("Meetings/2026-12-20-investor.md", "Tasks/Подготовить демо.md"),
            VaultEdge("Meetings/2026-12-19-team.md", "Promises/Забронировать переговорку.md"),
            VaultEdge("Ideas/Голосовой секретарь.md", "Ideas/Второй мозг.md"),
            VaultEdge("Ideas/Баннер Potsy.md", "Ideas/Второй мозг.md"),
            VaultEdge("Tasks/Позвонить в Пряный.md", "Meetings/2026-12-21-restaurant.md"),
            VaultEdge("Audio/2026-12-21-planning.md", "Transcripts/2026-12-21-planning.md"),
            VaultEdge("Audio/2026-12-20-investor.md", "Transcripts/2026-12-20-investor.md"),
        ).plus(edges).distinctBy { it.sourcePath to it.targetPath }
}
