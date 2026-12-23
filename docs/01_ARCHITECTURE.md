# 01 — Архитектура Potsy-Project

Статус: authoritative. Классы, модули и контракты, названные здесь, обязательны к реализаций
(или явно отражены в коде). Диаграммы — Mermaid.

## 1. Продукт и границы

Potsy-Project = **Android-приложение** (мозг: агент, LLM/STT/TTS/эмбеддинги, Vault, телефония,
диалоги, стикеры) + **ESP32-S3 устройство-компаньон** (глаза/уши/кнопки/динамик: экран 240×240,
микрофон, динамик, три кнопки, BLE). Телефон — всегда ведущая сторона (GATT server), устройство —
GATT client. Local-First: по умолчанию всё считается на устройстве; облако — только по выбору
пользователя (профиль маршрутизации) и никогда в режиме Air-Gap.

Ключевые сценарии:
1. **Ambient capture**: фоновая запись с телефона/ESP32 → VAD → GigaAM-v4 (CTC/RNN-T) →
   диаризация → транскрипт в Vault + авто-саммари + стикеры действий.
2. **Агент**: текст/PTT → оркестратор (ReAct/Function Calling) → LLM (LiteRT-LM локально или
   OpenAI-compatible) → вызовы инструментов (Vault, календарь, контакты, телефония, MCP) →
   потоковый ответ + трейс + артефакты.
3. **Звонки и секретарь**: агент по запросу или расписанию инициирует звонок (VoIP/SIP — полный
   дуплекс; SIM — CallScreening + суфлёр), ведёт разговор голосом, пишет транскрипт с
   диаризацией (пользователь/контакт по аудио-маршруту), сохраняет в Vault и показывает
   карточки действий. Входящий звонок при «Занят» принимает агент-секретарь; на ESP32
   приходит уведомление с текстом (кто звонит, о чём) и действиями «Ответить / Перезвонить /
   Отклонить»; при ответе с устройства аудио идёт через его микрофон/динамик как handsfree.
4. **Компаньон**: экран устройства зеркалит состояние (часы, аватар, чат, стикер, звонок),
   кнопки управляют PTT/навигацией/подтверждениями.

## 2. Технологический стек

### Android (`android/`)
- Kotlin 2.2.x, Coroutines/Flow, kotlinx.serialization-json.
- AGP 9.1.1 (или совместимый), Gradle 9.3.1, compileSdk 36, targetSdk 36, minSdk 26.
- Jetpack Compose (BOM) + Material 3 (только как база компонентов; визуально — своя
  дизайн-система `:core:designsystem`), Activity Compose, Lifecycle/ViewModel.
- Hilt (DI) + KSP, Room 2.8.x (KSP, `exportSchema = true`, FTS5), DataStore Preferences.
- WorkManager (расписание звонков/индексация), SAF (`ACTION_OPEN_DOCUMENT_TREE`), Android
  Keystore, `CallScreeningService`, `TelecomManager`, `CallLog`, `ContactsContract`.
- Flavor dimension `mode`: **`demo`** (DI → `:core:mock`) и **`prod`** (DI → production-модули).

### Прошивка (`firmware/`)
- ESP-IDF (PlatformIO `platformio/espressif32@8.0.0`), NimBLE GATT client, ST7789 SPI display,
  I2S mic/speaker, Opus, LVGL-независимый свой canvas (наследуется от CoPots/HerPots).
- Env'ы: `xiaozhi-cube-154`, `zhengchen-154`. База — CoPots (GPL-3.0-or-later).

## 3. Модульная структура Android

```mermaid
flowchart TB
  app[":app<br/>Application, Hilt, MainActivity, SpatialShell, flavors"]
  subgraph feature["feature/* (UI + ViewModel)"]
    pulse; coreAgent[core-agent]; stickers; vault; aiHub[ai-hub]; companion; telephony; settings
  end
  subgraph core["core/*"]
    designsystem; model; common; contracts; database; security; mock
    engineOpenai["engine-openai (E1)"]
    prodSupport["prod-support (E2)"]
  end
  app --> feature
  feature --> designsystem
  feature --> contracts
  feature --> model
  feature --> common
  app --> contracts
  app --> database
  app --> security
  app --> mock
  app --> engineOpenai
  app --> prodSupport
  prodSupport --> contracts
  prodSupport --> model
  prodSupport --> common
  prodSupport --> security
  prodSupport --> database
  prodSupport --> engineOpenai
  engineOpenai --> contracts
  engineOpenai --> model
  engineOpenai --> common
  engineOpenai --> security
  engineOpenai --> database
  mock --> contracts
  mock --> model
  mock --> common
  mock --> database
  contracts --> model
  contracts --> common
  database --> model
  security --> common
  designsystem --> model
  designsystem --> common
```

