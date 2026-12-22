# 03 — База данных, FTS5, векторы и миграции

Статус: authoritative для `android/core/database`. Все имена таблиц, колонок, индексов и
классов ниже сверены с кодом (`core/database/src/main/kotlin/com/potslab/potsy/core/database/`)
и экспортированными схемами
`core/database/schemas/com.potslab.potsy.core.database.PotsyDatabase/1.json` (версия 1,
`identityHash = b0b0d251e7461f4a473f2bb66ec802e9`) и `.../2.json` (версия 2, `identityHash =
a4cf6fd2339343f9015c542f1aab9388`, **актуальная**). Не написанное помечено **(план)**.
Смежные документы: [01_ARCHITECTURE](01_ARCHITECTURE.md) (§3.4, потоки данных),
[05_AUDIO_VAULT_RAG_AND_STICKERS](05_AUDIO_VAULT_RAG_AND_STICKERS.md) (Vault, RAG),
[09_SECURITY_PRIVACY_AND_TESTING](09_SECURITY_PRIVACY_AND_TESTING.md) (SQLCipher, бэкапы).

## 1. Обзор

- Одна БД приложения: `PotsyDatabase` (пакет `com.potslab.potsy.core.database`), имя файла
  `potsy.db` (`PotsyDatabase.DB_NAME`), `VERSION = 2`, `exportSchema = true`,
  `@TypeConverters(Converters::class)`. `@Database` объявляет **17** сущностей.
- Фабрика: `PotsyDatabase.build(context, name = "potsy.db")` →
  `Room.databaseBuilder(...).setDriver(BundledSQLiteDriver()).addCallback(Fts5Callback())
  .addMigrations(PotsyMigrations.MIGRATION_1_2).build()`.
- **Почему bundled SQLite.** Системный SQLite Android (3.39 на API 34) собран без модуля
  `fts5`. Поэтому production-путь открывает БД через `androidx.sqlite:sqlite-bundled:2.6.2`
  (`BundledSQLiteDriver`), где fts5 доступен, и создаёт виртуальные таблицы `transcript_fts`,
  `vault_fts` в `Fts5Callback` на `onCreate`/`onOpen` (idempotent `CREATE VIRTUAL TABLE IF NOT
  EXISTS`).
- `PotsyDatabase.inMemory(context)` (JVM/Robolectric) НЕ подключает `Fts5Callback` и не
  содержит FTS-таблиц. FTS5 SQL проверяется на `sqlite-jdbc` (`JdbcFts5Test`) и на
  устройстве/эмуляторе (`FtsIndexInstrumentedTest`, `Migration1To2Test`).
- DAO-аксессоры (15): `recordingDao`, `transcriptDao`, `stickerDao`, `promiseDao`,
  `chatMessageDao`, `toolCallDao`, `callDao`, `scheduledCallDao`, `vaultDao`, `embeddingDao`,
  `companionDao`, `modelConfigDao`, `mcpServerDao`, `networkLogDao`, `dailyDigestDao`.
- Соглашение: `enum` хранятся строками (`.name`), списки/карты — JSON-колонками (`*Json`),
  `FloatArray` — BLOB little-endian float32 (`Converters`). `OnConflictStrategy.REPLACE` во всех
  `@Insert` DAO.

## 2. ER-диаграмма (Mermaid)

Сплошные линии — реальные внешние ключи (`foreignKeys`), пунктир — логические связи без FK
(поддерживаются кодом/репозиториями, не СУБД).

