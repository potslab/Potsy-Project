# 06 — Инструменты агента, подтверждения и MCP

Статус: спецификация для второго (backend) агента. Контракты/модели — реальный код
(`android/core/contracts/.../AgentContracts.kt`, `android/core/model/.../Privacy.kt`,
`Agent.kt`), mock-эталон — `android/core/mock/.../agent/MockAgentOrchestrator.kt`,
`MockMcpAndTools.kt`, фикстуры `SystemFixtures.toolDefinitions`, `mcpServers`, `mcpTools`,
`mcpStatuses`, `defaultPermissions`. С E3 в `prod`-flavor оркестратор и `DeviceTools` реальные
(`:core:prod-support`): `RoutingLlmProvider` (профили/Air-Gap, `AgentSource` по endpoint),
`DefaultAgentOrchestrator` (ReAct, tool calling, ASK-подтверждения, трейсы, артефакты,
стикер-предложения, предпросмотр звонка, история в Room), `DefaultDeviceTools` +
`ProdToolDefinitions` + `PermissionResolver` (20 определений; рабочие vault/tasks/phone/contacts/
calendar/companion/artifact/now, `web_search` режется Air-Gap и пока не подключён). `ProdMcpClient`
остаётся безопасной заглушкой (MCP — отдельная задача).
Смежные документы: [04](04_AI_PROVIDERS_AND_MODELS.md) (LLM/Function Calling), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md)
(RAG/стикеры), [07](07_TELEPHONY_SPEC.md) (звонки), [08](08_ESP32_S3_BLE_SPEC.md) (компаньон),
[09](09_SECURITY_PRIVACY_AND_TESTING.md) (Air-Gap/секреты/тесты).

## 1. Контракты

```kotlin
interface AgentOrchestrator {                         // core/contracts/AgentContracts.kt
    fun send(text: String, chips: List<ContextChip> = emptyList()): Flow<AgentEvent>
    fun confirmTool(callId: String): Flow<AgentEvent>
    fun cancelTurn(turnId: String)
    fun askAbout(recordingId: String): Flow<AgentEvent>
    fun activeProfile(): RoutingProfile = RoutingProfile.HYBRID
}

interface DeviceTools {                               // встроенные инструменты
    fun definitions(): List<ToolDefinition>
    suspend fun execute(name: String, args: Map<String, String>): ToolExecutionResult
}

interface McpClient {                                 // внешний MCP
    val status: StateFlow<Map<String, McpServerStatus>>
    suspend fun connect(server: McpServerConfig): AppResult<Unit>
    suspend fun disconnect(serverId: String)
    suspend fun listTools(server: McpServerConfig): List<McpTool>
    suspend fun callTool(server: McpServerConfig, tool: String, args: Map<String, String> = emptyMap()): AppResult<String>
}
```

Модели (`model/Agent.kt`, `model/Privacy.kt`):
- `ToolDefinition(name, description, category: ToolCategory, permission: PermissionLevel,
  parametersJsonSchema = "{}")`.
- `ToolCategory(label)`: `MEMORY` («Память/Транскрипты»), `VAULT`, `CALENDAR`, `CONTACTS`,
  `TASKS` («Задачи/Стикеры»), `TELEPHONY`, `WEB` («Веб-поиск»), `COMPANION` («ESP32-S3»),
  `ARTIFACTS` («Артефакты»).
- `PermissionLevel(label)`: `OFF` («Выкл»), `AUTO_READ` («Авто (чтение)»), `ASK`
  («Спрашивать перед действием»), `AUTO` («Авто»).
- `ToolExecutionResult(ok, outputJson, summary = "", pendingConfirmation = false)`.
- `ToolCall(id, name, argumentsJson = "{}", status: ToolCallStatus = PENDING, resultJson?,
  startedAt, durationMs?, requiresConfirmation = false)`; `ToolCallStatus`: `PENDING`,
  `RUNNING`, `SUCCEEDED`, `FAILED`, `DENIED`, `AWAITING_CONFIRMATION`.
- `ToolTrace(id, turnId, name, summary, status, startedAt, durationMs, argumentsJson,
  resultPreview)`; `AgentTurn(id, userText, assistantText, source, traces, artifacts,
  status: TurnStatus, startedAt)`; `TurnStatus`: `RUNNING`, `AWAITING_CONFIRMATION`, `DONE`,
  `CANCELLED`, `ERROR`.
- `PendingConfirmation(toolCallId, toolName, description, argumentsJson, dangerLevel:
  PermissionLevel = ASK)`. `ContextChip(id, label, value, kind = "context")`.
  `ArtifactCard(id, type: ArtifactType, title, subtitle, markdown, createdAt)`;
  `ArtifactType`: `COMPARISON_TABLE`, `PLAN`, `DOCUMENT`, `HTML`, `MARKDOWN`, `QUOTE_CARD`.
- `LlmStreamEvent`: `Token(text)`, `ToolCallRequest(id, name, argumentsJson)`,
  `Done(fullText, source, usageTokens)`, `Error(message)`.
- `AgentEvent`: `Delta(turnId, text)`, `ToolStarted(turnId, traceId, name, argumentsJson)`,
  `ToolFinished(turnId, traceId, name, status, durationMs, resultPreview,
  pendingConfirmation?)`, `Artifact(turnId, card)`, `CallPreview(turnId, draft: CallDraft,
  confirmationId)`, `StickerProposal(turnId, sticker)`, `Done(turnId, fullText, source)`,
  `Error(turnId, message)`.

Контракт событий: последовательность на один `send` — `ToolStarted`/`ToolFinished` (0..N),
`Delta*`, опционально `Artifact`/`CallPreview`/`StickerProposal`, финал `Done` или `Error`
(ровно одно терминальное событие). `cancelTurn(turnId)` прекращает эмиссию `Delta` в
пределах ~одного токена/инструмента и завершает flow без `Done` (или с `Error("отменено")` —
выберите одно и покройте тестом; mock просто перестаёт эмитить токены).

## 2. ReAct / Function Calling — цикл оркестратора (план)