Правило зависимостей: `feature/*` и `:app` видят только `:core:contracts`, `:core:model`,
`:core:common`, `:core:designsystem`. `:core:mock` и production-реализации видят
`:core:contracts`/`:core:model`/`:core:database`/`:core:security`. Запрещены обратные
зависимости и импорты конкретных SDK в `feature/*`.

### 3.1. `:core:model`
Чистые data-классы/enum'ы (Kotlin/JVM, без Android). Основные группы:
- Записи и транскрипты: `RecordingSession`, `RecordingSource` (PHONE, BT, ESP32), `AudioRoute`,
  `TranscriptSegment`, `SpeakerLabel`, `SpeakerRole` (USER, CONTACT, OTHER), `MeetingSummary`.
- Стикеры и действия: `Sticker`, `StickerType` (TASK, CALENDAR_EVENT, NOTE_IDEA, CONTACT,
  PROMISE, CALL_DRAFT, QUOTE), `StickerStatus` (PENDING, ACCEPTED, DECLINED, ARCHIVED),
  `StickerDraft`, `PromiseItem`, `TaskItem`, `CalendarEventDraft`, `CallDraft`, `QuoteCard`.
- Агент: `ChatMessage`, `ChatRole`, `AgentTurn`, `ToolCall`, `ToolCallStatus`, `ToolTrace`,
  `ArtifactCard`, `ArtifactType`, `ContextChip`, `AgentSource` (LOCAL, CLOUD).
- Модели/AI: `ModelLayer` (LLM, EMBEDDINGS, STT, TTS), `RoutingProfile` (AIR_GAP, LOCAL_CLOUD,
  CLOUD_LOCAL, HYBRID), `LlmProviderConfig`, `OpenAiProvider`, `LiteRtModelInfo`,
  `HfModelInfo`, `GigaAmVariant`, `PiperVoice`, `ModelDownloadState`, `SttSettings`, `TtsSettings`,
  `VadSettings`, `RoutingPolicy`, `ProviderTestResult`, `BenchmarkResult`.
- Vault/RAG: `VaultNode`, `VaultEdge`, `VaultDocument`, `VaultFolder`, `RagHit`, `SearchMode`.
- Компаньон/BLE: `CompanionDevice`, `CompanionLinkState`, `CompanionButtonProfile`
  (THREE_BUTTONS, TOUCH_ONE_BUTTON), `CompanionButtonAction`, `CompanionScreenPreview`,
  `BleFrame`, `BleCharacteristic`, `BleEvent`, `PotsyGatt` (UUID-константы — единый источник
  истины, синхронно с `docs/08`).
- Телефония: `CallSession`, `CallState` (IDLE, RINGING, DIALING, ACTIVE_AGENT, ACTIVE_USER,
  ENDED), `CallDirection`, `CallMode` (SIP_VOIP, SIM_SCREENING, PLUGIN), `CallParty`,
  `CallTranscriptEntry`, `CallAction` (ANSWER, DECLINE, END, INTERCEPT, SPEAKER, CALLBACK),
  `SecretarySettings`, `ScheduledCall`, `CallLogEntry`.
- Приватность/инструменты: `McpServerConfig`, `McpTransport`, `ToolCategory`, `PermissionLevel`
  (OFF, AUTO_READ, ASK, AUTO), `PrivacySettings`, `NetworkLogEntry`, `AirGapState`.
- Аватар/UI: `AvatarState` (IDLE, LISTENING, THINKING, SPEAKING, AMBIENT_REC, CALL_ACTIVE,
  OFFLINE_ERROR), `AudioLevel` (rms, low, mid, high), `PotsySpace` (PULSE, CORE, STICKERS,
  VAULT, LINK).

