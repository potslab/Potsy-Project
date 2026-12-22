package com.potslab.potsy.prod

import com.potslab.potsy.core.model.PermissionLevel
import com.potslab.potsy.core.model.ToolCategory
import com.potslab.potsy.core.model.ToolDefinition

/** JSON-схемы и категории встроенных инструментов агента (docs/06 §4). */
internal object ProdToolDefinitions {

    private fun schema(
        properties: String,
        required: List<String> = emptyList(),
        requiredJson: String? = null,
    ): String {
        val requiredPart = requiredJson ?: if (required.isEmpty()) "" else ",\"required\":[${required.joinToString(",") { "\"$it\"" }}]"
        return """{"${'$'}schema":"https://json-schema.org/draft/2020-12/schema","type":"object","additionalProperties":false,"properties":{$properties}$requiredPart}"""
    }

    val all: List<ToolDefinition> =
        listOf(
            ToolDefinition(
                name = "search_transcripts",
                description = "Поиск по транскриптам записей (FTS5)",
                category = ToolCategory.MEMORY,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "query":{"type":"string","maxLength":200},
                            "recordingId":{"type":"string"},
                            "limit":{"type":"integer","minimum":1,"maximum":20,"default":5}
                            """.trimIndent(),
                    ),
            ),
            ToolDefinition(
                name = "get_transcript",
                description = "Полный транскрипт записи с ролями и таймкодами",
                category = ToolCategory.MEMORY,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "recordingId":{"type":"string","minLength":1},
                            "maxChars":{"type":"integer","minimum":100,"maximum":40000,"default":8000}
                            """.trimIndent(),
                        required = listOf("recordingId"),
                    ),
            ),
            ToolDefinition(
                name = "now",
                description = "Текущие дата и время устройства (локальный часовой пояс)",
                category = ToolCategory.MEMORY,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema = schema(properties = ""),
            ),
            ToolDefinition(
                name = "vault_search",
                description = "Поиск по заметкам Vault (FTS5 + векторы, гибридный RAG)",
                category = ToolCategory.VAULT,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "query":{"type":"string","minLength":1,"maxLength":200},
                            "mode":{"enum":["hybrid","full_text","vector","title"],"default":"hybrid"},
                            "limit":{"type":"integer","minimum":1,"maximum":20,"default":5}
                            """.trimIndent(),
                        required = listOf("query"),
                    ),
            ),
            ToolDefinition(
                name = "vault_read_note",
                description = "Прочитать заметку Vault по пути",
                category = ToolCategory.VAULT,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties = "\"path\":{\"type\":\"string\",\"minLength\":1,\"maxLength\":200}",
                        required = listOf("path"),
                    ),
            ),
            ToolDefinition(
                name = "vault_write_note",
                description = "Создать или дописать заметку в Vault",
                category = ToolCategory.VAULT,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "path":{"type":"string","pattern":"^(Daily|Transcripts|Meetings|Ideas|Promises|Tasks|Audio)/[^/]+\\.md$"},
                            "title":{"type":"string","maxLength":120},
                            "content":{"type":"string","maxLength":40000},
                            "mode":{"enum":["create","append","overwrite"],"default":"create"}
                            """.trimIndent(),
                        required = listOf("path", "content"),
                    ),
            ),
            ToolDefinition(
                name = "calendar_find_free_slots",
                description = "Найти свободные окна в календаре",
                category = ToolCategory.CALENDAR,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "day":{"type":"string","pattern":"^\\d{4}-\\d{2}-\\d{2}$"},
                            "duration_min":{"type":"integer","minimum":15,"maximum":720,"default":60},
                            "earliest":{"type":"string","pattern":"^\\d{2}:\\d{2}$"},
                            "latest":{"type":"string","pattern":"^\\d{2}:\\d{2}$"}
                            """.trimIndent(),
                        required = listOf("day"),
                    ),
            ),
            ToolDefinition(
                name = "calendar_create_event",
                description = "Создать событие в календаре",
                category = ToolCategory.CALENDAR,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "title":{"type":"string","minLength":1,"maxLength":120},
                            "start":{"type":"string","description":"ISO-8601 с часовым поясом"},
                            "end":{"type":"string"},
                            "location":{"type":"string","maxLength":200},
                            "notes":{"type":"string","maxLength":1000},
                            "calendarId":{"type":"string"}
                            """.trimIndent(),
                        required = listOf("title", "start"),
                    ),
            ),
            ToolDefinition(
                name = "contacts_search",
                description = "Поиск контакта в телефонной книге",
                category = ToolCategory.CONTACTS,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "query":{"type":"string","minLength":1,"maxLength":100},
                            "limit":{"type":"integer","minimum":1,"maximum":10,"default":5}
                            """.trimIndent(),
                        required = listOf("query"),
                    ),
            ),
            ToolDefinition(
                name = "contacts_create",
                description = "Создать контакт",
                category = ToolCategory.CONTACTS,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "name":{"type":"string","minLength":1,"maxLength":120},
                            "phone":{"type":"string","pattern":"^[+0-9()\\-\\s]{5,20}$"},
                            "note":{"type":"string","maxLength":500}
                            """.trimIndent(),
                        required = listOf("name"),
                    ),
            ),
            ToolDefinition(
                name = "tasks_create",
                description = "Создать задачу (из стикера или реплики пользователя)",
                category = ToolCategory.TASKS,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "title":{"type":"string","minLength":1,"maxLength":160},
                            "due":{"type":"string","description":"ISO-8601 дата/время или null"},
                            "priority":{"enum":["low","normal","high"],"default":"normal"},
                            "recordingId":{"type":"string"}
                            """.trimIndent(),
                        required = listOf("title"),
                    ),
            ),
            ToolDefinition(
                name = "stickers_list",
                description = "Список стикеров (ожидающие/выполненные)",
                category = ToolCategory.TASKS,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "type":{"enum":["TASK","CALENDAR_EVENT","NOTE_IDEA","CONTACT","PROMISE","CALL_DRAFT","QUOTE"]},
                            "status":{"enum":["PENDING","ACCEPTED","DECLINED","ARCHIVED"]},
                            "limit":{"type":"integer","minimum":1,"maximum":50,"default":10}
                            """.trimIndent(),
                    ),
            ),
            ToolDefinition(
                name = "sticker_accept",
                description = "Принять или отклонить стикер",
                category = ToolCategory.TASKS,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "stickerId":{"type":"string","minLength":1},
                            "action":{"enum":["accept","decline","archive"]}
                            """.trimIndent(),
                        required = listOf("stickerId", "action"),
                    ),
            ),
            ToolDefinition(
                name = "promises_list",
                description = "Список обещаний («Держу слово»)",
                category = ToolCategory.TASKS,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "fulfilled":{"type":"boolean"},
                            "limit":{"type":"integer","minimum":1,"maximum":50,"default":10}
                            """.trimIndent(),
                    ),
            ),
            ToolDefinition(
                name = "phone_prepare_call",
                description = "Подготовить звонок (требует подтверждения пользователя)",
                category = ToolCategory.TELEPHONY,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "contact":{"type":"string","maxLength":120,"description":"Имя контакта/организации"},
                            "phone":{"type":"string","pattern":"^[+0-9()\\-\\s]{5,20}$"},
                            "number":{"type":"string","pattern":"^[+0-9()\\-\\s]{5,20}$","description":"Синоним phone"},
                            "goal":{"type":"string","minLength":1,"maxLength":300,"description":"Цель звонка"},
                            "at":{"type":"string","description":"ISO-8601 желаемое время или null"},
                            "maxDurationSec":{"type":"integer","minimum":15,"maximum":3600,"default":120}
                            """.trimIndent(),
                        requiredJson =
                            ",\"required\":[\"goal\"],\"anyOf\":[{\"required\":[\"contact\"]},{\"required\":[\"phone\"]},{\"required\":[\"number\"]}]",
                    ),
            ),
            ToolDefinition(
                name = "web_search",
                description = "Веб-поиск (запрещён в Air-Gap)",
                category = ToolCategory.WEB,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "query":{"type":"string","minLength":1,"maxLength":200},
                            "limit":{"type":"integer","minimum":1,"maximum":10,"default":5}
                            """.trimIndent(),
                        required = listOf("query"),
                    ),
            ),
            ToolDefinition(
                name = "companion_status",
                description = "Статус компаньона ESP32-S3: связь, батарея, устройство, прошивка",
                category = ToolCategory.COMPANION,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema = schema(properties = ""),
            ),
            ToolDefinition(
                name = "companion_ping",
                description = "Проверить связь с компаньоном ESP32-S3 (Potsy Cube / Zhengchen)",
                category = ToolCategory.COMPANION,
                permission = PermissionLevel.AUTO_READ,
                parametersJsonSchema = schema(properties = ""),
            ),
            ToolDefinition(
                name = "companion_notify",
                description = "Показать уведомление на экране компаньона",
                category = ToolCategory.COMPANION,
                permission = PermissionLevel.ASK,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "kind":{"enum":["sticker_alert","notification","screen","tts"]},
                            "title":{"type":"string","maxLength":80},
                            "text":{"type":"string","maxLength":200},
                            "screen":{"enum":["home","stickers","chat","settings","call","ambient"]}
                            """.trimIndent(),
                        required = listOf("kind"),
                    ),
            ),
            ToolDefinition(
                name = "artifact_create",
                description = "Создать артефакт (таблица, план, документ, HTML, Markdown, цитата)",
                category = ToolCategory.ARTIFACTS,
                permission = PermissionLevel.AUTO,
                parametersJsonSchema =
                    schema(
                        properties =
                            """
                            "type":{"enum":["COMPARISON_TABLE","PLAN","DOCUMENT","HTML","MARKDOWN","QUOTE_CARD"]},
                            "title":{"type":"string","minLength":1,"maxLength":120},
                            "subtitle":{"type":"string","maxLength":200},
                            "markdown":{"type":"string","minLength":1,"maxLength":20000}
                            """.trimIndent(),
                        required = listOf("type", "title", "markdown"),
                    ),
            ),
        )

    val byName: Map<String, ToolDefinition> = all.associateBy { it.name }
}