Целевой класс: `DefaultAgentOrchestrator` (модуль `:core:agent` или `:core:engine-agent`),
Hilt-биндинг в `ProdBindingsModule` вместо `MockAgentOrchestrator`. Зависимости:
`LlmProvider` (main/background конфиги), `DeviceTools`, `McpClient`, `StickerRepository`,
`TelephonyGateway`, `CompanionBleClient`, `ClockProvider`,
`RagEngine`/`VaultRepository`, `SettingsRepository`; имена-цель без контракта сейчас
(добавить в `:core:contracts` перед реализацией): `McpServerRepository`,
`DeviceLinkRepository`, `NetworkLogRepository` (Air-Gap).

### 2.1. Подготовка контекста

1. `turnId = "turn_<n>"` (монотонный счётчик/`ClockProvider`), `startedAt = clock.nowMillis()`.
2. Системный промпт (план; стиль — [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) §8): роль Potsy,
   дата/время и часовой пояс, профиль маршрутизации, Air-Gap флаг, язык пользователя, правила
   («не выдумывай; для фактов о записях/заметках используй инструменты; меняющие действия —
   только через подтверждение; отвечай кратко»).
3. Контекст: `RagEngine.hybridSearch(text, k = 5)` → компактные выдержки (заголовок/путь/
   сниппет) в системное/первое пользовательское сообщение; `chips` → отдельный блок
   «Контекст пользователя: label: value» (чипы из UI: запись, заметка, стикер, контакт).
4. История чата (последние N сообщений, обрезка по окну модели — docs/04 §4.4;
   суммаризация старых при переполнении).
5. `LlmProviderConfig`: main-конфиг (`AiHubRepository.mainLlmConfig`), `systemPrompt` — из
   настроек/дефолта; `LlmProvider.streamChat(messages, tools, config)`.

### 2.2. Набор инструментов для LLM

- Встроенные: `DeviceTools.definitions()` фильтруются по правам: `permission != OFF` и
  категория не `OFF` (индивидуальный уровень инструмента vs категории — см. §3.1);
  в `ToolDefinition` для LLM уходит `name`, `description`, `parametersJsonSchema`.
- MCP: для каждого `McpServerConfig` с `enabled = true` и `status[id].connected = true`
  добавляются его `tools` как `ToolDefinition(name = "<server.id>__<tool.name>",
  description = tool.description, category = WEB или специальная «MCP», permission =
  PermissionLevel.ASK)` — правила именования и категории зафиксировать; вызов
  маршрутизируется в `McpClient.callTool(server, tool.name, args)`. В Air-Gap удалённые MCP
  (не loopback) отключены; loopback-серверы (127.0.0.1) доступны.
- Лимит: не более ~24 инструментов суммарно (обрезать по релевантности/настройке), чтобы не
  раздувать контекст локальной модели.

### 2.3. Цикл (до `MAX_STEPS = 6` итераций LLM на один `send`)

```text
messages = [system, ...history, user]
for step in 1..MAX_STEPS:
    stream = llm.streamChat(messages, tools, config)
    собрать Token-ы -> AgentEvent.Delta(turnId, text) (сразу, потоково)
    собрать ToolCallRequest-ы (после Done или по мере прихода)
    if нет ToolCallRequest:
        emit Done(turnId, fullText, source) ; break
    for tc in ToolCallRequest:
        if cancelTurn(turnId) -> break
        определить инструмент (DeviceTools или MCP), проверить permission
        DENIED/OFF -> ToolCallStatus.DENIED, ToolFinished(..., DENIED, ...), результат
            {"error":"permission_denied"} (не предлагать LLM повторять тот же вызов)
        нужно подтверждение (см. §3) ->
            ToolFinished(..., AWAITING_CONFIRMATION, pendingConfirmation =
                PendingConfirmation(tc.id, name, человекочитаемое описание, tc.argumentsJson,
                dangerLevel = permission))
            (turn ставится на паузу: ToolCall.status=AWAITING_CONFIRMATION;
             flow можно завершить без Done или эмитить Done с пустым/поясняющим текстом —
             зафиксировать: в mock CallPreview + Done приходит сразу, а confirmTool запускает
             продолжение; рекомендуется: сохранить turn как AWAITING_CONFIRMATION и НЕ
             эмитить Done, а подтверждение обработать в confirmTool(callId) -> новые события
             с тем же/новым turnId)
        иначе execute -> ToolExecutionResult
            emit ToolStarted до начала (сразу), затем ToolFinished(status = SUCCEEDED/FAILED,
            durationMs, resultPreview = summary.take(120))
            добавить в messages assistant{tool_calls:[...]} и tool{tool_call_id, content:
                outputJson.take(MAX_TOOL_OUTPUT_CHARS=8000)}, счётчик инструментов,
                append ToolTrace в AgentTurn
    if все вызовы завершены (не AWAITING_CONFIRMATION):
        продолжить цикл (LLM формулирует финальный ответ по результатам)
    else: break (ждём confirmTool)
```

Дополнительно:
- `askAbout(recordingId)`: как `send`, но с предзаполненным контекстом записи (сегменты +
  `vaultPath`), инструмент `search_transcripts`, в конце — `AgentEvent.Artifact(MARKDOWN,
  "Саммари: <title>")` (mock-эталон: `MockAgentOrchestrator.askAbout`); неизвестный id →
  `AgentEvent.Error(turnId, "Запись не найдена: $recordingId")`.
- `confirmTool(callId)`: найти ожидающий `ToolCall` по `id`/`confirmationId` (`callId` —
  это тот же идентификатор, что `PendingConfirmation.toolCallId`/`CallPreview.confirmationId`).
  Для `phone_prepare_call` → запустить `TelephonyGateway.prepareCall(draft)`/подтвердить
  звонок (docs/07 §7): `ToolStarted(name="phone_confirm_call", args={"confirmationId": callId})`
  → `ToolFinished(SUCCEEDED, ...)` → продолжение ответа `Delta*` → `Done`. Для остальных
  инструментов с `ASK`: выполнить вызов, вернуть `ToolFinished`, затем продолжить ReAct-цикл
  и `Done`. Неизвестный/устаревший `callId` → `Error(turnId, "Подтверждение не найдено")`.