### 3.2. `:core:common`
`AppResult<T>` (`Success`/`Error`), `DispatcherProvider`, `AppDispatchers`, `AudioLevelBus`
(shared flow `audioLevel: StateFlow<AudioLevel>` + `simulate(listener)` для демо),
`AppLogger` (с редакцией секретов), форматтеры времени/длительности, `ClockProvider`.

### 3.3. `:core:contracts`
Все интерфейсы, которые реализуют `:core:mock` (demo) и production-модули (prod):

| Контракт | Назначение |
|---|---|
| `LlmProvider` | `streamChat(messages, tools, config): Flow<LlmStreamEvent>` (Token, ToolCallRequest, Done, Error), `testConnection(config)` |
| `EmbeddingProvider` | `embed(texts): List<FloatArray>` |
| `SttProvider` | `startStreaming(...): Flow<SttEvent>`, `transcribeFile(uri)`, `SttEvent` (Partial, Final, Diarized, Error) |
| `TtsProvider` | `synthesize(text, voice, speed): Flow<AudioChunk>`, `preview(voice)` |
| `ModelCatalogRepository` | `openAiModels(baseUrl,key)`, `liteRtCatalog(query)`, `downloadLiteRt(model)`, `gigaAmCatalog()`, `downloadGigaAm()`, `piperCatalog(lang,quality)`, `downloadPiper()`, `installedModels()`, `deleteModel()` — всё `Flow` с прогрессом |
| `VaultRepository` | `connectTree(uri)`, `tree()`, `read(path)`, `write(path, content)`, `create/rename/delete`, `links()`, `search(query, mode)` |
| `RagEngine` | `indexVault()`, `indexStatus`, `hybridSearch(q, k)` |
| `AudioPipelineService` | `state: StateFlow<AudioPipelineState>`, `startCapture(source)`, `stopCapture()`, `events: Flow<CaptureEvent>`, `recentLevels: StateFlow<AudioLevel>` |
| `AgentOrchestrator` | `send(text, chips): Flow<AgentEvent>`, `confirmTool(id)`, `cancelTurn(id)`, `askAbout(recordingId)` — `AgentEvent` (Delta, ToolStarted, ToolFinished, Artifact, CallPreview, StickerProposal, Done, Error) |
| `McpClient` | `listTools(server)`, `callTool(server, tool, args)`, `connect/disconnect`, `status` |
| `TelephonyGateway` | `roleState()`, `callLog()`, `contacts(query)`, `prepareCall(draft)`, `confirmCall(id)`, `endCall()`, `intercept()`, `answerCall(id)`, `declineCall(id)`, `setHandsfree(enabled)`, `setAudioRoute(route)`, `setBusyAutoAnswer(enabled, greeting)`, `setSecretarySettings(settings)`, `scheduleCall(request)`, `cancelScheduledCall(id)`, `simulateIncomingCall(party, mode)`, `supportsIncomingSimulation`, `refreshRoleState()`, `onIncomingScreened(call, decision)`, `scheduledCall(id)`, `updateScheduledCall(schedule)`, потоки `incomingCall`, `activeCall`, `callTranscript`, `screeningDecision`, `schedules`, `secretarySettings` |
| `CompanionBleClient` | `state: StateFlow<CompanionLinkState>`, `scan()`, `pair(deviceId, code)`, `forget()`, `sendUiState(...)`, `sendChat(...)`, `sendStickerAlert(...)`, `sendCallState(...)`, `events: Flow<BleEvent>` (Button, CallAction, StickerAction, PttFrame), `updateConfig(...)`, `findDevice()` |
| `DeviceTools` | локальные инструменты агента (Vault, календарь, контакты, задачи, звонки, веб, компаньон, артефакты) |

Дополнительно — репозитории для UI (узкие, но тоже контракты): `PulseRepository`,
`StickerRepository`, `AgentRepository` (история чатов/трейсов), `AiHubRepository`,
`CompanionRepository`, `TelephonyRepository` (UI-модели звонков/секретаря/расписания),
`SettingsRepository` (права инструментов, MCP, приватность, профиль маршрутизации).