```mermaid
erDiagram
  recording_sessions ||--o{ transcript_segments : "recordingId ON DELETE CASCADE"
  recording_sessions ||--o{ stickers : "recordingId ON DELETE SET NULL"
  call_sessions ||--o{ call_transcript_segments : "callId ON DELETE CASCADE"
  scheduled_calls {
    TEXT id PK
    TEXT contactName
    TEXT phoneNumber
    TEXT goal
    INTEGER scheduledAt
    TEXT repeatRule
    INTEGER enabled
    TEXT mode
    TEXT status
    INTEGER maxDurationSec
    INTEGER createdAt
    INTEGER updatedAt
  }

  recording_sessions {
    TEXT id PK
    TEXT title
    TEXT source
    TEXT route
    INTEGER startedAt
    INTEGER durationMs
    TEXT summary
    TEXT tagsJson
    TEXT waveformJson
    TEXT speakersJson
    TEXT vaultPath
    INTEGER stickerCount
    INTEGER createdAt
  }
  transcript_segments {
    TEXT id PK
    TEXT recordingId FK
    TEXT speakerName
    TEXT speakerRole
    TEXT text
    INTEGER startMs
    INTEGER endMs
    REAL confidence
  }
  stickers {
    TEXT id PK
    TEXT type
    TEXT status
    TEXT title
    TEXT subtitle
    REAL confidence
    TEXT recordingId FK
    INTEGER createdAt
    INTEGER updatedAt
  }
  promises {
    TEXT id PK
    TEXT stickerId
    TEXT text
    INTEGER dueAt
    TEXT contact
    INTEGER fulfilled
    INTEGER createdAt
  }
  chat_messages {
    TEXT id PK
    TEXT role
    TEXT text
    INTEGER timestamp
    TEXT source
    TEXT turnId
    INTEGER isStreaming
  }
  tool_calls {
    TEXT id PK
    TEXT turnId
    TEXT name
    TEXT argumentsJson
    TEXT status
    TEXT resultJson
    INTEGER startedAt
    INTEGER durationMs
    INTEGER requiresConfirmation
  }
  call_sessions {
    TEXT id PK
    TEXT partyName
    TEXT partyNumber
    TEXT partyContactId
    TEXT direction
    TEXT mode
    TEXT state
    INTEGER startedAt
    INTEGER endedAt
    TEXT goal
    TEXT summary
    INTEGER handsfree
    TEXT audioRoute
    INTEGER speakerOn
    TEXT agentGreeting
    INTEGER isSecretary
    INTEGER durationMs
    TEXT draftId
    INTEGER recorded
  }
  call_transcript_segments {
    TEXT id PK
    TEXT callId FK
    TEXT speaker
    TEXT role
    TEXT text
    INTEGER startMs
    INTEGER endMs
    INTEGER timestamp
  }
  vault_nodes {
    TEXT path PK
    TEXT name
    TEXT folder
    TEXT title
    TEXT content
    TEXT frontmatterJson
    TEXT linksJson
    TEXT tagsJson
    INTEGER updatedAt
    INTEGER wordCount
    INTEGER isFolder
  }
  vault_edges {
    TEXT sourcePath PK
    TEXT targetPath PK
    REAL weight
  }
  embeddings {
    TEXT id PK
    TEXT ownerType
    TEXT ownerId
    TEXT model
    INTEGER dim
    BLOB vector
    INTEGER updatedAt
  }
  companions {
    TEXT id PK
    TEXT name
    TEXT address
    TEXT firmwareVersion
    INTEGER batteryPct
    INTEGER bufferBytes
    INTEGER lastSeenAt
    TEXT buttonProfile
    INTEGER brightness
    INTEGER screenTimeoutSec
    TEXT theme
    INTEGER paired
    INTEGER rssi
  }
  model_configs {
    TEXT id PK
    TEXT layer
    TEXT name
    TEXT modelId
    TEXT providerId
    TEXT baseUrl
    INTEGER installed
    INTEGER active
    INTEGER sizeMb
    TEXT configJson
    INTEGER updatedAt
  }
  mcp_servers {
    TEXT id PK
    TEXT name
    TEXT url
    TEXT transport
    INTEGER enabled
    TEXT headersJson
    TEXT toolsJson
    INTEGER lastConnectedAt
  }
  network_log {
    TEXT id PK
    INTEGER timestamp
    TEXT host
    TEXT method
    TEXT path
    TEXT provider
    INTEGER bytesOut
    INTEGER bytesIn
    INTEGER blockedByAirGap
    TEXT purpose
  }
  daily_digests {
    TEXT date PK
    INTEGER recordingMinutes
    INTEGER conversations
    INTEGER streakDays
    TEXT keyPointsJson
    TEXT focusTomorrow
    TEXT promisesJson
    TEXT phraseJson
    INTEGER newStickersCount
    INTEGER recordingsCount
    INTEGER createdAt
  }

  recording_sessions ||..o{ promises : "stickerId (логически)"
  stickers ||..o| promises : "stickerId"
  tool_calls }o..|| chat_messages : "turnId"
  vault_nodes ||..o{ vault_edges : "sourcePath/targetPath"
  vault_nodes ||..o{ embeddings : "ownerType=vault, ownerId=path"
  transcript_segments ||..o{ embeddings : "ownerType=transcript, ownerId=id"
  call_sessions ||..o{ chat_messages : "turnId (через агента)"
  recording_sessions ||..o| vault_nodes : "vaultPath = path"
  daily_digests ||..o{ vault_nodes : "Daily/YYYY-MM-DD.md"
```

Примечания к связям:

- `stickers.recordingId` → `recording_sessions.id` с `ON DELETE SET NULL`: стикер живёт после
  удаления записи (задача/обещание не пропадают).
- `transcript_segments.recordingId` → `CASCADE`: удалили запись — ушли сегменты (и должны быть
  удалены из `transcript_fts`; **сейчас FTS не использует FK-триггеров** — см. §3.3).
- `promises.stickerId` — логическая связь на `stickers.id` (FK не заведён, чтобы не ломать
  порядок вставки стикер → обещание; при принятии `PROMISE`-стикера создаётся `promises`).
- `chat_messages.turnId` ↔ `tool_calls.turnId` ↔ `AgentTurn.id` — группировка хода агента.
- `embeddings.ownerType` ∈ {`vault`, `transcript`, `speaker`} — фиксированный словарь в
  RagEngine (план для `speaker` — см. [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) §4/§6); `ownerId` —
  `vault_nodes.path` или `transcript_segments.id` (или id записи образца голоса).

## 3. Таблицы, поля, индексы (полный перечень)