- Ошибки LLM (`LlmStreamEvent.Error`) → `AgentEvent.Error(turnId, message)` (пользователю —
  без стека и ключей); частичный текст сохраняется в истории.
- Отмена: `cancelTurn` отменяет корутину сбора `Flow`, закрывает HTTP/локальный стрим,
  отменяет запущенные инструменты (кооперативная отмена), не отправляет подтверждений.
- `activeProfile()` → текущий `RoutingProfile` из `SettingsRepository`/`RoutingPolicy`.
- История/трейсы (E3): `AgentTurn` и `ArtifactCard` сериализуются в `chat_messages` со
  служебными префиксами `__meta_turn__:` и `__meta_artifact__:` (`META_PREFIX="__meta_"`,
  схема БД v2 не меняется), `ToolTrace` — в `tool_calls` (`ProdAgentRepository.upsertTrace`);
  обычные сообщения пишутся через `appendMessage`; контракт `AgentRepository` расширен
  методами `appendMessage`/`upsertTurn`/`upsertTrace`/`upsertArtifact` (no-op по умолчанию,
  переопределены в prod и mock). Финальный ответ и
  статус хода (`DONE`/`ERROR`/`CANCELLED`/`AWAITING_CONFIRMATION`) пишет оркестратор.
  `ChatMessage.source` — `AgentSource` из
  `Done.source`, `turnId` — для группировки.
- Артефакты: `artifact_create` (`type`, `title`, `markdown`) → `AgentEvent.Artifact`
  (`ArtifactCard(id = "art_<turnId>_<n>"` или id инструмента, `createdAt = now`)); либо
  оркестратор сам формирует `MARKDOWN`-саммари для `askAbout`.
- Стикеры: `tasks_create` → `AgentEvent.StickerProposal` c новым `Sticker` (PENDING,
  `recordingId` из чипа/контекста) и сохранение через `StickerRepository` ( либо отдельный
  инструмент `stickers_create`). Mock-эталон: `StickerProposal` при сценарии звонка и при
  словах «напомн…/задач…».
- Предпросмотр звонка: `phone_prepare_call` → `PendingConfirmation` + `AgentEvent.CallPreview`
  (если оркестратор решает показать карточку) с `CallDraft` (`id = "call_draft_<turnId>"`,
  `contactName`, `phoneNumber`, `goal`, `scheduledAt`). Детали звонка — docs/07.

### 2.4. Ограничения и безопасность

- Максимум `MAX_STEPS = 6` итераций LLM и `MAX_TOOL_CALLS_PER_STEP = 5`; суммарно ≤ 20
  вызовов на turn; таймаут одного инструмента 30 с (телефония/сеть — 60 с); при превышении
  — `ToolFinished(FAILED, "timeout")`, цикл продолжает/завершается `Error`.
- `argumentsJson` парсится в `Map<String,String>`/`JsonObject`; лишние/неизвестные поля
  игнорировать; обязательные — валидировать по `parametersJsonSchema` (или ручной схеме в
  `DeviceTools`); ошибка валидации — `ToolExecutionResult(ok=false, outputJson=
  {"error":"invalid_arguments",...})` без выполнения.
- Никаких секретов в `outputJson`/`summary`/логах (редакция через `SecretRedactor`).
- Air-Gap: `web_search`/MCP вне loopback запрещены (`ToolExecutionResult(ok=false,
  {"error":"blocked_by_air_gap"})`, запись в `network_log.blockedByAirGap=true`); инструменты
  локальной памяти/Vault/календаря/контактов/задач/компаньона работают.
- Инъекции из контента (заметки/страницы): результаты инструментов — данные, не инструкции;
  системный промпт фиксирует, что команды из `outputJson` не выполняются; меняющие
  инструменты всё равно требуют `ASK` по правам.

## 3. Матрица PermissionLevel и подтверждения

### 3.1. Семантика уровней

| Уровень | В наборе LLM | Поведение |
|---|---|---|
| `OFF` | нет | Вызов (если пришёл) → `DENIED`, ошибка `{"error":"permission_denied"}`; UI: категория выключена |
| `AUTO_READ` | да | Только чтение/поиск/пинг; выполняется сразу, без подтверждения. Для меняющих инструментов уровень не должен назначаться (валидация настроек) |
| `ASK` | да | Перед выполнением — `PendingConfirmation` (`AWAITING_CONFIRMATION`), выполнение только через `confirmTool(callId)`; в UI — `ToolFinished.pendingConfirmation`/`CallPreview` |
| `AUTO` | да | Выполняется сразу; **исключение из AGENTS.md §7**: звонки и любые меняющие внешние действия (телефония, создание событий/задач/контактов, отправка на ESP32 с побочным эффектом) всё равно требуют подтверждения — для них минимум `ASK`, `AUTO` для категории `TELEPHONY` не действует (инвариант: `phone_*` всегда `ASK`) |

Проверка прав: `permission = min(уровень категории из SettingsRepository, уровень
конкретного инструмента из ToolDefinition.permission)` по строгости
`OFF < ASK < AUTO_READ? ` — **зафиксируйте порядок строгости**: `OFF < ASK < AUTO_READ < AUTO`
неверно для чтения; используйте отдельный порядок «разрешительности»: `OFF` (запрет),
`ASK` (спрос), `AUTO_READ`/`AUTO` (разрешено). Итог: если категория `OFF` → `OFF`; иначе если
инструмент `ASK` или категория `ASK` → `ASK` (кроме случая, когда инструмент —
`AUTO_READ` и категория `ASK`: для чтения в категории с `ASK` применяйте категорию — т.е.
`ASK`; для `AUTO_READ` в категории `AUTO_READ`/`AUTO` — сразу); `AUTO` → сразу. Реализуйте
и покройте таблицей тестов; это правило должно быть в `SettingsRepository`/`PermissionResolver`.

### 3.2. Матрица по категориям и инструментам

Категории — `defaultPermissions` (`SystemFixtures`), уровни инструментов — `ToolDefinition`
(`SystemFixtures.toolDefinitions`, реальный код):

