# 10 — Бэклог второго (backend) агента: MVP → v1 → v2

Статус: рабочий план для второго агента. Задачи первого агента (UI, дизайн-система,
системные точки звонков/манифест, см. [11_IMPLEMENTATION_PLAN.md](11_IMPLEMENTATION_PLAN.md),
задачи 0.5–0.7) выполнены (K2/K3/K4); второй агент **не переписывает** `feature/*` и
`:core:designsystem`, а реализует контракты `:core:contracts` в движках/репозиториях (docs/01
§6, docs/00 §5). ID задач (MVP-1 … MVP-8, v1-*, v2-*) — стабильные ключи для отчётов и
kanban-карточек; порядок внутри этапа = приоритет при равных зависимостях.
Фактический статус — §1.1; последняя сверка docs↔код — `docs/reviews/DOCS_ALIGNMENT.md`.

Обязательные правила для каждой задачи (общие):
- Контракты `:core:contracts`/`:core:model` менять только при необходимости: сначала
  обновить `:core:contracts` + `:core:mock` + тесты + docs; JVM-only (`:core:model` не
  импортирует `android.*`). Новые поля — с дефолтами; персистентные — миграция БД (docs/03
  §5.1) + `MigrationTestHelper`.
- SDK (сеть, LiteRT, sherpa-onnx, SIP, BLE) — только в модулях-движках через
  `android/gradle/libs.versions.toml` (AGENTS.md §5) и `prodImplementation(project(...))`;
  feature/`:app` импортируют только `:core:contracts`/`:core:model` (AGENTS.md §1). Demo не
  ломается: `MockContractsModule` остаётся для `demo`; production-биндинги — в
  `app/src/prod/.../ProdBindingsModule.kt` (заменить `@Provides` заглушки `Prod*` на
  реальную реализацию/модуль-движок; `ProdStubs.kt` удалён в E2 `51ca321`).
- **Ноль платных генераций** (и бесплатных реальных API-вызовов) в разработке/тестах: моки,
  MockWebServer, локальные модели/фикстуры. Реальные провайдеры/платы/звонки — только
  владелец вручную.
- Секреты — только `SafeStorage`/Keystore; в логах/БД/экспорте/отчётах их нет (docs/09 §3).
- Каждая задача заканчивается зелёными гейтами:
  `./gradlew assembleDemoDebug assembleProdDebug testDemoDebugUnitTest` (±
  `:core:database:connectedDebugAndroidTest` при изменениях БД; ± `pio run` ×2 и host-тесты
  прошивки при изменениях прошивки), обновлёнными docs и отчётом: статус, файлы/коммит, числа
  тестов/сборок, что не проверено (hardware/real API) и почему.
- Коммиты — локально; push/PR — только по указанию владельца.

## 1. Сводная таблица (зависимости)

| ID | Задача | Зависит от | Ключевые документы |
|---|---|---|---|
| MVP-0 | Каркас движков и DI (модули-заглушки, `ProdBindingsModule`, `:core:net` с фабрикой клиентов) | — | 00 §5, 01 §6, 09 §2 |
| MVP-1 | Сеть + OpenAI-compatible адаптеры (LLM/embeddings/STT/TTS, `/v1/models`), Air-Gap-гейт | MVP-0 | 04 §3, 09 §2–3 |
| MVP-2 | LiteRT-LM: каталог HF, загрузка Range+SHA-256, SAF-импорт, NPU→GPU→CPU, RAM-гейт, бенчмарк | MVP-0 | 04 §4 |
| MVP-3 | `sherpa-onnx`: GigaAM-v4 STT (CTC/RNN-T/Multilingual, VAD, диаризация, «Мой голос»), Piper TTS | MVP-0 | 04 §5–6, 05 §3–4 |
| MVP-4 | Vault (SAF) + `RagEngine` (FTS5 BM25 + vector + RRF) + `VaultIndexWorker` | MVP-0 (БД), MVP-3 (эмбеддинги — допустим stub) | 05 §5–7, 03 §3.5/§4 |
| MVP-5 | `AudioPipelineService` (ForegroundService `microphone`), Opus ring buffer, склейка сессий, автосохранение в Vault | MVP-3, MVP-4 | 05 §1–3, 09 §5 |
| MVP-6 | `AgentOrchestrator` (ReAct) + `DeviceTools` (11 инструментов) + права/подтверждения + стикеры-предложения | MVP-1, MVP-2, MVP-4 | 06 §1–4, 05 §8, 04 §2 |
| MVP-7 | `CompanionBleClient` (GATT server Potsy Link v1) + foreground-сервис | — (сверка с прошивкой `878ca24`) | 08, 09 §7.3 |
| MVP-8 | `DefaultTelephonyGateway` + `PotsyCallScreeningService` + расписание (`ScheduledCallWorker`) + секретарь (база) | MVP-3, MVP-5, MVP-6, MVP-7 | 07 §1–13 |
| v1-1 | Production-репозитории UI (7 шт.) | MVP-4..MVP-8 | 03, 05, 06 |
| v1-2 | Стикеры: извлечение JSON-схемами, accept/decline, «Итоги дня», обещания | MVP-6, v1-1 | 05 §8, 03 §3.2 |
| v1-3 | Телефония полная: SIP-движок (Режим A), секретарь end-to-end, уведомления/действия, handsfree ESP32, Assisted Dialer (суфлёр) | MVP-8, v1-1 | 07 §3–13, 08 |
| v1-4 | MCP-клиент (Streamable HTTP/SSE) + локальный MCP-сервер (loopback, Bearer) | MVP-0, MVP-6 | 06 §5–6 |
| v1-5 | SQLCipher + миграция, бэкап/восстановление, `AudioCleanupWorker`, правила удаления | MVP-4, MVP-5 | 03 §6–7, 09 §4 |
| v1-6 | Приватность/Air-Gap: UI-переключатели (через контракты), `network_log` ротация, политика LAN/loopback, согласие на запись | MVP-1, v1-1 | 09 §2/§6, 04 §2 |
| v1-7 | Производительность/батарея: авто-выгрузка моделей, FPS-замер аватара, Macrobenchmark-базлайн | MVP-2, MVP-3, UI-задачи 0.5–0.6 | 02 §3, 09 §7.3 |
| v1-8 | Финальная сверка docs/тестов/гейтов, отчёт владельцу | все v1-* | 00 §6 |
| v2-1 | OTA прошивки по BLE (`OTA_CTRL` begin/chunk/end) — прошивка + приложение | MVP-7 | 08 |
| v2-2 | Режим C: `PluginTelephonyBridge` (плагин-хук) | v1-3 | 07 §5 |
| v2-3 | Default dialer / `InCallService` + суфлёр | v1-3 | 07 §4.2 |
| v2-4 | Батарея/duty-cycle, релизная подпись, CI (GitHub Actions — только если владелец разрешит) | v1-7 | 00 §6 |