Обозначения: `PK` — первичный ключ, `FK→t.col` — внешний ключ, `[CASCADE]`/`[SET NULL]` —
поведение при удалении родителя. Индексы — как в `schemas/.../2.json` (имя индекса Room:
`index_<table>_<column>`). Таблицы v1 (`1.json`) совпадают структурно, кроме `scheduled_calls`
(добавлена в v2); `pinned` в `2.json` отсутствует, хотя миграция 1→2 его создаёт — см. §5.2
и дефект D-1 в `docs/reviews/DOCS_ALIGNMENT.md`.

### 3.1. Записи и транскрипты

**`recording_sessions`** (`RecordingSessionEntity`, `entity/RecordingEntities.kt`)

| Поле | Тип SQLite | Назначение |
|---|---|---|
| `id` | TEXT PK | `rec_…` |
| `title` | TEXT | заголовок записи/встречи |
| `source` | TEXT | `RecordingSource.name`: `PHONE`, `BT`, `ESP32` |
| `route` | TEXT | `AudioRoute.name`: `PHONE_MIC`, `PHONE_SPEAKER`, `BT_HEADSET`, `ESP32_HANDSFREE` |
| `startedAt` | INTEGER | epoch ms начала |
| `durationMs` | INTEGER | длительность |
| `summary` | TEXT | саммари (текст) |
| `tagsJson` | TEXT default `"[]"` | `List<String>` в JSON |
| `waveformJson` | TEXT default `"[]"` | `List<Float>` в JSON (мини-спектр UI) |
| `speakersJson` | TEXT default `"[]"` | `List<SpeakerLabel>` в JSON (`name`, `role`) |
| `vaultPath` | TEXT NULL | путь заметки в Vault (например `Transcripts/...md`) |
| `stickerCount` | INTEGER default 0 | денормализованный счётчик стикеров |
| `createdAt` | INTEGER default `startedAt` | время создания строки |

Индексы: `startedAt`, `source`. **Важно (v2):** `MIGRATION_1_2` добавляет в `recording_sessions`
колонку `pinned INTEGER NOT NULL DEFAULT 0` и индекс `index_recording_sessions_pinned`, но в
`RecordingSessionEntity` и в экспортированной схеме `2.json` поля `pinned`/индекса нет — это
дефект D-1 (миграция и ожидаемая схема Room расходятся). Маппинг в домен: `RecordingSession`
(`core/model/.../Recording.kt`).

**`transcript_segments`** (`TranscriptSegmentEntity`)

| Поле | Тип | Назначение |
|---|---|---|
| `id` | TEXT PK | `seg_…` |
| `recordingId` | TEXT FK→`recording_sessions.id` [CASCADE] | родительская запись |
| `speakerName` | TEXT | отображаемое имя спикера (`Алексей`, `Спикер 2`, переименование) |
| `speakerRole` | TEXT | `SpeakerRole.name`: `USER`, `CONTACT`, `OTHER` |
| `text` | TEXT | текст реплики |
| `startMs` / `endMs` | INTEGER | таймкоды сегмента |
| `confidence` | REAL default 1.0 | уверенность STT |

Индексы: `recordingId`, `startMs`. DAO `TranscriptDao.renameSpeaker(recordingId, from, to)`
— ручное переименование спикера (обновляет все сегменты записи; переиндексацию FTS вызывает
вызывающий код).

### 3.2. Стикеры и обещания

**`stickers`** (`StickerEntity`, `entity/StickerEntities.kt`) — плоское представление
`Sticker` (`core/model/.../Sticker.kt`) с полями вложенных `TaskItem`, `CalendarEventDraft`,
`PromiseItem`, `CallDraft`, `QuoteCard`, `StickerDraft` (`draftDetailsJson`):

| Поле | Тип | Назначение |
|---|---|---|
| `id` | TEXT PK | `stk_…` |
| `type` | TEXT | `StickerType.name`: `TASK`, `CALENDAR_EVENT`, `NOTE_IDEA`, `CONTACT`, `PROMISE`, `CALL_DRAFT`, `QUOTE` |
| `status` | TEXT | `StickerStatus.name`: `PENDING`, `ACCEPTED`, `DECLINED`, `ARCHIVED` |
| `title`, `subtitle` | TEXT | заголовок/подзаголовок карточки |
| `confidence` | REAL | уверенность извлечения 0..1 |
| `recordingId` | TEXT NULL FK→`recording_sessions.id` [SET NULL] | источник |
| `createdAt`, `updatedAt` | INTEGER | время |
| `sourceQuote` | TEXT NULL | цитата-основание |
| `taskTitle`, `taskDueAt`, `taskPriority`, `taskDone` | TEXT/INTEGER | поля `TaskItem` |
| `calendarTitle`, `calendarStartAt`, `calendarEndAt`, `calendarLocation`, `calendarNotes` | TEXT/INTEGER | поля `CalendarEventDraft` |
| `promiseText`, `promiseDueAt`, `promiseContact`, `promiseFulfilled` | TEXT/INTEGER | поля `PromiseItem` |
| `callContactName`, `callPhoneNumber`, `callGoal`, `callScheduledAt` | TEXT/INTEGER | поля `CallDraft` |
| `quoteText`, `quoteAuthor`, `quoteContext` | TEXT | поля `QuoteCard` |
| `contactName`, `contactPhone` | TEXT | `CONTACT`-стикер |
| `notePath` | TEXT | путь заметки `NOTE_IDEA` в Vault |
| `draftDetailsJson` | TEXT default `"{}"` | `StickerDraft.details` |