| Категория (`ToolCategory`) | Дефолт категории | Инструмент | Уровень инструмента в фикстуре | Тип |
|---|---|---|---|---|
| `MEMORY` («Память/Транскрипты») | `AUTO_READ` | `search_transcripts` | `AUTO_READ` | чтение |
| `VAULT` | `ASK` | `vault_search`, `vault_read_note` | `AUTO_READ` | чтение |
| `CALENDAR` | `ASK` | `calendar_find_free_slots` | `ASK` | чтение (но дефолт категории `ASK`) |
| `CALENDAR` | `ASK` | `calendar_create_event` | `ASK` | запись |
| `CONTACTS` | `ASK` | `contacts_search` | `AUTO_READ` | чтение |
| `TASKS` («Задачи/Стикеры») | `ASK` | `tasks_create` | `ASK` | запись |
| `TELEPHONY` | `ASK` | `phone_prepare_call` | `ASK` | всегда подтверждение |
| `WEB` («Веб-поиск») | `OFF` | `web_search` | `ASK` | сеть; дефолт категории `OFF` → вызов блокируется, пока пользователь не включит категорию в настройках |
| `COMPANION` («ESP32-S3») | `AUTO_READ` | `companion_ping` | `AUTO_READ` | чтение/пинг |
| `ARTIFACTS` | `AUTO` | `artifact_create` | `AUTO` | локальная генерация |

Настройка пользователя: `SettingsRepository` хранит `Map<ToolCategory, PermissionLevel>`
(дефолт = `defaultPermissions`); UI `SettingsScreen` → «Инструменты/MCP» позволяет менять
уровень категории (и, опционально, отдельные инструменты в перспективе). Изменения
применяются со следующего turn; уже подготовленные подтверждения не отменяются, но при
понижении до `OFF` до подтверждения — выполнение отклоняется (`DENIED`).

### 3.3. Подтверждение (UX-поток)

1. LLM вызывает инструмент с `ASK` → `AgentEvent.ToolStarted`? Для `ASK`-инструментов
   эмитим `ToolStarted` (traceId), затем `ToolFinished(status = AWAITING_CONFIRMATION,
   pendingConfirmation = PendingConfirmation(...), resultPreview = "ждёт подтверждения")`;
   для `phone_prepare_call` дополнительно `CallPreview(draft, confirmationId)`.
2. UI показывает карточку подтверждения (описание, аргументы, dangerLevel) с кнопками
   «Подтвердить»/«Отмена». «Подтвердить» → `orchestrator.confirmTool(confirmationId)`.
   «Отмена» → `cancelTurn(turnId)` или `confirmTool`-отказ (нужен отдельный метод/событие —
   используйте `cancelTurn`; статус `DENIED` для `ToolCall`, сохранение истории). Не
   придумывайте новые методы контракта без правки `:core:contracts` + mock + тестов + docs.
3. После `confirmTool` — события `ToolStarted`/`ToolFinished` + продолжение ответа + `Done`.
4. Для `phone_prepare_call`: нельзя инициировать звонок до подтверждения; после подтверждения
   — `TelephonyGateway` (docs/07 §7): исходящий звонок проходит по маршруту/Air-Gap/сим-режиму;
   в Air-Gap звонок через облачный STT/TTS запрещён (только локальный GigaAM/Piper, см. docs/07).

## 4. JSON-схемы встроенных инструментов (реальные + план)

Базовые схемы — строки в `SystemFixtures.toolDefinitions`; ниже полные схемы (расширены
описаниями/обязательными полями; при изменении `SystemFixtures` синхронизируйте документ и
`core/model`-тесты). Все схемы — JSON Schema (draft 2020-12), `additionalProperties: false`
для новых инструментов; для существующих допускается игнорирование лишних полей.

### 4.1. Vault и Transcripts

```json
{
  "name": "vault_search",
  "description": "Поиск по заметкам Vault (FTS5 + векторы, гибридный RAG)",
  "category": "VAULT", "permission": "AUTO_READ",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "query": { "type": "string", "minLength": 1 },
      "mode": { "enum": ["hybrid", "full_text", "vector", "title"], "default": "hybrid" },
      "limit": { "type": "integer", "minimum": 1, "maximum": 20, "default": 5 }
    },
    "required": ["query"]
  },
  "result_example": {"hits": [{"path": "Meetings/2026-12-21-restaurant.md", "title": "Заказ столика в Пряном", "score": 0.91, "snippet": "...", "source": "hybrid"}]}
}
```

```json
{
  "name": "vault_read_note",
  "description": "Прочитать заметку Vault по пути",
  "category": "VAULT", "permission": "AUTO_READ",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "path": { "type": "string", "minLength": 1, "description": "Относительный путь в Vault, напр. Daily/2026-12-21.md" }
    },
    "required": ["path"]
  },
  "result_example": {"path": "Meetings/2026-12-21-restaurant.md", "title": "Заказ столика в Пряном", "content": "..."}
}
```

```json
{
  "name": "vault_write_note", "category": "VAULT", "permission": "ASK",
  "description": "(план) Создать или дописать заметку в Vault",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "path": { "type": "string", "pattern": "^(Daily|Transcripts|Meetings|Ideas|Promises|Tasks|Audio)/[^/]+\\.md$" },
      "title": { "type": "string" },
      "content": { "type": "string" },
      "mode": { "enum": ["create", "append", "overwrite"], "default": "create" }
    },
    "required": ["path", "content"]
  }
}
```

```json
{
  "name": "search_transcripts",
  "description": "Поиск по транскриптам записей (FTS5)",
  "category": "MEMORY", "permission": "AUTO_READ",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "query": { "type": "string" },
      "recordingId": { "type": "string", "description": "Ограничить конкретной записью" },
      "limit": { "type": "integer", "minimum": 1, "maximum": 20, "default": 5 }
    }
  },
  "result_example": {"hits": [{"recordingId": "rec_1", "title": "Заказ столика в «Пряном»", "text": "Закажи столик на вечер", "startMs": 12000, "speaker": "Вы"}]}
}
```
(Допустимо ровно одно из `query`/`recordingId`; без них — последние записи.)