### 3.4. `:core:database`
Room: `PotsyDatabase` (version 2, `exportSchema = true`, схемы `core/database/schemas/.../{1,2}.json`).
Таблицы (17): `recording_sessions`, `transcript_segments`, `stickers`, `promises`, `chat_messages`,
`tool_calls`, `call_sessions`, `call_transcript_segments`, `scheduled_calls`, `vault_nodes`,
`vault_edges`, `embeddings`, `companions`, `model_configs`, `mcp_servers`, `network_log`, `daily_digests`.
FTS5-таблицы: `transcript_fts`, `vault_fts`. Векторы: таблица `embeddings` (BLOB float32).
Миграция `PotsyMigrations.MIGRATION_1_2` (таблица `scheduled_calls` + FTS; D-1 закрыт —
DDL `pinned` удалён) и тесты `MigrationTestHelper` (`Migration1To2Test` валидирует схему через
`runMigrationsAndValidate`, `FtsIndexInstrumentedTest`) — в `core/database/src/androidTest`.

### 3.5. `:core:designsystem`
Токены `PotsyColors`/`PotsyTypography`/`PotsyDimens`/`PotsyShapes`, `PotsyTheme`,
`GlassCard`, `PotsyBackground`, `NeonReactiveBorder`, `PotsyParticleAvatar`,
`MorphingCommandDock`, `SpatialDeck`, `NeonTabRow`, `HudStatusBar`, `AudioWaveform`,
`SignalRing`, `PotsyHaptics`, `AudioReactiveSimulator`, `MarkdownLite` (рендер MD с
`[[wikilinks]]`/чекбоксами). Полная спецификация — `docs/02`.

### 3.6. `:core:security`
`CryptoManager` (интерфейс), `KeystoreCryptoManager` (AES-GCM, Android Keystore), `SafeStorage`
(DataStore с шифрованием значений), `SecretRedactor`, `ConfigExporter` (JSON без ключей).

### 3.7. `:core:mock`
Богатые демо-реализации всех контрактов + фикстуры:
- 7 записей/встреч (RU-диалоги с диаризацией, саммари, длительности, источники PHONE/BT/ESP32),
  waveform-амплитуды, теги.
- 13 стикеров всех типов с confidence, статусами, связями с записями.
- Vault: 20 заметок (Daily/, Transcripts/, Meetings/, Ideas/, Promises/, Tasks/, Audio/),
  YAML frontmatter, `[[wikilinks]]`, граф 20 узлов / 20+ рёбер.
- AI Hub: провайдеры OpenAI/OpenRouter/LM Studio, каталог LiteRT-LM (Qwen3-1.7B/4B, Gemma-3-1B,
  Phi-4-mini), каталог GigaAM-v4 (CTC int8, RNN-T int8, Multilingual-v2), каталог Piper
  (RU/EN голоса), симуляция скачивания (прогресс, пауза, удаление), бенчмарк TTFT/tok/s.
- Оркестратор: потоковые ответы (задержка 20–40 мс/токен), сценарии с трейсом инструментов
  (`search_transcripts` → `vault_read_note` → `calendar_find_free_slots` → `phone_prepare_call`),
  артефакты (таблица сравнения, план), предпросмотр звонка, предложение стикера.
- Аудио-симулятор: реалистичные FFT-полосы для LISTENING/SPEAKING/AMBIENT_REC.
- Звонки: входящий SIM-звонок (секретарь: «Курьер, уточняет время доставки»), активный
  SIP-звонок агентом в ресторан с дуплексным транскриптом и спикерами, журнал, расписание.
- ESP32: связь/спаривание с 6-значным кодом, батарея 74%, буфер 12 КБ, прошивка 0.1.0,
  события кнопок и ответы устройства.
- MCP: 2 сервера (filesystem, web-search) с инструментами.

### 3.8. `:app`
`PotsyApplication` (`@HiltAndroidApp`), `MainActivity` (edge-to-edge, один Activity),
`SpatialShell(repos)` (5 пространств + overlay деталей: `Digest`, `Recording`, `Graph`,
`OutgoingPreview`, `ActiveCall` — `sealed interface ShellOverlay`; состояние в `rememberSaveable`),
`PotsyRepositories`, `DemoShowcase`, `AppCoreModule` (Clock/Dispatchers/AudioLevelBus/CryptoManager/
SafeStorage). Hilt-модули:
- `DemoBindingsModule` в `app/src/demo/...` — только `@Named("appMode") = "demo"`; сами mock-биндинги
  приходят из `MockContractsModule` (`:core:mock` подключён `demoImplementation`).