Индексы: `recordingId`, `type`, `status`, `createdAt`. DAO: `observeAll()`,
`observeByStatus(status)`, `observeByRecording(id)`, `getById(id)`,
`updateStatus(id, status, updatedAt)`, `observePendingCount()`.

**`promises`** (`PromiseEntity`): `id` PK, `stickerId` NULL, `text`, `dueAt` NULL,
`contact` NULL, `fulfilled` INTEGER default 0, `createdAt` default 0. Индексы: `fulfilled`,
`dueAt`. Раздел «Держу слово» = `PromiseDao.observeAll()` (`ORDER BY fulfilled ASC, dueAt ASC`).

### 3.3. Агент

**`chat_messages`** (`ChatMessageEntity`): `id` PK, `role` (`ChatRole.name`: `USER`,
`ASSISTANT`, `SYSTEM`, `TOOL`), `text`, `timestamp`, `source` NULL (`AgentSource`),
`turnId` NULL, `isStreaming` INTEGER default 0. Индексы: `timestamp`, `turnId`, `role`.

**`tool_calls`** (`ToolCallEntity`): `id` PK, `turnId`, `name`, `argumentsJson` default `"{}"`,
`status` default `"PENDING"` (`ToolCallStatus`), `resultJson` NULL, `startedAt`, `durationMs`
NULL, `requiresConfirmation` default 0. Индексы: `turnId`, `status`.

Примечание: `AgentTurn`, `ToolTrace`, `ArtifactCard` сейчас хранятся только в памяти
mock-репозитория (`MockAgentRepository`); отдельной таблицы `agent_turns`/`artifacts` в v1 нет
(артефакт — это MD-файл в `Vault` или сообщение в `chat_messages`). Если production-агенту
нужна персистентность ходов — это миграция (план, см. §5).

### 3.4. Телефония

**`call_sessions`** (`CallSessionEntity`): `id` PK, `partyName`, `partyNumber` NULL,
`partyContactId` NULL, `direction` (`CallDirection.name`), `mode` (`CallMode.name`: `SIP_VOIP`,
`SIM_SCREENING`, `PLUGIN`), `state` (`CallState.name`: `IDLE`, `RINGING`, `DIALING`,
`ACTIVE_AGENT`, `ACTIVE_USER`, `ENDED`), `startedAt`, `endedAt` NULL, `goal` NULL, `summary`,
`handsfree` default 0, `audioRoute` default `"PHONE_MIC"` (`AudioRoute.name`), `speakerOn`
default 0, `agentGreeting` NULL, `isSecretary` default 0, `durationMs` default 0, `draftId` NULL,
`recorded` default 1. Индексы: `startedAt`, `state`, `direction`. DAO: `upsertSession`,
`insertSessions`, `observeSessions()`, `getSession(id)`, `finishSession(id, state, endedAt,
durationMs)`.

**`call_transcript_segments`** (`CallTranscriptSegmentEntity`): `id` PK, `callId` FK→
`call_sessions.id` [CASCADE], `speaker`, `role` (`SpeakerRole.name`), `text`, `startMs`,
`endMs`, `timestamp` default 0. Индексы: `callId`, `startMs`.

**`scheduled_calls`** (`ScheduledCallEntity`, v2, `entity/TelephonyEntities.kt`): `id` PK,
`contactName`, `phoneNumber` NULL, `goal`, `scheduledAt`, `repeatRule` NULL, `enabled` default 1,
`mode` default `"SIP_VOIP"`, `status` default `"scheduled"`, `maxDurationSec` default 120,
`createdAt` default 0, `updatedAt` default 0. Индексы: `scheduledAt`, `status`. DAO
`ScheduledCallDao` (`upsert`, `observeAll`, `getById`, `deleteById`, `updateStatus`).

### 3.5. Vault и эмбеддинги

**`vault_nodes`** (`VaultNodeEntity`): `path` PK (относительный путь заметки/папки в Vault),
`name`, `folder` (первая компонента пути), `title`, `content` (Markdown без/с YAML — решает
импортёр, см. docs/05), `frontmatterJson` default `"{}"`, `linksJson` default `"[]"`,
`tagsJson` default `"[]"`, `updatedAt` default 0, `wordCount` default 0, `isFolder` default 0.
Индексы: `folder`, `updatedAt`, `title`.

**`vault_edges`** (`VaultEdgeEntity`): составной PK (`sourcePath`, `targetPath`), `weight` REAL
default 1.0. Индексы: `sourcePath`, `targetPath`. DAO: `observeNodes()`, `getNode(path)`,
`deleteNode(path)`, `observeEdges()`, `countNodes()`, `countEdges()`.