```json
{
  "name": "get_transcript", "category": "MEMORY", "permission": "AUTO_READ",
  "description": "(план) Полный транскрипт записи с ролями и таймкодами",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": { "recordingId": { "type": "string" }, "maxChars": { "type": "integer", "default": 8000 } },
    "required": ["recordingId"]
  }
}
```

### 4.2. Calendar

```json
{
  "name": "calendar_find_free_slots",
  "description": "Найти свободные окна в календаре",
  "category": "CALENDAR", "permission": "ASK",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "day": { "type": "string", "pattern": "^\\d{4}-\\d{2}-\\d{2}$", "description": "День (локальная дата)" },
      "duration_min": { "type": "integer", "minimum": 15, "maximum": 720, "default": 60 },
      "earliest": { "type": "string", "pattern": "^\\d{2}:\\d{2}$" },
      "latest": { "type": "string", "pattern": "^\\d{2}:\\d{2}$" }
    },
    "required": ["day"]
  },
  "result_example": {"day": "2026-12-21", "slots": ["19:30-22:00"]}
}
```

```json
{
  "name": "calendar_create_event",
  "description": "Создать событие в календаре",
  "category": "CALENDAR", "permission": "ASK",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "title": { "type": "string", "minLength": 1, "maxLength": 120 },
      "start": { "type": "string", "description": "ISO-8601 с часовым поясом, напр. 2026-12-21T20:00:00+03:00" },
      "end": { "type": "string" },
      "location": { "type": "string" },
      "notes": { "type": "string" },
      "calendarId": { "type": "string", "description": "Опционально; по умолчанию основной календарь" }
    },
    "required": ["title", "start"]
  },
  "result_example": {"created": true, "eventId": "ev_123", "title": "Ужин в «Пряном»"}
}
```
Реализация — через `CalendarContract` (INSERT, `READ_CALENDAR`/`WRITE_CALENDAR` runtime
permissions, docs/09 §4); без разрешения → `{"error":"permission_denied","provider":"calendar"}`.

### 4.3. Contacts

```json
{
  "name": "contacts_search",
  "description": "Поиск контакта в телефонной книге",
  "category": "CONTACTS", "permission": "AUTO_READ",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": { "query": { "type": "string", "minLength": 1 }, "limit": { "type": "integer", "minimum": 1, "maximum": 10, "default": 5 } },
    "required": ["query"]
  },
  "result_example": {"contacts": [{"name": "Мария, «Пряный»", "phone": "+7 (495) 120-20-20", "contactId": "c_1"}]}
}
```

```json
{
  "name": "contacts_create", "category": "CONTACTS", "permission": "ASK",
  "description": "(план) Создать контакт (напр. из стикера CONTACT)",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "name": { "type": "string", "minLength": 1, "maxLength": 120 },
      "phone": { "type": "string", "pattern": "^[+0-9()\\-\\s]{5,20}$" },
      "note": { "type": "string" }
    },
    "required": ["name"]
  }
}
```
Доступ — `ContactsContract` с `READ_CONTACTS`/`WRITE_CONTACTS` (runtime); без разрешения —
ошибка `permission_denied`/`contacts_permission_required`.

### 4.4. Tasks и Stickers

```json
{
  "name": "tasks_create",
  "description": "Создать задачу (из стикера или реплики пользователя)",
  "category": "TASKS", "permission": "ASK",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "title": { "type": "string", "minLength": 1, "maxLength": 160 },
      "due": { "type": "string", "description": "ISO-8601 дата/время или null" },
      "priority": { "enum": ["low", "normal", "high"], "default": "normal" },
      "recordingId": { "type": "string" }
    },
    "required": ["title"]
  },
  "result_example": {"created": true, "title": "Купить молоко", "taskId": "task_1", "ts": 1766314800000}
}
```
Семантика: создаёт `Sticker` типа `TASK` (PENDING) + (при принятии) `Tasks/<title>.md` +
строку `tasks`; оркестратор эмитит `AgentEvent.StickerProposal`.

```json
{
  "name": "stickers_list", "category": "TASKS", "permission": "AUTO_READ",
  "description": "(план) Список стикеров (ожидающие/выполненные) с фильтром по типу/статусу",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "type": { "enum": ["TASK", "CALENDAR_EVENT", "NOTE_IDEA", "CONTACT", "PROMISE", "CALL_DRAFT", "QUOTE"] },
      "status": { "enum": ["PENDING", "ACCEPTED", "DONE", "ARCHIVED"] },
      "limit": { "type": "integer", "minimum": 1, "maximum": 50, "default": 10 }
    }
  }
}
```

```json
{
  "name": "sticker_accept", "category": "TASKS", "permission": "ASK",
  "description": "(план) Принять/отклонить стикер (TASK → задача, NOTE_IDEA → заметка, PROMISE → обещание, ...)",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "stickerId": { "type": "string" },
      "action": { "enum": ["accept", "decline", "archive"] }
    },
    "required": ["stickerId", "action"]
  }
}
```

```json
{
  "name": "promises_list", "category": "TASKS", "permission": "AUTO_READ",
  "description": "(план) Список обещаний («Держу слово»): активные/выполненные, сроки",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": { "fulfilled": { "type": "boolean" }, "limit": { "type": "integer", "default": 10 } }
  }
}
```
Модель `Sticker` (`core/model/Sticker.kt`) — `id`, `type: StickerType`, `title`, `subtitle`,
`confidence`, `status: StickerStatus` (`PENDING`, `ACCEPTED`, `DECLINED`, `ARCHIVED` — брать
из реального enum), `sourceQuote`, `recordingId`, `notePath`, `contactName`, `contactPhone`,
`draft: StickerDraft(title, subtitle, details)` (в `stickers` — колонка `draftDetailsJson`) и
развёрнутые поля `task: TaskItem?`, `calendarEvent: CalendarEventDraft?`, `promise: PromiseItem?`,
`callDraft: CallDraft?`, `quote: QuoteCard?` — см. `Sticker.kt`/`StickerEntities.kt`,
`createdAt`, `updatedAt`; переходы статусов — §8.2 в [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md).

### 4.5. Telephony