- `ProdBindingsModule` в `app/src/prod/...` — 35 `@Provides` (+ `@Named("appMode")` в `ProdModeModule`) на живые
  реализации из `:core:prod-support` (`ProdSettingsRepository`, `ProdAiStore`,
  `ProdLlmProvider`/`ProdEmbeddingProvider`/`ProdSttProvider`/`ProdTtsProvider` — обёртки над
  `OpenAi*Provider`, `ProdAiHubRepository`, `ProdAgentRepository`, `ProdPulseRepository`,
  `ProdStickerRepository`, `DefaultAgentOrchestrator`, `DefaultDeviceTools`,
  `ProdToolDefinitions`, `PermissionResolver`, `RoutingLlmProvider`, `ProdVaultRepository`,
  `ProdRagEngine`, `ProdMcpClient`, `ProdCompanionBleClient`,
  `ProdCompanionRepository`, аудио E4 (`DefaultAudioPipelineService`, `PotsyAudioService`,
  `ProdCaptureSessionStore`, `SessionSummaryGenerator`, `DefaultVoicePttController`,
  `AndroidPcmSource`/`AndroidTtsAudioPlayer`, `AndroidMicPermissionGate`), BLE-стек E5 (`ble/*`:
  `PotsyBleTransport`/`AndroidPotsyBleTransport`, `PotsyLinkSession`, `PotsyGattSpec`, `PairingMachine`,
  `NotifyPump`, `CallActionHandler`, `BlePermissionChecker`); Vault/RAG/MCP — безопасные заглушки до
  следующих задач, оркестратор/инструменты/маршрутизация — E3, аудио — E4, BLE — E5,
  `ProdStubs.kt` удалён);
  `ProdTelephonyModule` — `PotsyDatabase.build`, `AndroidTelephonyGateway`,
  `ProductionTelephonyRepository` (Режим B).
Flavor `mode { dimension = "mode"; create("demo"); create("prod") }`, `demo` получает
`applicationIdSuffix ".demo"` и `versionNameSuffix "-demo"`.

### 3.9. Feature-модули (экраны и ViewModel)
| Модуль | Экраны | Ключевые ViewModel |
|---|---|---|
| `:feature:pulse` | `PulseScreen` (Сегодня/лента + «Записать»/«Стоп» захвата), `DailyDigestScreen`, `RecordingDetailScreen` | `PulseViewModel` (лента, захват, проверка `RECORD_AUDIO`), `RecordingDetailViewModel` |
| `:feature:core-agent` | `CoreAgentScreen` | `CoreAgentViewModel` (чат, PTT, проверка `RECORD_AUDIO` и подсказка «удерживайте» после выдачи) |
| `:app` | `SpatialShell` (лаунчеры `RECORD_AUDIO` для PTT-дока и Pulse), `MainActivity` | — |
| `:feature:stickers` | `StickersScreen` | `StickersViewModel` |
| `:feature:vault` | `VaultScreen` (включая поиск и редактор), `VaultGraphScreen` | `VaultViewModel` |
| `:feature:ai-hub` | `AiHubScreen` (секции: Профили, LLM, LiteRT-LM, Embeddings, STT, TTS) | `AiHubViewModel` |
| `:feature:companion` | `CompanionScreen` | `CompanionViewModel` |
| `:feature:telephony` | `TelephonyScreen` (вкладки `ModesTab` c `ScreeningListsCard`, журнал, расписание), `OutgoingCallPreviewScreen`, `ActiveAiCallScreen`, `CallLogScreen`, `SecretaryScheduleScreen` | `TelephonyViewModel` |
| `:feature:settings` | `SettingsScreen` (Инструменты/MCP/Приватность/Батарея) | `SettingsViewModel` |

Навигация в `SpatialShell`: `PotsySpace` PULSE | CORE | STICKERS | VAULT | LINK; LINK содержит
вкладки Компаньон / Звонки / AI Hub / Система. Детали (запись, активный звонок, предпросмотр,
граф) — overlay-экраны с Container Morph.

## 4. Потоки данных