**`embeddings`** (`EmbeddingEntity`): `id` PK, `ownerType`, `ownerId`, `model`, `dim` INTEGER,
`vector` BLOB, `updatedAt` default 0. Индексы: `ownerId`, `ownerType`.
`Converters.fromFloatArray(value: FloatArray): ByteArray` пишет `Float` little-endian
(`ByteBuffer.allocate(size * 4).order(LITTLE_ENDIAN)`), `toFloatArray` читает обратно; `dim` —
длина вектора; `model` — идентификатор модели эмбеддингов (инвалидация при смене модели).
`EmbeddingDao`: `upsert`, `insertAll`, `getByOwner(ownerId)`, `getByType(ownerType)`, `count()`,
`clear()`. Векторного индекса (ANN) в SQLite нет — **точный косинусный перебор в памяти**
по `embeddings` для `ownerType`/`model`; при росте Vault — (план) кэш матрицы и ANN в
RagEngine, не в БД.

### 3.6. Компаньон, конфиги, сеть, дайджесты

**`companions`** (`CompanionEntity`): `id` PK, `name`, `address`, `firmwareVersion`,
`batteryPct`, `bufferBytes`, `lastSeenAt`, `buttonProfile` default `"THREE_BUTTONS"`,
`brightness` default 3, `screenTimeoutSec` default 30, `theme` default `"cyan"`, `paired`
default 1, `rssi` default -54. Индексов нет (мало строк).

**`model_configs`** (`ModelConfigEntity`): `id` PK, `layer` (`ModelLayer.name`: `LLM`,
`EMBEDDINGS`, `STT`, `TTS`), `name`, `modelId`, `providerId` NULL, `baseUrl` NULL, `installed`
default 0, `active` default 0, `sizeMb` default 0, `configJson` default `"{}"`, `updatedAt`.
Индексы: `layer`, `installed`. **Секретов (apiKey) в таблице быть не должно** — ключи только
в `SafeStorage` (docs/09 §3).

**`mcp_servers`** (`McpServerEntity`): `id` PK, `name`, `url`, `transport`
(`McpTransport.name`: `STREAMABLE_HTTP`, `SSE`, `LOCAL_STDIO`), `enabled` default 0,
`headersJson` default `"{}"` (значения секретных заголовков — плейсхолдеры/из `SafeStorage`),
`toolsJson` default `"[]"`, `lastConnectedAt` NULL. Индекс: `enabled`.

**`network_log`** (`NetworkLogEntity`): `id` PK, `timestamp`, `host`, `method`, `path`,
`provider`, `bytesOut` default 0, `bytesIn` default 0, `blockedByAirGap` default 0, `purpose`
default `""`. Индексы: `timestamp`, `host`. DAO: `observeRecent(limit = 100)`
(`ORDER BY timestamp DESC LIMIT :limit`), `clear()`, `count()`. Ротация/лимит — на усмотрение
логгера (рекомендация: держать ≤ 1000 последних строк).

**`daily_digests`** (`DailyDigestEntity`): `date` PK (строка `YYYY-MM-DD`), `recordingMinutes`,
`conversations`, `streakDays`, `keyPointsJson` default `"[]"` (`List<DigestPoint>`),
`focusTomorrow`, `promisesJson` default `"[]"` (`List<PromiseItem>`), `phraseJson` default
`"{}"` (`QuoteCard`), `newStickersCount` default 0, `recordingsCount` default 0, `createdAt`
default 0. Индексов нет. DAO: `observeLatest()` (`ORDER BY date DESC LIMIT 1`), `getByDate`.

## 4. FTS5: `transcript_fts`, `vault_fts`

### 4.1. Создание (`Fts5Callback`, `PotsyDatabase.kt`)

`open class Fts5Callback : RoomDatabase.Callback()`; `onCreate`/`onOpen` вызывают
`createFtsTables(connection)`. Константы:

```sql
CREATE VIRTUAL TABLE IF NOT EXISTS transcript_fts USING fts5(
  segment_id UNINDEXED, recording_id UNINDEXED, speaker UNINDEXED, text,
  tokenize='unicode61 remove_diacritics 2'
)
CREATE VIRTUAL TABLE IF NOT EXISTS vault_fts USING fts5(
  path UNINDEXED, title, content,
  tokenize='unicode61 remove_diacritics 2'
)
```

Имена: `Fts5Callback.TRANSCRIPT_FTS = "transcript_fts"`, `Fts5Callback.VAULT_FTS = "vault_fts"`;
SQL — `CREATE_TRANSCRIPT_FTS`, `CREATE_VAULT_FTS`. Ошибки SQL **не глушатся**: если fts5
недоступен (например, JVM/Robolectric или кто-то снял `BundledSQLiteDriver`), создание падает
— это сознательно: поиск по транскриптам/заметкам без FTS5 не работает. Виртуальные таблицы
не описаны Room-сущностями; доступ — только через `FtsIndex` (raw SQL через соединение Room).

### 4.2. Индексатор и поиск (`FtsIndex.kt`)