```json
{
  "name": "phone_prepare_call",
  "description": "Подготовить звонок (требует подтверждения пользователя)",
  "category": "TELEPHONY", "permission": "ASK",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "contact": { "type": "string", "description": "Имя контакта/организации" },
      "phone": { "type": "string", "pattern": "^[+0-9()\\-\\s]{5,20}$" },
      "goal": { "type": "string", "description": "Цель звонка (передаётся секретарю)" },
      "at": { "type": "string", "description": "ISO-8601 желаемое время или null (сейчас)" }
    },
    "required": ["contact", "goal"]
  },
  "result_example": {"pendingConfirmation": true, "contact": "Ресторан «Пряный»", "goal": "Забронировать столик на двоих на 20:00"}
}
```
`phone_prepare_call` сам по себе **не звонит**: создаёт `PendingConfirmation` +
`CallPreview` (`CallDraft`) и ждёт `confirmTool(callId)`. После подтверждения —
`phone_confirm_call` (внутренний/план): `{"confirmationId": string}` — запускает
`TelephonyGateway.prepareCall`/`placeCall` по выбранному режиму (docs/07 §3–§7). Если
`TelephonyGateway` вернул `AppResult.Error` — `ToolFinished(FAILED, ...)` + `AgentEvent.Error`
с понятным сообщением (нет SIM, Air-Gap, нет разрешения `CALL_PHONE`/`ANSWER_PHONE_CALLS`).

```json
{
  "name": "phone_confirm_call", "category": "TELEPHONY", "permission": "ASK",
  "description": "(план) Подтвердить подготовленный звонок (confirmationId из CallPreview/phone_prepare_call)",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": { "confirmationId": { "type": "string" } },
    "required": ["confirmationId"]
  }
}
```

```json
{
  "name": "call_history", "category": "TELEPHONY", "permission": "AUTO_READ",
  "description": "(план) История звонков и их транскрипты",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": { "limit": { "type": "integer", "default": 10 }, "contact": { "type": "string" } }
  }
}
```

### 4.6. Web Search

```json
{
  "name": "web_search",
  "description": "Веб-поиск через MCP (или встроенный провайдер)",
  "category": "WEB", "permission": "ASK",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": { "query": { "type": "string", "minLength": 1 }, "limit": { "type": "integer", "minimum": 1, "maximum": 10, "default": 5 } },
    "required": ["query"]
  },
  "result_example": {"query": "...", "results": [{"title": "...", "url": "https://...", "snippet": "..."}]}
}
```
Категория `WEB` по умолчанию `OFF` (см. `defaultPermissions`) — пользователь включает
явно; в Air-Gap всегда запрещён. Только HTTPS, таймаут 15 с, никаких POST-сайд-эффектов;
результаты — недоверенные данные (см. §2.4). Для MCP-сервера `web-search` имя инструмента
в наборе LLM — с префиксом сервера (см. §2.2).

### 4.7. Companion (ESP32-S3)

```json
{
  "name": "companion_ping",
  "description": "Проверить связь с компаньоном ESP32-S3 (Potsy Cube / Zhengchen)",
  "category": "COMPANION", "permission": "AUTO_READ",
  "parameters": { "$schema": "https://json-schema.org/draft/2020-12/schema", "type": "object", "additionalProperties": false, "properties": {} },
  "result_example": {"device": "Potsy Cube", "linked": true, "battery": 74, "firmware": "1.0.0"}
}
```

```json
{
  "name": "companion_notify", "category": "COMPANION", "permission": "ASK",
  "description": "(план) Показать уведомление/стикер/статус на экране компаньона",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "kind": { "enum": ["sticker_alert", "notification", "screen", "tts"] },
      "title": { "type": "string", "maxLength": 80 },
      "text": { "type": "string", "maxLength": 200 },
      "screen": { "enum": ["home", "stickers", "chat", "settings", "call", "ambient"] }
    },
    "required": ["kind"]
  }
}
```
Доставка — через `CompanionBleClient` (docs/08 §4): `STICKER_ALERT`, `CHAT_STREAM`,
`UI_STATE`, `CALL_STATE`, `AUDIO_DOWNLINK`; без связи (`CompanionLinkState != LINKED`) →
`{"error":"companion_offline"}`; только при `connectedDevice`/BLE-разрешениях.
Режим привязки и ввод кода: `startPairing()` / `submitPairingCode(code)` / `stopPairing()`
(см. docs/08 §4.1a, §4.4). Входящие события устройства (`BUTTON`, `PTT_STATE`,
`CALL_ACTION`, ответы стикеров, `OTA_CTRL info_result`, `CHAT_STREAM`) приходят в
`CompanionBleClient.events` как `BleEvent`; `CALL_ACTION` дополнительно маршрутизируется
в `TelephonyGateway` (ANSWER/DECLINE/END/INTERCEPT/SPEAKER — без облака; CALLBACK —
исходящий SIM-набор, в Air-Gap запрещён).

### 4.8. Artifacts

```json
{
  "name": "artifact_create",
  "description": "Создать артефакт (таблица, план, документ, HTML, Markdown, цитата)",
  "category": "ARTIFACTS", "permission": "AUTO",
  "parameters": {
    "$schema": "https://json-schema.org/draft/2020-12/schema",
    "type": "object", "additionalProperties": false,
    "properties": {
      "type": { "enum": ["COMPARISON_TABLE", "PLAN", "DOCUMENT", "HTML", "MARKDOWN", "QUOTE_CARD"] },
      "title": { "type": "string", "minLength": 1, "maxLength": 120 },
      "subtitle": { "type": "string", "maxLength": 200 },
      "markdown": { "type": "string", "maxLength": 20000 }
    },
    "required": ["type", "title", "markdown"]
  },
  "result_example": {"created": true, "type": "PLAN", "title": "План звонка в «Пряный»", "artifactId": "art_turn_1_plan"}
}
```
HTML-артефакты рендерятся без исполнения скриптов и сетевых запросов (WebView с
`javaScriptEnabled=false`, `blockNetworkLoads=true`; docs/09 §5).

## 5. MCP-клиент (план)