### 4.1. Ambient capture → транскрипт → Vault → стикеры
```mermaid
flowchart LR
  A[mic: телефон / ESP32 / BT] --> B[AudioPipelineService<br/>ForegroundService]
  B --> C[VAD]
  C --> D[Opus ring buffer<br/>сегменты]
  D --> E[SttProvider: GigaAM-v4<br/>CTC для фона / RNN-T для точности]
  E --> F[Диаризация<br/>speaker embedding «Мой голос» + кластеризация]
  F --> G[TranscriptSegment → Room]
  G --> H[VaultRepository: Markdown + frontmatter]
  G --> I[EmbeddingProvider + FTS5 → RagEngine]
  G --> J[Background Summarizer LLM]
  J --> K[Summary, стикеры-предложения, обещания]
  K --> L[StickerRepository / Room]
  L --> M[UI Stickers / Pulse + STICKER_ALERT на ESP32]
```
VAD: WebRTC/энергетический VAD с настройками `VadSettings`; склейка сессий по паузе.
Диаризация: по аудио-маршруту (BT/ESP32/телефонный звонок → «Контакт» vs «Пользователь») +
speaker embedding для офлайн-записей; ручное переименование спикера в UI.

### 4.2. Агент
```mermaid
sequenceDiagram
  participant U as Пользователь (UI/ESP32)
  participant O as AgentOrchestrator
  participant L as LlmProvider
  participant T as DeviceTools / McpClient
  U->>O: send(text/chips)
  O->>O: выбор профиля маршрутизации, проверка Air-Gap
  O->>L: streamChat(system, history, tools)
  L-->>O: token deltas
  L-->>O: tool_call(name,args)
  O->>T: invoke (с проверкой PermissionLevel)
  T-->>O: result (JSON)
  O->>L: tool result
  L-->>O: final tokens
  O-->>U: Delta / ToolStarted / ToolFinished / Artifact / CallPreview / Done
  O->>U: StickerProposal (опционально)
  O->>ESP32: CHAT_STREAM / UI_STATE (если связан)
```
Изменяющие инструменты при `ASK` возвращают `PendingConfirmation`; UI показывает карточку
«Подтвердить/Отмена». Звонок всегда требует подтверждения (кроме авто-сценариев с явным
пользовательским правилом).

### 4.3. Телефония и секретарь
```mermaid
flowchart TB
  subgraph ModeA["Режим A: VoIP/SIP (полный дуплекс)"]
    SIP[SipClient adapter к контракту TelephonyGateway] --> AUD[AudioRoute: устройство/телефон/BT]
    AUD --> STT[GigaAM-v4 / cloud STT]
    STT --> DIA[Диаризация: маршрут + speaker embedding]
    DIA --> ORCH[AgentOrchestrator / CallScript]
    ORCH --> TTS[Piper / cloud TTS]
    TTS --> SIP
  end
  subgraph ModeB["Режим B: SIM, Play-safe"]
    CS[CallScreeningService] --> DEC[Правила: Занят/календарь/белый список]
    CS --> NOTIF[Уведомление + STICKER/CALL_STATE на ESP32]
    DIALER[Assisted Dialer: карточка-сценарий + суфлёр] --> TEL[TelecomManager ACTION_CALL]
  end
  INCOMING[Входящий звонок] --> CS
  SCHED[ScheduledCall / WorkManager / голосовая команда] --> ORCH
```
- Режим A — основной для «агент звонит и говорит»: SIP-аккаунт (Twilio/Telnyx/Asterisk/FreePBX)
  подключается адаптером (prod), аудио идёт через `AudioRecord`/`AudioTrack` (дуплекс),
  локальные STT/TTS на телефоне, диаризация по источнику (агент/собеседник) + embedding.
- Режим B — для SIM: `CallScreeningService` (роль `ROLE_CALL_SCREENING`), чтение `CallLog`,
  Assisted Dialer (сценарий + суфлёр). Запись SIM-аудио сторонним приложением невозможна без
  системных прав — честно показывается в UI (badge «SIM: без записи аудио»). Экспериментальный
  хук Режима C (`PluginTelephonyBridge`) документирован в `docs/07`.
- Handsfree на ESP32: при активном звонке `CALL_STATE` + аудио через `AUDIO_DOWNLINK`/
  `AUDIO_UPLINK`; кнопки устройства: ответить/ответить, удержание — говорить, спикер, перехват,
  завершить. Транскрипт дублируется в `CHAT_STREAM`/`CALL_STATE`.