## 1.1. Фактический статус на HEAD релиза `v0.1.0-alpha` (E2–E5 + R2; сверка R3, 2026-12-23)

| ID | Статус | Факт на диске |
|---|---|---|
| MVP-0 | сделано иначе | отдельного `:core:net` нет; `NetworkGate`/`RoomNetworkLogSink`/`BlockedByAirGapException` в `:core:engine-openai`; `:core:prod-support` (E2) |
| MVP-1 | сделано (E1+E2) | `:core:engine-openai` (E1, `cab3c1a`/`402d72d`): `OpenAiLlmProvider`, `OpenAiEmbeddingProvider`, `OpenAiSttProvider`, `OpenAiTtsProvider`, `OpenAiCompatibleClient`, `NetworkGate` (ротация `network_log` до 1000 в E2), `AudioCodecs`/`AudioSources`, 62 `@Test`. `:core:prod-support` (E2, `51ca321`): `ProdAiStore` (`AiProviderConfigStore` на DataStore `potsy_prod_settings` + `SafeStorage`), обёртки `ProdLlmProvider`/`ProdEmbeddingProvider`/`ProdSttProvider`/`ProdTtsProvider`, `ProdModelCatalogRepository`, `ProdAiHubRepository`, `ProdAgentRepository` (Room), `ProdSettingsRepository`, 18 `@Test`; `ProdBindingsModule` переведён на живые реализации, `ProdStubs.kt` удалён |
| MVP-2 | план | LiteRT нет (вне релиза `v0.1.0-alpha`) |
| MVP-3 | план | `sherpa-onnx` нет |
| MVP-4 | план | SAF/RAG prod нет (`ProdVaultRepository` — демо-в-памяти, `ProdRagEngine` — пустой) |
| MVP-5 | сделано (E4) | `PotsyAudioService` (foreground `microphone|connectedDevice`, «Стоп») + `DefaultAudioPipelineService` (`AudioRecord` 16 кГц PCM16, energy-VAD, уровни ≤ 30 Гц, WAV `files/audio/`, `CaptureEvent`), `ProdCaptureSessionStore` (Room + `Transcripts/…`, авто-саммари/стикеры §8.1–8.2 через `SessionSummaryGenerator`), `DefaultVoicePttController` (PTT: `SttProvider` → оркестратор → `TtsProvider` → `AudioTrack`, уровни для аватара), манифест `:core:prod-support` (разрешения + сервис), runtime-запрос `RECORD_AUDIO` по действию пользователя (`MicPermissionGate`/`AndroidMicPermissionGate` + один лаунчер на приложение в `SpatialShell`: PTT с глобальной кнопки дока и «Записать» в Pulse; по выдаче после отменённого жеста запись не стартует, показывается подсказка «удерживайте кнопку микрофона»; отказ → пользовательский текст без старта записи), UI-триггер захвата «Записать»/«Стоп» в Pulse (`PulseViewModel.onToggleCapture` → `startCapture/stopCapture`), 40+ `@Test` в `prod-support/audio`, `feature/core-agent`, `feature/pulse`, `app` (`SpatialShellVoiceNoticeTest`); Opus-кодек, BT/ESP32-захват, арбитраж единственного владельца микрофона, `AudioCleanupWorker` — нет |
| MVP-6 | частично (E3) | `RoutingLlmProvider` + `DefaultAgentOrchestrator` (ReAct/tool calling, подтверждения, трейсы, артефакты, звонок-предпросмотр) + `DefaultDeviceTools`/`ProdToolDefinitions`/`PermissionResolver` готовы; генерация стикеров/саммари промптами §8, `STICKER_ALERT` и `ProdMcpClient` (MCP) — позже |
| MVP-7 | сделано (E5) | `PotsyBleTransport`/`AndroidPotsyBleTransport`, `PotsyLinkSession`, `PotsyGattSpec`, `PairingMachine`, `NotifyPump`, `CallActionHandler`, `BlePermissionChecker`; `ProdCompanionBleClient` заменён реальным GATT server (реклама `Potsy`, 7 характеристик, CCCD, pairing passkey + `PAIR_HELLO/ACCEPT/REJECT`, `PING/PONG`, `TIME_SYNC`, `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`CALL_STATE`/`CALL_ACTION`/`OTA_CTRL`, чанки ≤ MTU-3), 42 `@Test`; прошивка Potsy Link v1 готова (`release/firmware`); живое спаривание с кубиком на железе не проверялось |
| MVP-8 | частично | `:feature:telephony` + `AndroidTelephonyGateway`/`ProductionTelephonyRepository` (Режим B: CallScreening, CallLog/Contacts, WorkManager-расписание, секретарь, маршруты аудио, уведомления, `ScheduledCallWorker`; миграция 1→2 с `scheduled_calls`); Режим A/`SipCallEngine`, `CallSummaryWorker`, `ScheduledCallReceiver`, `blocked_air_gap` — нет |
| v1-1 | частично | живые: `ProdSettingsRepository`, `ProdAiHubRepository`, `ProdAgentRepository`, `ProductionTelephonyRepository`, обёртки `ProdPulseRepository`/`ProdStickerRepository` (демо-в-памяти), `ProdCompanionRepository` (над безопасным BLE-клиентом); персистентность Pulse/Sticker — после E4 |
| v1-2..v1-8, v2-* | план | — |

Гейты на `74b509a`: `assembleDemoDebug`/`assembleProdDebug`/`testDemoDebugUnitTest` (258 tests)
— зелёные (ревью `t_ee0e0b0f`); `:core:database:connectedDebugAndroidTest` — 5/5; прошивка
`ctest` 7/7, `pio run` ×2 SUCCESS. На `51ca321` unit-тестов **276** (258 + 18 в
`:core:prod-support`); результат прогона E2 — см. docs/00 §2.1 и `docs/reviews/DOCS_ALIGNMENT.md`.

## 2. MVP (M1a) — «локальное ядро работает на устройстве»

### MVP-0. Каркас движков и DI — ~0.5–1 день
**Что:** модули `:core:net` (фабрика HTTP-клиентов + `NetworkGate`-интерфейс) — на HEAD функции
сети реализованы в `:core:engine-openai` (`NetworkGate` + `RoomNetworkLogSink`), а не в `:core:net`,
пустые/каркасные `:core:engine-openai`, `:core:engine-litert`, `:core:engine-sherpa`,
`:core:agent`, `:core:mcp`, `:core:vault`, `:core:audio`, `:core:telephony` (можно
объединять/дробить, но зависимости — от `:core:contracts/:core:model/:core:common/
:core:security/:core:database`); `ProdBindingsModule` без изменений поведения (стабы
остаются); Hilt-модули провайдеров токенов (timeouts, dispatchers, `ClockProvider`).
**DoD:** `assembleDemoDebug`/`assembleProdDebug`/`testDemoDebugUnitTest` зелёные; новых
тестов не меньше 70; demo-поведение не изменилось; в `libs.versions.toml` нет ненужных
зависимостей (только по факту подключения в следующих задачах).

### MVP-1. Сеть и OpenAI-compatible адаптеры — ~4–6 дней
**Что (docs/04 §3, docs/09 §2):**
- `NetworkGate` (в `:core:engine-openai`; в OkHttp-клиенте `OpenAiCompatibleClient` через
  `ensureAllowed` до `newCall` + ручной 3xx-цикл) — Air-Gap/профиль/policy LAN-loopback — +
  запись `network_log` (`NetworkLogSink` в БД) + `BlockedByAirGapException`; редакция query/headers
  через `SecretRedactor`; `logic`-уровень без Android (тестируемый). **Сделано в E1 для
  OpenAI-клиента**; остальным клиентам (HF, MCP, веб-поиск) — предстоит.
- `OpenAiCompatibleLlmProvider : LlmProvider`: `streamChat` SSE (`content` → `Token`,
  `tool_calls` по `index` → `ToolCallRequest`, `finish_reason`/`[DONE]` → `Done(usageTokens)`,
  ошибки → `Error`), отмена закрывает соединение; `testConnection`, `listModels`
  (`/v1/models`); `Authorization: Bearer` из `SafeStorage`; кастомные `headers`, `timeoutSec`.
- `OpenAiEmbeddingProvider` (`/v1/embeddings`), `OpenAiSttProvider` (multipart
  `/v1/audio/transcriptions`, сегменты → `SttEvent.Final/Diarized`), `OpenAiTtsProvider`
  (`/v1/audio/speech`, PCM/opus-поток → `AudioChunk`), `openAiModels` для каталога.
- Ключи: чтение из `SafeStorage` (`provider.<id>.apiKey` — ключ зафиксировать в docs/09 §3);
  `LlmProviderConfig.apiKey` не логировать.
- `RoutingLlmProvider`/обёртки (Air-Gap/профиль/fallback по `RoutingPolicy` и
  `PrivacySettings.allowCloudFallback`; при `profile == AIR_GAP` — `AgentSource.LOCAL`/ошибка
  «локальная модель не установлена»).
**Тесты:** MockWebServer-набор (см. docs/04 §9, docs/09 §7.3) + Air-Gap `requestCount == 0` +
`ConfigExporter` round-trip.
**DoD:** адаптеры подключены в prod, стабы `ProdLlmProvider`/`ProdEmbeddingProvider`/
`ProdSttProvider`/`ProdTtsProvider` удалены (или обёрнуты роутером), demo не затронут;
гейты зелёные; в отчёте — число тестов и что не проверено (реальные провайдеры).

### MVP-2. LiteRT-LM — ~4–6 дней
**Что (docs/04 §4):** `LiteRtLlmProvider` (поток токенов, tool calling при `supportsTools`,
context trim), `LiteRtModelManager`/`DefaultModelCatalogRepository`-часть (`liteRtCatalog`
через HF API с кэшем/локальным fallback в Air-Gap, `downloadLiteRt` с Range/206/докачкой,
`.part`, SHA-256 проверка, `pauseDownload`, `installedModels`, `deleteModel`,
`downloadStates`), SAF-импорт `importLocalModel` (стрим в `files/models/litert`), RAM-гейт
(`ramRequiredMb` + запас; понятная ошибка), бэкенд `Auto: NPU→GPU→CPU` (сохранять выбранный),
авто-выгрузка по простою/`onTrimMemory`, `runBenchmark` (`BenchmarkResult`: TTFT, tok/s, RAM,
backend).
**Тесты:** загрузчик (фейковый HTTP/Range/SHA-mismatch/пауза/удаление/место), RAM-гейт (фейк
`MemoryInfo`), парсер каталога HF (фикстуры JSON), бенчмарк-структура; инструментально — на
маленькой `.litertlm`-фикстуре (если есть/или по инструкции владельцу) без сети.
**DoD:** `ProdModelCatalogRepository` заменён/обёрнут; prod-сборка с `litertlm-android` зелёная;
демо по-прежнему на моках; в отчёте — размер APK/влияние, что не проверено на устройстве.

### MVP-3. `sherpa-onnx`: GigaAM-v4 STT + Piper TTS — ~5–7 дней
**Что (docs/04 §5–6):** `SherpaSttProvider` (CTC E2E int8 потоково, RNN-T int8 для
`transcribeFile`/перетранскрибации, опц. Multilingual v2; `Partial/Final/Diarized/Error`),
`Vad`-сегментация по `VadSettings`/`SttSettings`, `SpeakerEmbeddingEngine` (кластеризация
1–4 спикера, «Мой голос» — образец в настройках, эталон в `speaker_profiles`/`embeddings`
ownerType `speaker` — план миграции), каталог/загрузка GigaAM (`gigaAmCatalog`,
`downloadGigaAm`, SHA-256, пути `files/models/gigaam/<id>/`), `SherpaTtsProvider` (Piper:
`piperCatalog(lang, quality)`, `downloadPiper`, `synthesize` по фразам с паузами/`speed`,
`preview`, мультиспикер `speaker_id`, `AudioChunk` PCM 16-bit LE).
**Тесты:** unit — каталоги/фильтры, параметры, маппинг событий, ресемплинг (чистый код);
инструментально — на фикстурах WAV/Opus (`androidTest/assets`) непустой текст/непустой PCM
(если модели-фикстуры слишком велики — тесты-заглушки с проверкой ошибок «модель не
установлена» + ручная проверка владельцем). **Не** скачивать модели в тестах из сети.
**DoD:** стабы STT/TTS заменены; `assembleProdDebug` с AAR sherpa-onnx зелёный; в отчёте —
размеры моделей/пути, что проверено на фикстурах и что оставлено владельцу.

### MVP-4. Vault (SAF) + гибридный RAG — ~5–7 дней
**Что (docs/05 §5–7, docs/03 §3.5/§4):** `DefaultVaultRepository : VaultRepository`:
`connectTree` (SAF `ACTION_OPEN_DOCUMENT_TREE`, persistable permission), обход 7 папок,
парсинг/сериализация MD+YAML frontmatter (как `MockVaultRepository.parseDocument`),
`[[wikilinks]]` → `vault_edges`, CRUD (create/rename/delete/write), наблюдение внешних
изменений (`ContentObserver`/`updatedAt`+хэш), конфликтные копии `<name>.conflict-…md`,
индексация `vault_nodes` + `FtsIndex` + `embeddings`; `DefaultRagEngine`: BM25 (FTS5) +
vector (косинус по `embeddings`) + RRF (`K=60`, нормализация score, `source` fts/vector/
hybrid), `SearchMode` (HYBRID/FULL_TEXT/VECTOR/TITLE), `IndexStatus` с прогрессом,
`indexVault(): Int`, переиндексация при смене модели (`EmbeddingDao.clear()`); `VaultIndexWorker`
(WorkManager, локально); реальные `EmbeddingProvider`-эмбеддинги — из MVP-1/MVP-2/локальной
модели (до готовности — фиксированный провайдер/dimension 64/384 с пометкой в docs/05).
**Тесты:** RRF-математика (ранги/веса/нормализация), `SearchMode`, конфликты (фейковый SAF/
`DocumentFile`), фронтматтер (реальные фикстуры `VaultFixtures`), FTS/эмбеддинги
(unit + `connectedDebugAndroidTest` при новых таблицах).
**DoD:** `ProdVaultRepository`/`ProdRagEngine` заменены; гейты; в отчёте — что проверено на
SAF-дереве (Robolectric/эмулятор с папкой) и ограничения.

### MVP-5. `AudioPipelineService` (foreground) — ~4–6 дней
**Что (docs/05 §1–3, docs/09 §5):** `PotsyAudioService : Service` (`microphone` +
`connectedDevice` типы, уведомление с «Стоп», start только по действию, корректный
`startForeground`/`stopForeground`, освобождение `AudioRecord`/кодека/WakeLock);
`DefaultAudioPipelineService : AudioPipelineService`: маршруты `PHONE`/`BT`/`ESP32`
(uplink Opus от BLE — через MVP-7-интерфейс/заглушку), PCM 16 кГц, VAD, Opus-энкодер
60 мс/16 кГц/24–32 кбит/с VBR VOICE complexity 5 loss 10%, ring buffer последних N сек,
Ogg/Opus-файл `files/audio/<sessionId>.opus`, склейка сессий, `CaptureEvent` в порядке
мока (`Started→Level*→Segment*→VaultSaved→Stopped`), `AudioLevelBus` ≤ 30 Гц; сохранение
транскрипта в Vault (`Transcripts/…`) и авто-саммари (через MVP-6/LLM-конвейер или
отложенный триггер); `AudioCleanupWorker` (автоудаление по `autoDeleteAudioDays`).
**Тесты:** unit — буфер/склейка/VAD-логика (на синтетических PCM), формат Opus-заголовка,
автоудаление (фейковый `ClockProvider`); инструментально — сервис стартует/останавливается
на эмуляторе (разрешение `RECORD_AUDIO` через `GrantPermissionRule`), событие
`VaultSaved`; ручное — реальный микрофон (владелец/песочница эмулятора).
**DoD:** `ProdAudioPipelineService` заменён; манифест-компоненты (если ещё не добавлены
первым агентом — добавить сервис/разрешения, согласовать с docs/09 §5); гейты; отчёт.

### MVP-6. Оркестратор и инструменты — ~5–7 дней
**Что (docs/06, docs/05 §8):** `DefaultAgentOrchestrator` (ReAct-цикл §2.3: контекст+чипы+top-5
RAG, `ToolCallRequest`→права→подтверждения→выполнение→цикл, `MAX_STEPS=6`,
`askAbout`, `confirmTool`, `cancelTurn`, `activeProfile`), `DefaultDeviceTools` (11
инструментов: `search_transcripts`,`vault_search`,`vault_read_note`,
`calendar_find_free_slots`,`calendar_create_event`,`contacts_search`,`tasks_create`,
`phone_prepare_call`,`web_search`,`companion_ping`,`artifact_create` + план-инструменты §4:
`stickers_list`/`sticker_accept`/`promises_list`/`get_transcript`/`vault_write_note`/
`contacts_create`/`companion_notify`/`call_history` — по мере необходимости, с
синхронизацией docs/06), `PermissionResolver` + права из Settings (дефолты
`SystemFixtures.defaultPermissions`, инвариант «звонки всегда `ASK`»), JSON-схемы/валидация,
лимиты/таймауты, Air-Gap-блокировка `web_search`/внешних MCP, сохранение `ToolTrace`/чата
(таблицы `chat_messages`/`tool_calls` — уже есть, docs/03 §3.3; `agent_turns` — миграция при
необходимости), система промптов 8.1–8.4 (`MeetingSummary`, стикеры, `DailyDigest`,
обещания) с валидацией JSON-схем и повтором, генерация стикеров после записи/звонка +
`STICKER_ALERT` на компаньон, `phone_prepare_call`→`PendingConfirmation`/`CallPreview`→
`confirmTool`→`TelephonyGateway` (MVP-8).
**Тесты:** docs/06 §7 (все сценарии на mock-LLM/фейковых провайдерах), JSON-схемы
(валидные/невалидные/повтор/отказ), `PermissionResolver` таблица, `DeviceTools` по каждому
инструменту, Air-Gap, `CallPreview`/подтверждение, стикеры.
**DoD:** `ProdAgentOrchestrator`/`ProdDeviceTools` заменены; мок-эталон не изменён (или
изменён синхронно с контрактом); гейты; отчёт.

### MVP-7. `CompanionBleClient` (GATT server Potsy Link v1) — ~4–6 дней
**Что (docs/08, прошивка `572d30e`/`878ca24`):** `PotsyBleServerService` (foreground тип
`connectedDevice`) + `DefaultCompanionBleClient : CompanionBleClient`: GATT server-периферия,
реклама с именем `Potsy` и service UUID `7f3a1c20-…-5e01`, 7 характеристик (6 CCCD:
`AUDIO_DOWN`, `CTRL`, `UI`, `CHAT`, `STICKER`, `OTA` + `AUDIO_UPLINK` — по `PotsyGatt`),
MTU 247, фрейминг `BleFrameCodec` (`[len u16le]` для JSON, аудио — сырое, чанкование
≤ MTU-3), audio Opus 60 мс 16 кГц uplink/24 кГц downlink, pair: bond SC passkey (DISPLAY_ONLY)
`PotsyGatt.Opcodes.PAIR_HELLO/PAIR_ACCEPT/PAIR_REJECT` (и `BleFrames` для JSON-фреймов), реконнект backoff 4–60 с, `UI_STATE` при смене
состояния/экрана, `CHAT_STREAM`/`STICKER_ALERT`/`CALL_STATE`, PTT (`PTT_STATE`),
`CompanionRepository`-совместимые статусы (`CompanionLinkState`, батарея, RSSI, версия
прошивки — из `HELLO`/info), пересылка `OTA_CTRL` (v1 info/reboot; v2 OTA begin/chunk/end).
**Тесты:** unit — кодеки/фрейминг/машина состояний pairing/реконнект (на фикстурах
`BleFrames`, `DeviceLinkTest` — эталон); инструментально — если фейковый BLE-стек
доступен (Robolectric тени/GATT-моки) проверять контракт методов; реальные платы — только
с разрешения владельца (прошивка не запускается на хосте; не прошивать без команды).
**DoD:** `ProdCompanionBleClient` заменён; `assembleProdDebug` зелёный (BLE-разрешения в
манифесте по docs/09 §5); в отчёте явно перечислить, что проверено на хосте/эмуляторе, и
что требует железа.

### MVP-8. Телефония: база (шлюз, скрининг, расписание, секретарь) — ~5–7 дней
**Что (docs/07):** `DefaultTelephonyGateway` (Room `call_sessions`/`call_transcript_segments`,
`SafeStorage` для SIP, семантика `MockTelephonyGateway`, state machine §6); `PotsyCallScreeningService`
(+ `RoleManager`, `ScreeningDecision`, правила blacklist/contacts/busy, `CallResponse`);
`ScheduledCallWorker` + `ScheduledCallReceiver`/`AlarmManager` + `scheduled_calls` (миграция
БД, docs/03 §5.4) + `repeatRule`; `CallAgentDialog` (сценарий исходящего/секретаря на
мок-LLM/реальных локальных провайдерах, TTS/STT), `call_sessions` саммари/стикеры после
звонка, `PotsyNotificationChannels`/`TelephonyActionReceiver` (Ответить/Перезвонить/
Отклонить/Стоп), уведомления на ESP32 (`CALL_STATE`/`STICKER_ALERT`/`UI_STATE` через MVP-7);
Режим A — базовый транспортный интерфейс `SipCallEngine` (в MVP допустима заглушка/
локальный тестовый транспорт + полная интеграция стека в v1-3), `handsfree` маршрут
`ESP32_HANDSFREE` ↔ `PHONE_MIC` (с деградацией при потере BLE); `SIM_SCREENING` исходящий
через `ACTION_CALL`/`ACTION_DIAL`; `PLUGIN` → `AppResult.Error("Режим «Плагин» не подключён")`.
**Тесты:** docs/07 §13 п.1–7 (unit/Robolectric/WorkManagerTestInitHelper), без реальных
звонков; ручные (владелец) — SIP/звонки/ESP32-handsfree.
**DoD:** `AndroidTelephonyGateway`/`ProductionTelephonyRepository` (было `ProdTelephonyGateway`-стаб) заменены; манифест/разрешения/роли/каналы добавлены (или
сверены с задачами первого агента 0.7 — единый набор в `AndroidManifest.xml`, не дублировать);
гейты; отчёт.

**Итог MVP:** все стабы `Prod*` (кроме Режима C и OTA-частей) заменены реальными
реализациями; demo-флейвор работает на моках; prod-сборка запускается на устройстве и
выполняет локальный сценарий (модель→транскрипт→Vault→RAG→агент→инструменты→компаньон).

## 3. v1 (M1b) — «полный продукт v1»

### v1-1. Production-репозитории UI (7 шт.) — ~3–5 дней
`PulseRepository`, `StickerRepository`, `AgentRepository`, `AiHubRepository`,
`CompanionRepository`, `TelephonyRepository`, `SettingsRepository` поверх Room/DataStore/
контрактов (docs/01 §5, docs/00 §5). UI-модели/сигнатуры — как в `:core:contracts`
(`UiRepositories.kt`), не менять без согласования. Тесты — `RepositoriesTest`-аналог на
реальных DAO (Robolectric/in-memory Room + FTS не тестируется в in-memory — docs/03).
**DoD:** prod-биндинги репозиториев; переходы между экранами не падают; гейты.

### v1-2. Стикеры, «Итоги дня», обещания — ~4–6 дней
Реализация docs/05 §8.2–8.4 end-to-end: извлечение из транскрипта (background LLM, строгие
JSON-схемы, повтор/отказ), сохранение `Sticker`/`TaskItem`/`PromiseItem`/`CalendarEventDraft`/
`CallDraft`/`QuoteCard`/`Contact`, `accept/decline/archive`: `TASK`→`Tasks/…md`+`tasks`,
`CALENDAR_EVENT`→`CalendarContract`, `NOTE_IDEA`→`Ideas/…md`, `CONTACT`→`ContactsContract`/
связка со спикером, `PROMISE`→`Promises/…md`+`promises`, `CALL_DRAFT`→`phone_prepare_call`+
подтверждение, `QUOTE`→дайджест; «Итоги дня» (`daily_digests` + `Daily/YYYY-MM-DD.md`, числа
считает код, не LLM); «Держу слово» (чекбокс → `PromiseDao.setFulfilled` + обновление MD);
`STICKER_ALERT` на ESP32.
**Тесты:** JSON-схемы (валид/невалид/повтор), маппинг каждого типа стикера, accept/decline
в Vault/календарь/контакты (фейки), дайджест (числа из БД), обещания. **DoD:** гейты,
обновление docs/05 при отклонениях.

### v1-3. Телефония полная — ~6–10 дней
SIP-стек (Режим A: реальный `SipCallEngine` — PJSIP/Linphone/WebRTC+SIP-шлюз по итогам
tech-исследования; аудио-конвейер SIP↔Opus, 16/24 кГц, полный дуплекс, AEC, barge-in,
latency-бюджет по docs/07 §9), секретарь end-to-end (автоответ, сценарий, лимит
`maxDurationSec`, саммари, стикеры, Vault, уведомления на телефон/ESP32), handsfree ESP32 ↔
телефон/BT с деградацией, расписание с уведомлениями/статусами, Assisted Dialer (суфлёр),
Режим B без обещаний SIM-аудио; `callLog()` с проекцией `call_sessions`; согласие на запись/
раскрытие ИИ; `CallSummaryWorker`.
**Тесты:** расширенные docs/07 §13 (fake-транспорт SIP, полный сценарий секретаря на
mock-LLM, расписание, уведомления/действия Robolectric); ручные — владелец (реальный SIP,
звонок, ESP32 handsfree). **DoD:** гейты, ADR по выбору стека, что не проверялось вживую.

### v1-4. MCP-клиент и локальный MCP-сервер — ~4–6 дней
`DefaultMcpClient` (Streamable HTTP: POST/SSE, `Mcp-Session-Id`, `initialize`/`tools/list`
с курсорами/`tools/call`, ошибки/таймауты/reconnect; SSE-транспорт legacy), `McpServerRepository`
(CRUD в `mcp_servers`, секретные заголовки в `SafeStorage`, экспорт без секретов), включение
MCP-инструментов в оркестратор с префиксом `<server.id>__<tool>`, Air-Gap-блок внешних MCP,
local MCP server (loopback, порт `localMcpPort`, Bearer-токен, read-only инструменты,
`/mcp` JSON-RPC, health, лимиты/rate-limit, тумблер в Settings), UI-контракты уже есть
(`SettingsRepository.mcpServers/mcpStatus`).
**Тесты:** docs/06 §7 п.3–4 (MockWebServer, локальный сервер на loopback, 401/лимиты).
**DoD:** стаб `ProdMcpClient` заменён; гейты.

### v1-5. SQLCipher, бэкап, очистка аудио — ~3–5 дней
SQLCipher-интеграция (docs/03 §6, docs/09 §4.1): passphrase в Keystore-обёртке, миграция
открытой БД → шифрованной (с проверкой целостности, без потери данных; FTS5 работает),
`PrivacySettings.encryptDatabase`; экспорт/импорт шифрованного бэкапа БД с проверкой
целостности и миграциями (docs/03 §7); `AudioCleanupWorker` по `autoDeleteAudioDays`
+ удаление `.part`/моделей; «удалить все данные».
**Тесты:** миграция открытая→шифрованная (instrumented), FTS5 на шифрованной БД,
бэкап round-trip (повреждённый файл → ошибка), очистка по времени (fake clock). **DoD:**
гейты (+ `connectedDebugAndroidTest`), влияние на размер APK/time в отчёте.

### v1-6. Приватность и Air-Gap (UI и политика) — ~2–3 дня
Довести сквозную политику: переключатель Air-Gap (через `SettingsRepository.setAirGap`),
индикаторы в UI (контракты уже есть? если нужны новые поля — согласовать), ротация
`network_log` (≤ 1000), политика LAN/loopback (docs/09 §2), согласие на запись звонков
(экран/настройка), `shareDiagnostics=false` (никакой отправки), аудит манифеста
(`exported`, permissions, `allowBackup=false`, cleartext), `dataExtractionRules`.
**Тесты:** Air-Gap end-to-end на всех адаптерах (requestCount==0), `network_log` ротация,
манифест-чек (unit/Robolectric). **DoD:** гейты; чек-лист docs/09 §8 заполнен в отчёте.

### v1-7. Производительность и батарея — ~3–4 дня
Авто-выгрузка моделей по простою/`onTrimMemory`/low battery, `ParticleBudget` адаптация
(проверить с UI-командой), FPS-замер аватара по docs/09 §7.3 (p50/p90/p99/jank, 7 состояний,
Medium-бюджет; при провале — оптимизация/бюджет), Macrobenchmark-базлайн холодного старта и
навигации (если применимо), профилирование RAG-запроса/индексации.
**DoD:** числа в отчёте (устройство/AVD/API, fps/frame time, cold start), гейты.

### v1-8. Финальная сверка — ~1–2 дня
Прогон всех гейтов на чистой копии, сверка docs (03–10) с кодом (имена/классы/таблицы/
разрешения), полный чек-лист docs/00 §6, отчёт владельцу (статус, коммиты, числа, что
осталось/не проверено на железе/реальных API), список открытых вопросов и предложений в v2.

## 4. v2 (M2) — после приёмки v1

- **v2-1. OTA прошивки по BLE:** приложение (`OTA_CTRL` begin/chunk/end, CRC/SHA, прогресс,
  откат) + прошивка (приём в раздел OTA, перезагрузка, подтверждение); тесты host/фрейминг;
  на железе — только с разрешения владельца.
- **v2-2. Режим C:** `PluginTelephonyBridge`/интерфейс плагина (после согласования правки
  `:core:contracts`), документация для плагинов; не обещать конкретных интеграций.
- **v2-3. Default dialer / `InCallService` + суфлёр:** полноценный экран SIM-звонка, роль
  `ROLE_DIALER`, подсказки-скрипт; честные ограничения аудио.
- **v2-4. Оптимизация/релиз:** duty-cycle BLE/батареи, тонкая настройка аватара, релизная
  подпись, CI (только по разрешению владельца; GitHub Actions — если владелец включит),
  Play-политики (роли/foreground/full-screen), финальный аудит приватности.

## 5. Как отчитываться (шаблон для каждой задачи)

```
Статус: DONE | BLOCKED (причина)
Задача: MVP-N / v1-N ...
Коммит(ы): <hash> <message> (локально, не запушено)
Файлы: список новых/изменённых (пути от корня репо)
Гейты:
  ./gradlew assembleDemoDebug → BUILD SUCCESSFUL; APK <path> <bytes>
  ./gradlew assembleProdDebug → BUILD SUCCESSFUL
  ./gradlew testDemoDebugUnitTest → N тестов, 0 failures/errors/skipped (по модулям)
  :core:database:connectedDebugAndroidTest → M/M (AVD/API), если применимо
  (прошивка: ctest X/X, hg_core_tests N, pio run ×2 SUCCESS, RAM/Flash)
Проверено: <что реально прогнано/наблюдалось>
Не проверено: <hardware/real API/платная генерация — почему и как проверит владелец>
Решения/отклонения от docs: <что и почему, какие docs обновлены>
Открытые вопросы/риски: ...
```

## 6. Anti-scope (чего второй агент не делает без отдельной задачи/разрешения)

- Не меняет `feature/*`, `:core:designsystem` и UI-компоненты первого агента; не ломает
  demo-флейвор (`MockContractsModule`) и контрактные тесты `:core:mock`.
- Не прошивает платы, не подключается к реальным BLE-устройствам/телефонам, не выполняет
  реальных звонков и не вызывает реальные API провайдеров (платные/бесплатные) — только
  владелец вручную.
- Не коммитит секреты, ключи, токены, ПДн, реальные номера/транскрипты; не пушит без
  указания.
- Не меняет существующие миграции БД (`MIGRATION_1_2` уже применена и валидируется
  `Migration1To2Test`; D-1 закрыт в R2 — `pinned` удалён из миграции и `2.json`, `docs/03`);
  не отключает/не подменяет `Fts5Callback`/
  `BundledSQLiteDriver` (FTS5 на устройстве проверен — 5/5).
- Не обещает в UI/доках невозможного платформой (захват SIM-аудио, фоновая запись без
  foreground-уведомления, точные алармы без разрешения и т.п.) — формулировки из docs/07 §2
  и docs/09.