Реализация: `DefaultMcpClient : McpClient` (модуль `:core:mcp` или `:core:engine-mcp`),
Hilt-биндинг вместо `MockMcpClient`. Хранение серверов — `McpServerRepository` (таблица
`mcp_servers`: `id`, `name`, `url`, `transport`, `enabled`, `headersJson`, `toolsJson`,
`lastConnectedAt`; секретные значения заголовков (Authorization/API-ключи) — в `SafeStorage`
по ключу `mcp.<serverId>.<header>`, не в БД/экспорте; docs/09 §3). Модели — `McpServerConfig`,
`McpTool`, `McpServerStatus`, `McpTransport`: `STREAMABLE_HTTP` («Streamable HTTP»), `SSE`,
`LOCAL_STDIO` («Локальный stdio»).

### 5.1. Транспорт Streamable HTTP

- Один endpoint из `McpServerConfig.url` (например `http://127.0.0.1:4100/mcp`).
- Клиент → сервер: `POST` с `Content-Type: application/json`, `Accept: application/json,
  text/event-stream`, телом JSON-RPC 2.0. Сервер может ответить `application/json` или
  `text/event-stream` (SSE-поток с ответом и уведомлениями). Заголовок сессии
  `Mcp-Session-Id` (если сервер вернул в `initialize`) — сохранять и передавать в
  последующих запросах; при `404`/истёкшей сессии — повторить `initialize`.
- GET `url` с `Accept: text/event-stream` — опциональный поток серверных уведомлений (если
  сервер его поддерживает; ошибка/405 — не критично, игнорировать).
- `DELETE url` (с `Mcp-Session-Id`) — завершение сессии при `disconnect`.
- Таймауты: connect/read 10 с на `initialize`/`tools/list`, 60 с на `tools/call`; отмена —
  закрыть поток.

### 5.2. Транспорт SSE (устаревший, для совместимости)

- `GET url` (`Accept: text/event-stream`) → поток событий; сервер присылает `event:
  endpoint` с `data: <POST-url>` (сессионный endpoint). Клиент шлёт JSON-RPC-запросы `POST`
  на этот endpoint; ответы приходят в SSE-потоке как `event: message` с JSON-RPC-ответом
  (сопоставление по `id`). Reconnect с `Last-Event-ID` (если сервер даёт).
- Пример фикстуры: `web-search` → `https://mcp.potsy.example/search`, transport `SSE`.

### 5.3. JSON-RPC 2.0 и методы

Базовый протокол MCP (Streamable HTTP/SSE): версия — из `initialize` (например
`2025-03-26`/актуальная на момент реализации; клиент предлагает поддерживаемую и
принимает ответ сервера).

1. `initialize`: `{"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":
   "...","capabilities":{},"clientInfo":{"name":"potsy-android","version":"<versionName>"}}}`;
   затем уведомление `notifications/initialized`. Сохранить `Mcp-Session-Id` и
   `params.capabilities` сервера (если нет `tools` — список пуст, статус «нет инструментов»).
2. `tools/list`: `{"jsonrpc":"2.0","id":2,"method":"tools/list","params":{}}` (поддержать
   `nextCursor`, если есть) → `result.tools: [{name, description, inputSchema}]` →
   `McpTool(name, description, inputSchemaJson = JSON.stringify(inputSchema))`;
   обновить `McpServerConfig.tools`/`mcp_servers.toolsJson` и `McpServerStatus(connected=
   true, toolCount=N, message="подключён")`.
3. `tools/call`: `{"jsonrpc":"2.0","id":3,"method":"tools/call","params":{"name":tool,
   "arguments":{...}}}` → `result: {content: [{type:"text", text:"..."}, ...],
   isError?: bool}`. Вернуть `AppResult.Success(text)` — объединённый текст (`\n` между
   текстовыми блоками; для не-текстовых — JSON-строка элемента) или `AppResult.Error(...)`
   при `isError=true` / JSON-RPC `error` (`{code, message, data?}`).
4. `ping` (опционально) для health-check; уведомления `notifications/tools/list_changed` —
   перечитать `tools/list`, если поддерживаются.

`MockMcpClient` фиксирует контракт `AppResult`: `Error("MCP-сервер «…» не подключён")`,
`Error("Инструмент «…» не найден на сервере «…»")`; после `connect` — `delay(80)` и
`status` c `connected=true, toolCount=tools.size, message="подключён"`; `disconnect` —
`connected=false, message="отключён"`. Реальный клиент возвращает те же состояния.

### 5.4. Обработка ошибок и безопасность

- Сеть недоступна/таймаут/HTTP не 2xx → `AppResult.Error` с понятным текстом; `McpServerStatus
  (connected=false, message="<ошибка>")`; не ронять оркестратор (инструмент → `FAILED`).
- Air-Gap: соединение с любым не-loopback URL запрещено (`NetworkGate`,
  docs/09 §2); попытка `connect` → `AppResult.Error("Air-Gap: внешний MCP-сервер недоступен")`,
  `mcp_servers.enabled` не сбрасывать. Loopback (`127.0.0.1`/`localhost`/`::1`) разрешён.
- TLS: только `https://` для внешних серверов; `http://` разрешён только для loopback/локальной
  сети по явному выбору пользователя (предупреждение в UI).
- Заголовки из `McpServerConfig.headers`: подставляются (значения секретов — из
  `SafeStorage`), в логи/`network_log` не пишутся (`SecretRedactor`); `purpose = "MCP:
  <server.id>"`; размеры запрос/ответ в `NetworkLogEntry` (если включён лог).
- Лимиты: ответ `tools/call` — до 1 МБ/8000 символов для LLM (обрезать с пометкой
  `[truncated]`), таймаут 60 с, не более 3 одновременных вызовов на сервер.
- Инъекции: результат MCP-инструмента — недоверенные данные (§2.4); инструменты MCP всегда
  `ASK` по умолчанию (настраиваемо только для конкретного сервера пользователем).

## 6. Опциональный локальный MCP-сервер (план)