- Секретарь: при включённом «Занят (автоприём агентом)» входящий перехватывается агентом:
  приветствие (шаблон), выяснение цели, запись саммари, создание стикеров (перезвонить, задача,
  контакт) и уведомление на телефон + ESP32 («Кто звонил / о чём / действия»).

### 4.4. BLE ↔ ESP32
```mermaid
sequenceDiagram
  participant P as Android (GATT server)
  participant D as ESP32-S3 (GATT client)
  D->>P: scan service UUID, connect, LE SC bond
  D->>P: PAIR_HELLO(device_id, code6)
  P->>P: UI показывает код, пользователь подтверждает
  P-->>D: PAIR_ACCEPT
  P-->>D: UI_STATE(screen, avatar, clock, battery, link)
  D->>P: BUTTON(btn, gesture, seq)
  D->>P: PTT_STATE START + AUDIO_UPLINK(Opus 60ms)
  P-->>D: CHAT_STREAM(delta/done) + AUDIO_DOWNLINK(Opus)
  P-->>D: STICKER_ALERT / CALL_STATE
  D->>P: CALL_ACTION / STICKER_ACTION
```
Полный контракт (UUID, кадры, JSON-схемы) — `docs/08_ESP32_S3_BLE_SPEC.md`.

## 5. Потоки и конкурентность (Android)
- ViewModel → `viewModelScope`; репозитории переключают `DispatcherProvider.io`.
- Все стримы — `Flow`, состояние экранов — `StateFlow<UiState>` (immutable data class,
  `collectAsStateWithLifecycle`).
- `AudioLevelBus` — `MutableStateFlow<AudioLevel>` (обновление ≤ 30 Гц); аватар подписан,
  частицы обновляются в `withFrameNanos`, шейдер — на GPU.
- Запись/индексация/звонок — в `ForegroundService` (типы `microphone`, `phoneCall`/`connectedDevice`
  по возможностям Android 14+), UI только наблюдает.
- WorkManager: `ScheduledCallWorker`, `VaultIndexWorker`, `AudioCleanupWorker`.
- Никаких блокирующих вызовов в main thread; Room-запросы — `suspend`/`Flow`.

## 6. DI: mock → prod

- `:core:mock` содержит `MockContractsModule` (`@Module @InstallIn(SingletonComponent::class)`)
  с `@Binds` всех контрактов на `Mock*`-реализации и `@Provides` фикстур.
- `app/src/demo/java/.../DemoBindingsModule.kt` задаёт только `@Named("appMode") = "demo"`;
  `MockContractsModule` приходит на classpath через `demoImplementation(project(":core:mock"))`.
- `app/src/prod/java/.../ProdBindingsModule.kt` биндит production-реализации. С E2 (`51ca321`)
  это `@Provides` на классы из `:core:prod-support` и `:core:engine-openai` (`OpenAi*Provider`
  + `RoutingLlmProvider`); с E3 реальные оркестратор/инструменты (`DefaultAgentOrchestrator`,
  `DefaultDeviceTools`), а Vault/RAG/аудио/MCP/BLE-стек ещё закрыты безопасными заглушками
  `Prod*` в `:core:prod-support` без `NotImplementedError` (`ProdStubs.kt` удалён).
  `ProdTelephonyModule` даёт `AndroidTelephonyGateway`/`ProductionTelephonyRepository`.
- Чтобы переключить flavor на реальные движки: реализовать контракт в отдельном модуле
  (например `:core:engine-litert`, `:core:engine-sherpa`, `:core:telephony-sip`), добавить
  зависимость в `app/build.gradle.kts` (только `prodImplementation`) и заменить binding в
  `ProdBindingsModule`. UI и `:core:contracts` не меняются.

## 7. Антипаттерны (запрещено)

- Импорт `android.*`/SDK в `:core:model` и `:core:contracts` (кроме чистых JVM-зависимостей).
- Сетевые вызовы из UI и ViewModel напрямую.
- Хранение API-ключей в открытом виде (SharedPreferences/DataStore без шифрования/Keystore).
- Изменяющие действия агента без подтверждения при `PermissionLevel.ASK`.
- Пустые экраны-заглушки, стандартный BottomNavigation, хардкод цветов.
- Несоответствие кода и `docs/` (проверяется на ревью: grep имён классов/UUID/таблиц).