```kotlin
class FtsIndex(private val db: PotsyDatabase) {
  suspend fun indexTranscriptSegment(segmentId: String, recordingId: String, speaker: String, text: String)
  suspend fun indexVaultNode(node: VaultNodeEntity)        // DELETE по path + INSERT в одной immediate-транзакции
  suspend fun deleteVaultNode(path: String)
  suspend fun rebuild()                                    // полная пересборка обоих индексов из transcript_segments и vault_nodes WHERE isFolder = 0
  suspend fun searchTranscripts(query: String, limit: Int = 10): List<FtsHit>
  suspend fun searchVault(query: String, limit: Int = 10): List<FtsHit>
}
data class FtsHit(val id: String, val parentId: String, val title: String, val snippet: String, val score: Float)
```

- Поиск: `MATCH ?` по `toFtsMatchQuery(query)`: токены `[\p{L}\p{N}_-]+` lowercase, до 8
  токенов, каждый в кавычках с префиксом `*`, соединены `AND` (например `"столик"*`,
  `"голосового"* AND "секретаря"*`). Пустой запрос → `emptyList()`.
- `TRANSCRIPT_SEARCH_SQL`: `SELECT segment_id AS id, recording_id AS parent_id, speaker AS title,
  snippet(transcript_fts, 3, '[', ']', '…', 12) AS snippet, bm25(transcript_fts) AS rank
  FROM transcript_fts WHERE transcript_fts MATCH ? ORDER BY rank LIMIT ?`.
- `VAULT_SEARCH_SQL`: `SELECT path AS id, path AS parent_id, title,
  snippet(vault_fts, 2, '[', ']', '…', 16) AS snippet, bm25(vault_fts) AS rank
  FROM vault_fts WHERE vault_fts MATCH ? ORDER BY rank LIMIT ?`.
- Колонки результата читаются **по имени** (`columnIndexOrThrow`, регистронезависимо), не по
  позиции; `bm25()` в SQLite FTS5 возвращает **отрицательное** значение (чем меньше — тем
  релевантнее) — это проверено тестами и используется при слиянии в RRF как «лучше = больше»:
  `score = -rank` ([05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) §6).
- `indexVaultNode` всегда удаляет старую запись по `path` и вставляет новую (update/upsert);
  `indexTranscriptSegment` — только вставка (уникальность `segment_id` обеспечивает вызов).
  При удалении/переименовании записи или сегмента вызывающий код обязан удалить строки FTS
  (`deleteVaultNode`, для транскриптов — (план) метод `deleteTranscriptSegment`/`deleteByRecording`
  либо `rebuild()`); триггеров в БД нет.
- `rebuild()`: в одной транзакции `DELETE FROM transcript_fts` + `INSERT ... SELECT id,
  recordingId, speakerName, text FROM transcript_segments`; `DELETE FROM vault_fts` + `INSERT ...
  SELECT path, title, content FROM vault_nodes WHERE isFolder = 0`.

### 4.3. Тесты FTS

- `core/database/src/test/.../JdbcFts5Test.kt` (3) — на `org.xerial:sqlite-jdbc:3.55.0.0`:
  таблицы создаются как `fts5`, русский поиск + `snippet` + отрицательный `bm25`, `DELETE`,
  многословный `AND`.
- `core/database/src/androidTest/.../FtsIndexInstrumentedTest.kt` (3) — production-путь
  `PotsyDatabase.build` на устройстве: таблицы создаются, `searchTranscripts`/`searchVault`
  возвращают `[столик]`/`[баннер]` и отрицательный score, update/delete/rebuild.
- Команда: `./gradlew :core:database:connectedDebugAndroidTest` (нужен эмулятор/устройство).

## 5. Миграции: правила, пример, тестирование

### 5.1. Правила (обязательны для второго агента)

1. **Никаких изменений схемы без миграции.** Схема экспортируется KSP:
   `room.schemaLocation = $projectDir/schemas`, `room.generateKotlin = true`
   (`android/core/database/build.gradle.kts`). Каждое изменение сущности → новый
   `schemas/com.potslab.potsy.core.database.PotsyDatabase/<N>.json` (генерируется сборкой) и
   коммит этого файла.
2. **Повышение версии:** `PotsyDatabase.VERSION` (сейчас `2`) увеличить на 1; в
   `PotsyMigrations` добавить `val MIGRATION_<old>_<new>: Migration` с реализацией
   `override fun migrate(connection: SQLiteConnection)` (Room 2.8, API `androidx.sqlite`
   `SQLiteConnection`; DDL — `connection.execSql(...)` через хелпер `internal fun
   SQLiteConnection.execSql(sql: String)` в `PotsyDatabase.kt`). Старая форма `SupportSQLiteDatabase`
   в этом проекте не используется.
3. **Регистрация:** добавить миграцию в `PotsyDatabase.build(...)`:
   `.addMigrations(PotsyMigrations.MIGRATION_1_2, PotsyMigrations.MIGRATION_2_3, ...)`.
   `fallbackToDestructiveMigration()` **запрещён** (потеря пользовательских данных).