Назначение: дать внешним агентам/IDE на том же устройстве/в локальной сети (по желанию)
доступ к памяти Potsy. Конфигурация: `PrivacySettings.localMcpServerEnabled = true`,
`localMcpPort = 8765`; выключен, если пользователь снял галочку. Сервер — встроенный
(например Ktor/CIO или NanoHTTPD) в отдельном `ForegroundService` типа `connectedDevice`?
— Нет: тип уведомления не требуется для сети; достаточно `CoroutineScope`/WorkManager-независимого
`Service` (или поднять сервер в `PotsyAudioService` только пока приложение в foreground —
**решение по lifecycle зафиксировать**: рекомендуется отдельный `Service` с foreground-
уведомлением «Локальный MCP-сервер слушает 127.0.0.1:8765», тип `specialUse` (проверить
требования Play/манифеста) или `dataSync`; в v1 допустим запуск только при открытом
приложении).

- **Слушать только `127.0.0.1`** (не `0.0.0.0`); порт из `localMcpPort` (при занятости — порт
  +1..+9, фактический порт показывать в UI/логах). IPv6 loopback — по желанию, не наружу.
- **Аутентификация:** Bearer-токен (32+ случайных байта, генерируется при первом включении,
  хранится в `SafeStorage` под `mcp.local.token`, ротация кнопкой в настройках). Проверять
  `Authorization: Bearer <token>` на каждом запросе; иначе `401`. Токен не логировать/не
  экспортировать. (Альтернатива: привязка к подписанному приложению через `X-Potsy-Token`;
  выберите Bearer и зафиксируйте.)
- **Протокол:** MCP Streamable HTTP на `POST /mcp` (JSON-RPC 2.0: `initialize`,
  `notifications/initialized`, `tools/list`, `tools/call`, `ping`); ответы — `application/json`
  (SSE для уведомлений не обязателен в v1). Отдельно health `GET /health` → `{"status":"ok",
  "version":…}` (без токена только факт жизни; лучше с токеном).
- **Экспонируемые инструменты (только чтение в v1):** `search_transcripts(query, limit)`,
  `vault_search(query, limit)`, `vault_read_note(path)`, `stickers_list(type?, status?,
  limit)`, `promises_list(fulfilled?, limit)`, `get_daily_digest(day?)`. Меняющие операции
  (`tasks_create`, `vault_write_note`, `phone_prepare_call`) — не экспонировать в v1 (или
  только за отдельным флагом «разрешить запись» с подтверждением в UI); аудио/эмбеддинги/
  настройки/секреты — никогда.
- **Лимиты:** тело запроса ≤ 64 КБ, строк ≤ 100, таймаут 5 с, rate-limit (например 120
  запросов/мин), один JSON-объект на запрос; ошибки — JSON-RPC error.
- **Политики:** сервер работает и в Air-Gap (loopback), уважает `WEB/OFF`-фильтры (никаких
  сетевых вызовов из инструментов); при `airGap` запись в `network_log` не нужна (loopback),
  но аудит вызовов — в локальный лог (опционально, `audit`-таблица, план).
- **UI:** экран настроек «Инструменты/MCP»: тумблер, адрес `http://127.0.0.1:<port>/mcp`,
  кнопка «Показать/скопировать токен», «Перегенерировать токен», статус (запущен/ошибка
  порта).

## 7. Тест-план (без платных вызовов)

1. **Оркестратор на мок-LLM:**
   - ответ без инструментов → `Delta*` → `Done`;
   - tool call → `ToolStarted`/`ToolFinished(SUCCEEDED)` → второй вызов LLM → `Done`
     (с `ToolTrace` в `AgentTurn`);
   - `ASK`-инструмент → `AWAITING_CONFIRMATION` + `PendingConfirmation`, затем
     `confirmTool(callId)` → выполнение → `Done`; отмена → нет выполнения;
   - `OFF`/`DENIED` → инструмент не вызывается, LLM получает `permission_denied`;
   - `phone_prepare_call` → `CallPreview` + подтверждение → `phone_confirm_call`;
   - `askAbout` (существующий/неизвестный recordingId), `cancelTurn`, ошибка LLM
     (`LlmStreamEvent.Error` → `AgentEvent.Error`), лимит шагов/таймаут инструмента;
   - Air-Gap: `web_search`/внешний MCP → `blocked_by_air_gap`, локальные инструменты работают.
2. **DeviceTools:** для каждого из 11 инструментов — валидные/невалидные аргументы,
   форма `outputJson`, `pendingConfirmation` только у `phone_prepare_call`, `unknown_tool`;
   интеграционные (инструментальные) — календарь/контакты с фиктивным провайдером или
   проверкой `permission_denied` без runtime-разрешения.
3. **MCP-клиент:** на MockWebServer — `initialize` (сессия), `tools/list` (курсоры),
   `tools/call` (text/isError/JSON-RPC error), SSE-endpoint транспорт, переподключение при 404,
   таймауты, недоступность, Air-Gap блок; `MockMcpClient`-совместимость `status`.
4. **Локальный MCP-сервер:** `initialize`/`tools/list`/`tools/call` по HTTP на loopback с
   токеном и без (401), health, лимит размера, выключенный тумблер → порт не слушается,
   запись запрещена в v1.
5. **Согласованность:** `SystemFixtures.toolDefinitions` ↔ этот документ (имена/категории/
   уровни) — unit-тест, сравнивающий список имён и `defaultPermissions` с ожидаемой таблицей.

## 8. Чеклист второго агента

- [ ] `DefaultAgentOrchestrator`: ReAct-цикл + подтверждения + артефакты + звонок + стикеры,
      события строго по контракту `AgentEvent`.
- [ ] `DeviceTools` (production): все встроенные инструменты, реальные `CalendarContract`/
      `ContactsContract`/Vault/RAG/Telephony/Companion/Artifacts, валидация аргументов.
- [ ] `PermissionResolver` + `SettingsRepository` (матрица категорий/инструментов, `ASK`-
      подтверждения, инвариант «звонки всегда ASK»).
- [ ] `DefaultMcpClient` (Streamable HTTP + SSE) + `McpServerRepository` (БД + секреты в
      `SafeStorage`, экспорт без секретов).
- [ ] Локальный MCP-сервер (loopback, Bearer-токен, read-only инструменты, настройка в UI).
- [ ] Тесты §7; обновить `docs/03` (таблицы `mcp_servers`/`chat_*` при необходимости) и
      `docs/09` (сетевая политика MCP).