4. **Тест:** для каждой миграции — instrumented-тест в
   `core/database/src/androidTest/kotlin/com/potslab/potsy/core/database/` через
   `MigrationTestHelper` (см. 5.3): открыть БД старой версии, вставить данные, применить
   миграцию (или открыть новую версию с миграцией), проверить колонки/индексы/FTS и
   сохранность строк. `androidTest` assets уже настроены:
   `sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")`.
5. **FTS5-индексы:** если миграция меняет колонки, участвующие в FTS (или добавляет новые
   FTS-таблицы), миграция обязана обеспечить их существование (`Fts5Callback.createFtsTables(connection)`)
   и при необходимости пересобрать (`FtsIndex.rebuild()` из кода после открытия БД).
   Помните: `Fts5Callback.onOpen` идемпотентен, но `rebuild()` — нет (дорогая операция; только
   по явному триггеру/флагу).
6. **Миграция FTS-таблиц вручную:** `ALTER TABLE`/пересоздание виртуальной таблицы — обычным
   SQL в `migrate()`; не пытайтесь описать FTS в `@Database(entities)`.
7. **Индексы:** новый `@Index` в сущности Room создаёт его только при создании БД; миграция
   обязана сделать `CREATE INDEX IF NOT EXISTS index_<table>_<column> ON <table>(<column>)`.

### 5.2. Миграция `MIGRATION_1_2` (реальный код)

`PotsyMigrations.kt` (на HEAD):

```kotlin
object PotsyMigrations {
    val MIGRATION_1_2: Migration = object : Migration(1, 2) {
        override fun migrate(connection: SQLiteConnection) {
            connection.execSql("ALTER TABLE recording_sessions ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
            connection.execSql(
                "CREATE INDEX IF NOT EXISTS index_recording_sessions_pinned ON recording_sessions(pinned)"
            )
            connection.execSql(
                "CREATE TABLE IF NOT EXISTS `scheduled_calls` (" +
                    "`id` TEXT NOT NULL, `contactName` TEXT NOT NULL, `phoneNumber` TEXT, " +
                    "`goal` TEXT NOT NULL, `scheduledAt` INTEGER NOT NULL, `repeatRule` TEXT, " +
                    "`enabled` INTEGER NOT NULL, `mode` TEXT NOT NULL, `status` TEXT NOT NULL, " +
                    "`maxDurationSec` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                    "`updatedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))"
            )
            connection.execSql(
                "CREATE INDEX IF NOT EXISTS `index_scheduled_calls_scheduledAt` ON `scheduled_calls` (`scheduledAt`)"
            )
            connection.execSql(
                "CREATE INDEX IF NOT EXISTS `index_scheduled_calls_status` ON `scheduled_calls` (`status`)"
            )
            Fts5Callback.createFtsTables(connection)
        }
    }
}
```

Семантика: `scheduled_calls` (K4) полностью совпадает с `ScheduledCallEntity` и `2.json`;
`pinned` же в `RecordingSessionEntity` и `2.json` не описан — дефект D-1: на чистой установке
v2 колонки нет, а БД, поднятая из v1 миграцией, имеет лишнюю колонку и индекс, и Room при
открытии сравнивает фактическую схему с `2.json` (риск `IllegalStateException` о несовпадении
схемы). Исправление — добавить `pinned: Boolean = false` + `Index("pinned")` в сущность и
перегенерировать `2.json` (или убрать DDL `pinned` из миграции) отдельной задачей; текущая
задача только фиксирует расхождение и не меняет код.

### 5.3. Тест `Migration1To2Test` (реальный код, образец)

`core/database/src/androidTest/.../Migration1To2Test.kt`:

```kotlin
@get:Rule
val helper: MigrationTestHelper = MigrationTestHelper(
    instrumentation = instrumentation,
    file = File(instrumentation.targetContext.cacheDir, TEST_DB),
    driver = BundledSQLiteDriver(),
    databaseClass = PotsyDatabase::class,
)
...
val connection = helper.createDatabase(1)          // создаёт БД версии 1 по assets-схеме
connection.execSql("INSERT INTO recording_sessions(...) VALUES(...)")
PotsyMigrations.MIGRATION_1_2.migrate(connection)  // применяет миграцию
// проверки: колонка pinned есть, transcript_fts/vault_fts есть, строка жива и pinned = 0;
// вторая проверка: таблица scheduled_calls создана, колонки на месте, вставка/чтение работают
```

В тесте используется bundled-драйвер (`BundledSQLiteDriver()`), потому что миграция создаёт
FTS5-таблицы; `databaseClass = PotsyDatabase::class` позволяет `MigrationTestHelper` читать
экспортированную схему из assets (`schemas/`). Запуск — только на устройстве/эмуляторе:
`./gradlew :core:database:connectedDebugAndroidTest` (в прогоне K4: 5/5:
`Migration1To2Test` — 2, `FtsIndexInstrumentedTest` — 3). Тест проверяет наличие `pinned` и
`scheduled_calls` напрямую через SQL и поэтому дефект D-1 (несовпадение с `2.json`) не ловит.

### 5.4. Когда поднимать версию

Типовые причины для следующей миграции (v2→v3): исправление дефекта D-1 (`pinned` в сущности/
схеме), таблицы под артефакты/ходы агента, `audio_files` (учёт аудио для автоудаления),
`sip_accounts` (если решите персистить в Room, а не в DataStore),
`speaker_profiles` (эмбеддинг «Мой голос»), `vault_sync_state` (mtime/etag для синхронизации),
колонка под `CallDraft.mode` в `stickers` (сейчас режим звонка в схеме не хранится). Каждая —
отдельная миграция с тестом. `scheduled_calls` уже реализована в миграции 1→2 (K4).

## 6. Шифрование БД (SQLCipher) — (план)

Текущее состояние: `PrivacySettings.encryptDatabase: Boolean = true` (модель и фикстура
`SystemFixtures.privacySettings`), но **шифрование файла `potsy.db` ещё не подключено**:
в `android/gradle/libs.versions.toml` нет SQLCipher, `PotsyDatabase.build()` открывает
`BundledSQLiteDriver()` без пароля. Это осознанный долг MVP; правило владельца — по умолчанию
данные должны быть зашифрованы.

Требования при подключении:

1. Добавить зависимость через version catalog (AGENTS.md §5), например
   `net.zetetic:sqlcipher-android` (или совместимую), и **определить порядок с bundled
   SQLite**: SQLCipher поставляет собственный SQLite; проверить наличие fts5 в его сборке
   (собрать тестовый запрос `CREATE VIRTUAL TABLE ... USING fts5`). Если fts5 недоступен —
   либо собрать SQLCipher с `-DSQLITE_ENABLE_FTS5`, либо оставить `potsy.db` на
   `BundledSQLiteDriver` и шифровать только секреты/аудио (решение зафиксировать в docs и
   тестах).
2. Ключ БД (32 байта) генерируется при первом запуске и хранится в `SafeStorage` под
   отдельным ключом (`db.passphrase`), не в коде и не в `SharedPreferences` в открытом виде.
   Использовать `KeystoreCryptoManager` (AES-256-GCM, alias `potsy_secret_storage_key`).
3. Переход существующей открытой БД: `sqlcipher_export`/пересоздание с копированием таблиц
   (одноразовая миграция в транзакции, до открытия Room), с предварительным бэкапом;
   при неудаче — не терять исходник.
4. `PrivacySettings.encryptDatabase=false` — только явный выбор пользователя (пересоздание
   файла без шифрования с предупреждением), либо убрать переключатель из UI.
5. Тест: миграция открытой БД → шифрованная, повторное открытие с тем же ключом, отказ при
   неверном ключе; `PrivacySettings` сохраняется.

## 7. Резервное копирование и восстановление — (план)

Сейчас `android:allowBackup="false"` в манифесте (облачный бэкап Android отключён — правильно
для приватности). Что должен уметь production-слой:

- **Экспорт** (через SAF `ACTION_CREATE_DOCUMENT`): ZIP-архив с `potsy.db` (или SQL-дампом),
  зашифрованный конфигом без ключей (`ConfigExporter.export(...)`), и опционально
  копией Vault-папки. Ключи провайдеров/пароли SIP **не включаются** (см. `SecretRedactor`,
  `configJson`/`headersJson` чистятся при экспорте).
- **Импорт** (SAF): валидация версии схемы (`ExportedConfig.version`), применение миграций
  Room к импортированной БД, отказ при более новой версии; конфликт с текущей БД — выбор
  пользователя (заменить/слить).
- **Локальный бэкап** (план): перед миграцией схемы `VACUUM INTO`/копия файла в
  `files/backups/potsy-<version>-<timestamp>.db`, хранить последние N; очистка
  `AudioCleanupWorker` (план) удаляет аудио старше `PrivacySettings.autoDeleteAudioDays`
  (по умолчанию 30) вместе с файлами, но не транскрипты в Vault.
- **Восстановление Vault:** Vault — это Markdown-файлы в SAF-папке пользователя; резервная
  копия Vault = копия папки средствами пользователя/Obsidian. БД `vault_nodes`/`vault_edges`
  и `embeddings` — производные и восстанавливаются переиндексацией (`RagEngine.indexVault()`).

## 8. Чеклист второго агента по БД

- [ ] Ни одно изменение сущностей не проходит без миграции, `schemas/<N>.json` и
      `MigrationTestHelper`-теста.
- [ ] `PotsyDatabase.VERSION` и `MIGRATION_*` согласованы; `fallbackToDestructiveMigration` не
      используется.
- [ ] FTS-индексы обновляются при insert/update/delete транскриптов и заметок (включая
      переименование спикера и удаление записи).
- [ ] Эмбеддинги пишутся с `dim` и `model`; при смене модели — инвалидация (`EmbeddingDao.clear()`).
- [ ] Ключи/токены не попадают в `model_configs`, `mcp_servers`, `network_log`.
- [ ] SQLCipher и бэкапы реализованы (или явно отложены с записью в docs/10 и решением
      владельца).
- [ ] `./gradlew testDemoDebugUnitTest` и `:core:database:connectedDebugAndroidTest` зелёные.
