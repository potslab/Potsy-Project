# D2 — Сверка `docs/` с кодом (Android + firmware)

- Задача: `t_c8e077a8` (D2), исполнитель @pifiya, 2026-12-22.
- Репозиторий: `/home/al/code/potsy`, ветка `main`.
- HEAD на момент сверки: **`51ca321`** («E2: prod-хранилище настроек и AI Hub на реальных
  провайдерах, история чата в Room»). В ходе работы HEAD сдвинулся с `74b509a`
  («K4 rework») на `51ca321` — документы сверены заново на `51ca321`; отличия E2 учтены.
- Код не переписывался: правки только в `docs/` и этот отчёт.
- Правило владельца соблюдено: реальные вызовы провайдеров/платные генерации не выполнялись,
  платы не прошивались.

## 1. Автоматические проверки (команда → результат)

Все команды выполнялись из корня репозитория; код — на `HEAD` (`git grep … HEAD`), артефакты —
на диске (`ls -l`, `sha256sum -c`, XML-отчёты тестов).

| Проверка | Команда | Результат |
|---|---|---|
| Версия схемы БД | `git grep -n "const val VERSION" HEAD -- android/core/database/.../PotsyDatabase.kt` | `VERSION = 2` (строка 109) |
| Число сущностей Room | `git grep -c '@Entity' HEAD -- 'android/core/database/src/main/kotlin/**/entity/*.kt'` (сумма) | **17** |
| Число DAO-аксессоров | `git grep -c 'abstract fun .*Dao()' HEAD -- .../PotsyDatabase.kt` | **15** (вкл. `scheduledCallDao`) |
| Экспортированные схемы | `git ls-tree --name-only HEAD android/core/database/schemas/com.potslab.potsy.core.database.PotsyDatabase/` | `1.json`, `2.json`; 2.json — 17 таблиц, identityHash `a4cf6fd2339343f9015c542f1aab9388`; 1.json — 16 таблиц, `b0b0d251e7461f4a473f2bb66ec802e9` |
| Колонка `pinned` (дефект D-1) | `git grep -n 'pinned' HEAD -- .../database/entity .../schemas` | **ABSENT** в `RecordingSessionEntity` и в `2.json`; есть только в `PotsyMigrations.MIGRATION_1_2` и KDoc `PotsyDatabase` |
| Unit-тесты (grep) | `git grep -c '@Test' HEAD -- 'android/**/src/test/**/*.kt'` (сумма) | **276** (на `74b509a` было 258; E2 добавил 18) |
| Unit-тесты (факт прогона) | разбор XML `android/*/*/build/test-results/*/TEST-*.xml` (49 файлов) | **276 tests / 0 fail / 0 err / 0 skip**: engine-openai 62, telephony 47, mock 42, designsystem 42, prod-support 18, model 12, database 10, common 6, security 2, ai-hub 5, companion 4, core-agent 8, pulse 5, settings 4, stickers 4, vault 5 |
| Instrumented-тесты | `git grep -c '@Test' HEAD -- 'android/**/src/androidTest/**/*.kt'` | 5 (`FtsIndexInstrumentedTest` 3, `Migration1To2Test` 2); прогон 5/5 на `74b509a`, на `51ca321` не перезапускались (БД не менялась) |
| Gradle-гейты | `cd android && ./gradlew --offline assembleProdDebug testDemoDebugUnitTest` | `BUILD SUCCESSFUL` (455 tasks up-to-date после сборки E2) |
| APK | `ls -l android/app/build/outputs/apk/*/debug/*.apk` | demo `app-demo-debug.apk` **20 252 585 Б**, prod `app-prod-debug.apk` **20 966 482 Б** |
| Модули | `git grep -c '^include(' HEAD -- android/settings.gradle.kts` | **18** (`:app` + 9 `:core:*` вкл. `:core:prod-support` + 8 `:feature:*`) |
| Связка движков в prod | `git grep -n 'engine-openai\|prod-support' HEAD -- android/app/build.gradle.kts` | `prodImplementation(":core:engine-openai")`, `prodImplementation(":core:prod-support")` |
| Prod-биндинги | `git show HEAD:.../ProdBindingsModule.kt \| grep -c '@Provides'` / `'@Binds'` | **26 `@Provides`**, **0 `@Binds`**; `ProdStubs.kt` в `app/src/prod` отсутствует (удалён в `51ca321`) |
| Prod-support: классы | `git grep -n '^class Prod' HEAD -- android/core/prod-support/src/main` | 19 классов: `ProdAgentRepository`, `ProdAiHubRepository`, `ProdAiStore`, `ProdPulseRepository`, `ProdStickerRepository`, `ProdAgentOrchestrator`, `ProdRagEngine`, `ProdAudioPipelineService`, `ProdMcpClient`, `ProdDeviceTools`, `ProdCompanionBleClient`, `ProdCompanionRepository`, `ProdLlmProvider`, `ProdEmbeddingProvider`, `ProdSttProvider`, `ProdTtsProvider`, `ProdModelCatalogRepository`, `ProdSettingsRepository`, `ProdVaultRepository` |
| Prod-support: тесты | `git grep -c '@Test' HEAD -- 'android/core/prod-support/src/test/**/*.kt'` | 18: `ProdAiHubRepositoryTest` 9, `ProdSettingsRepositoryTest` 5, `ProdAgentRepositoryTest` 2, `ProdSafetyTest` 2 |
| OpenAi-классы | `git grep -n '^class OpenAi' HEAD -- android/core/engine-openai/src/main` | `OpenAiCompatibleClient`, `OpenAiLlmProvider`, `OpenAiEmbeddingProvider`, `OpenAiSttProvider`, `OpenAiTtsProvider` (+ исключения `OpenAiHttpException`/`OpenAiConfigurationException`/`OpenAiParseException`) |
| Манифест `:app` | `git show HEAD:android/app/src/main/AndroidManifest.xml` | `INTERNET`, `usesCleartextTraffic="true"`, `allowBackup="false"`, `MainActivity` |
| Манифест `:feature:telephony` | `git grep -n 'CallScreeningService\|foregroundServiceType\|TelephonyActionReceiver\|uses-permission' HEAD -- android/feature/telephony/src/main/AndroidManifest.xml` | 10 разрешений (READ_CALL_LOG, READ_CONTACTS, READ_PHONE_STATE, CALL_PHONE, READ_CALENDAR, POST_NOTIFICATIONS, USE_FULL_SCREEN_INTENT, RECORD_AUDIO, FOREGROUND_SERVICE, FOREGROUND_SERVICE_MICROPHONE); `PotsyCallScreeningService` (фильтр `android.telecom.CallScreeningService`), `PotsyCallForegroundService` (`foregroundServiceType="microphone"`), `TelephonyActionReceiver` |
| UUID/опкоды BLE | `git grep -n '7f3a1c20-' HEAD -- android/core/model/.../PotsyGatt.kt` и `.../hg/potsy_link.hpp` | 8 UUID (`…5e01`–`…5e08`) совпадают 1:1 (Android ↔ firmware); опкодов по 11 в обоих (`PotsyGatt.Opcodes` ↔ `enum Opcode`), включая `PAIR_REJECT = 0x32`, `ACK = 0x7F` |
| JSON BLE (`docs/08` §4.3) | `grep` по `core/src/potsy_link.cpp`/`potsy_app.cpp` | ключи `screen/avatar/link/battery/fw/clock/title/subtitle/badge`, `t/text/source/name/status/ms/message`, `id/type/title/subtitle/confidence/actions/action`, `cmd/info_result/fw/slot/free/reboot/error/reason=ota_not_supported` — совпадают с `docs/08` §4.3 |
| Версия прошивки | `git grep -n '0.1.0' -- PotsyGatt.kt potsy_link.hpp` | `PotsyGatt.FIRMWARE_VERSION = "0.1.0"` = `kFirmwareVersion` |
| Артефакты прошивки | `cd release/firmware && sha256sum -c SHA256SUMS.firmware` | `potsy-xiaozhi-cube-154-merged.bin: OK` (1 072 816 Б), `potsy-zhengchen-154-merged.bin: OK` (1 076 416 Б) |
| Юнит-бины прошивки | `ls -l firmware/sdk/firmware/esp32/.pio/build/*/firmware.bin` | 941 744 Б / 945 344 Б (46.4% / 46.5% слота `0x1f0000`) |
| Сборка прошивки/merged | `ls firmware/sdk/firmware/esp32/tools/make_merged.py` | присутствует; README-команды `python3 tools/make_merged.py <env>` ведут к `release/firmware/potsy-<env>-merged.bin` |
| Контракт `SttProvider` | `git grep -n 'SttEvent\|TranscribeEvent' HEAD -- .../contracts/Providers.kt` | только `Flow<SttEvent>` (строки 13, 44, 49); `TranscribeEvent` в коде отсутствует |
| Модуль `:core:net` | `git grep -n 'core:net' HEAD -- android/settings.gradle.kts android/app/build.gradle.kts` | ABSENT (сеть — `NetworkGate` в `:core:engine-openai`) |
| Несуществующие имена из ранних доков | `git grep -l 'VaultSearchScreen\|ActiveCallViewModel\|PotsyNavController\|PotsyRootViewModel' HEAD -- android` | ABSENT (упоминания в доках исправлены ранее) |
| Все CamelCase-идентификаторы в `docs/*.md` | скрипт `d2_ids.py`: извлечение `` `Идентификатор` `` из 15 файлов и поиск в тексте `HEAD` (android+firmware) | Расхождения только 4 типов: (а) имена файлов без `.kt` (напр. `PotsyControls`, `ProdMisc`, `AudioCodecs` — файлы существуют); (б) API Android SDK (`AudioRecord`, `AlarmManager`, `ACTION_*`, разрешения); (в) плановые имена (`LiteRtLlmProvider`, `SipCallEngine`, `DefaultMcpClient`, `VaultIndexWorker`, `PotsyAudioService` и т.п. — помечены «(план)»); (г) имена без контракта (`McpServerRepository`, `DeviceLinkRepository`, `NetworkLogRepository` — помечены как «имена-цель» в docs/06). Необъявленных «мертвых» имён существующего кода не осталось; `POTSY_SERVICE` и `BleFrames.PAIR_HELLO/PAIR_RESPONSE` исправлены на реальные (`PotsyGatt.SERVICE_UUID`, `PotsyGatt.Opcodes.PAIR_HELLO/PAIR_ACCEPT/PAIR_REJECT`) |
| Экраны/эндпоинты | `git grep -n 'fun TelephonyScreen\|fun CallLogScreen\|fun SecretaryScheduleScreen\|fun OutgoingCallPreviewScreen\|fun ActiveAiCallScreen\|fun VaultScreen\|fun VaultGraphScreen\|fun SpatialShell'` | все существуют (`TelephonyScreens.kt`, `VaultScreen.kt`, `VaultGraphScreen.kt`, `SpatialShell.kt`); пути артефактов сборки совпадают с `docs/00`/`docs/11`/`AGENTS.md` |
| Vault-фикстуры (дефект D-2) | `grep -c 'path = "' VaultFixtures.kt`; `git grep -n '19 заметок' HEAD -- android/core/mock` | документов **20**, KDoc в `VaultFixtures.kt:11` и `MockVaultRepository.kt:22` говорит «19» |

## 2. Исправленные расхождения в документации

Все правки — только `docs/`; код не менялся. Список по файлам (нарастающим итогом, включая
ранние правки этой же задачи на `74b509a`, перепроверенные на `51ca321`):

- **`docs/00_OVERVIEW_AND_HANDOFF.md`**
  - срез обновлён на `51ca321` (E2), 18 Gradle-модулей; добавлена строка `:core:prod-support`
    (10 файлов main, 18 `@Test`), обновлены строки `:core:engine-openai` (ротация
    `network_log` до 1000) и `:app` (26 `@Provides`, `ProdStubs.kt` удалён, `INTERNET` +
    `usesCleartextTraffic` в манифесте);
  - гейты: блок на `74b509a` (258 тестов, APK 19 871 879 / 20 208 525 Б) + новый блок на
    `51ca321` (276 тестов / 0 fail по XML, APK 20 252 585 / 20 966 482 Б, `BUILD SUCCESSFUL`);
  - §2.1 п.3 (DI `prod`), §2.2 (компаньон: `ProdCompanionBleClient` — безопасная in-memory
    модель до E5), §3 (дерево: `prod-support`), §4 (команды/числа тестов), §5 (таблица
    «Контракт → Prod-реализация на `51ca321` → что осталось»), §6 (чеклист: OpenAI-адаптер и
    `Prod*Repository` отмечены, Air-Gap уточнён), §7 (порядок действий: без `ProdStubs.kt`);
  - ранние правки: `SpatialShell(repos)` без «(план)», системные точки манифеста, номера
    сущностей/DAO БД, `SttProvider` → `SttEvent`, 7 записей/13 стикеров/20 заметок Vault.
- **`docs/01_ARCHITECTURE.md`**
  - mermaid: узлы `engine-openai (E1)` и `prod-support (E2)` с рёбрами;
  - §3.8/§6: `ProdBindingsModule` — 26 `@Provides` на `:core:prod-support` + `OpenAi*Provider`,
    `ProdStubs.kt` удалён, часть контрактов — безопасные заглушки до E3–E5;
  - §3.4: Room v2, 17 таблиц, `MIGRATION_1_2`, `Migration1To2Test`/`FtsIndexInstrumentedTest`;
  - таблица контрактов: `TelephonyGateway` (все методы/потоки `schedules`, `secretarySettings`),
    `SttProvider` → `Flow<SttEvent>`; §3.7: 7 записей, 13 стикеров, 20 заметок Vault.
- **`docs/02_DESIGN_SYSTEM.md`**
  - в таблицу компонентов добавлены существующие файлы `PotsyControls.kt` (14 контролов:
    `PotsyButton`, `PotsyChip`, `PotsyBadge`, `PotsyToggle`, `PotsySwitchRow`, `PotsyTextField`,
    `PotsySliderRow`, `PotsyProgress`, `PotsyOptionRow`, `PotsySectionHeader`, `PotsyDivider`,
    `PotsyMetaLine`, `PotsyPanel`, `PotsyWrapRow`) и `PotsyGlyphs.kt` (`enum PotsyGlyph` на
    Canvas).
- **`docs/03_DATABASE_AND_MIGRATIONS.md`**
  - шапка и §1: `VERSION = 2`, 17 `@Entity`, 15 DAO, схемы `1.json`/`2.json` с identityHash;
  - ER-диаграмма и §3.1/§3.4: таблица/поля `scheduled_calls`, `pinned` отмечен как дефект D-1;
  - §3.2 `stickers`: маппинг на реальные поля `Sticker` (`draftDetailsJson`, `task*`,
    `calendar*`, `promise*`, `callContactName/…`, `quote*`, `contact*`, `notePath`);
  - §3.6 `NetworkLogDao`: `observeRecent(limit = 100)`, `clear`, `count`;
  - §5.2 `MIGRATION_1_2` — реальный DDL; §5.3 `Migration1To2Test` — 2 теста; §5.4: `scheduled_calls`
    уже реализована (K4), D-1 — в следующей миграции; §4.3: тесты FTS (JdbcFts5Test 3,
    FtsIndexInstrumentedTest 3).
- **`docs/04_AI_PROVIDERS_AND_MODELS.md`**
  - шапка/§10: `:core:engine-openai` (E1, 62 теста) + `:core:prod-support` (E2: `ProdAiStore`,
    обёртки `Prod*Provider` с ошибкой «Провайдер не настроен», `ProdModelCatalogRepository`);
  - §9: 8 файлов/62 `@Test` в `:core:engine-openai/src/test`; §10: таблица «Контракт →
    Prod-реализация → цель»; сеть — `NetworkGate` + `RoomNetworkLogSink` (ротация до 1000),
    `:core:net`/`NetworkGateInterceptor` убраны.
- **`docs/05_AUDIO_VAULT_RAG_AND_STICKERS.md`**
  - шапка: на `51ca321` `ProdVaultRepository`/`ProdRagEngine`/`ProdAudioPipelineService` —
    безопасные заглушки из `:core:prod-support` (без `NotImplementedError`);
  - §5: 20 документов Vault (KDoc «19» — дефект D-2), §8.2: маппинг `Sticker` по фактической
    модели + ссылка на D-3 (`CallDraft.mode` не хранится в `stickers`).
- **`docs/06_AGENT_TOOLS_AND_MCP.md`**
  - шапка: оркестратор/`DeviceTools`/MCP — безопасные заглушки `ProdAgentOrchestrator`/
    `ProdDeviceTools`/`ProdMcpClient` в `:core:prod-support` (план до E3);
  - §2: зависимости оркестратора — реальные контракты, а `McpServerRepository`/
    `DeviceLinkRepository`/`NetworkLogRepository` помечены как имена-цель без контракта;
  - §5.4: `NetworkGateInterceptor` → `NetworkGate`; §9: `detailsJson` → `draftDetailsJson` +
    реальные поля `Sticker`.
- **`docs/07_TELEPHONY_SPEC.md`**
  - шапка: таблицы `call_sessions`, `call_transcript_segments`, `scheduled_calls`;
  - §1: в контракт добавлены реальные методы/потоки (`setAudioRoute`, `supportsIncomingSimulation`,
    `refreshRoleState`, `onIncomingScreened`, `scheduledCall`, `updateScheduledCall`, `schedules`,
    `secretarySettings`); `AudioRoute` — `model/Recording.kt`; `ScheduledCall.maxDurationSec = 120`;
  - §11: SIM-кнопки ответа/отклонения/завершения меняют только модель приложения (нет
    `ANSWER_PHONE_CALLS`; синхронизация по CALL_STATE) — примечание из ревью K4;
  - §…: `setAudioRoute` — уже в контракте и реализован (`AudioRouteController`), не «план».
- **`docs/08_ESP32_S3_BLE_SPEC.md`**
  - таблица §4.1: строка сервиса подписана `*(Service)*` с реальными именами констант
    (`PotsyGatt.SERVICE_UUID` / `kServiceUuid`) вместо несуществующего `POTSY_SERVICE`.
- **`docs/09_SECURITY_PRIVACY_AND_TESTING.md`**
  - шапка: срез `51ca321` (+E2); §7.1: **276** unit-тестов (16 модулей, XML 0 fail), сборки на
    `51ca321`, манифест `INTERNET`+`usesCleartextTraffic`; §5: `ANSWER_PHONE_CALLS` не
    используется; §8: `NetworkGateInterceptor` → `NetworkGate`; §7.1/§2: FTS5 на устройстве 5/5.
- **`docs/10_BACKEND_AGENT_TASKLIST.md`**
  - §1.1: таблица фактического статуса на `51ca321` (MVP-0/1 сделаны, E1/E2, MVP-2…7 план,
    MVP-8 частично, v1-1 частично); общие правила: `ProdStubs.kt` удалён; MVP-0/1: `:core:net`
    заменён на `:core:engine-openai`/`:core:prod-support`; MVP-7: `PotsyGatt.Opcodes.PAIR_HELLO/
    PAIR_ACCEPT/PAIR_REJECT` вместо `BleFrames.PAIR_HELLO/PAIR_RESPONSE`; MVP-8 DoD:
    `AndroidTelephonyGateway` вместо `ProdTelephonyGateway`; правило про `MIGRATION_1_2` (D-1)
    и 5/5 FTS.
- **`docs/11_IMPLEMENTATION_PLAN.md`**: строка 0.10 (D2 выполнен, отчёт) и ссылка на
  `reviews/DOCS_ALIGNMENT.md`.
- **`docs/STATUS.md`**: помечен как исторический снимок на 2026-12-21 21:45 (`dbf81cb`) со
  ссылкой на актуальные `docs/00` §2, `docs/10` §1.1 и этот отчёт.

## 3. Найденные дефекты кода (не исправлялись — задача docs-only)

### D-1. `MIGRATION_1_2` создаёт `recording_sessions.pinned`, которого нет в сущности и в `2.json`

- Факт: `PotsyMigrations.MIGRATION_1_2` выполняет
  `ALTER TABLE recording_sessions ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0` +
  `CREATE INDEX IF NOT EXISTS index_recording_sessions_pinned` (строки 16–19) и
  `PotsyDatabase.kt:47` (KDoc) заявляет то же; но в `RecordingSessionEntity`
  (`entity/RecordingEntities.kt`) поля `pinned` нет, и в `schemas/.../2.json` колонки/индекса
  нет (`git grep pinned` по `entity`/`schemas` — пусто).
- Последствия: БД, поднятая с v1 миграцией, получит «лишнюю» колонку и индекс; Room при
  открытии валидирует схему против `2.json` — при `exportSchema=true` и `VERSION=2` возможен
  `IllegalStateException` о несовпадении схемы. `Migration1To2Test` проверяет наличие `pinned`
  напрямую SQL и этого не ловит.
- Рекомендация (отдельной задачей, с миграцией/перегенерацией схемы): либо добавить
  `pinned: Boolean = false` + `Index("pinned")` в `RecordingSessionEntity` и перегенерировать
  `2.json`, либо убрать DDL `pinned` из `MIGRATION_1_2` (если колонка не нужна). Решение — за
  @linus/@pots.

### D-2. KDoc Vault-фикстур говорит «19 заметок», фактически 20

- `VaultFixtures.kt:11`: «19 заметок в 7 папках … граф 19 узлов / 20+ рёбер»;
  `MockVaultRepository.kt:22`: «Демо-Vault: 19 заметок в памяти».
- Факт: в `VaultFixtures.documents` **20** документов (`grep -c 'path = "'` → 20), 7 папок;
  `docs/01` §3.7 и `docs/05` §5 описывают 20.
- Последствие: только комментарий, поведение не затронуто; расхождение зафиксировано в
  docs/05 §5 (сноска). Рекомендация — поправить комментарии при следующей правке `:core:mock`.

### D-3. `CallDraft.mode` не хранится в таблице `stickers`

- `Sticker.callDraft: CallDraft?` (`core/model/Sticker.kt`) содержит поле `mode: CallMode`
  (по умолчанию `SIP_VOIP`), но в `StickerEntity`/`stickers` (схема `2.json`) для него нет
  колонки (`callContactName`, `callPhoneNumber`, `callGoal`, `callScheduledAt` есть, `callMode`
  — нет). При персистентности стикера `CALL_DRAFT` режим звонка теряется (усечётся до
  значения по умолчанию).
- Последствие: дефект данных, не падение; `docs/05` §8.2 и `docs/03` §5.4 фиксируют «колонки
  для `CallDraft.mode` в `stickers` нет». Рекомендация — миграция 2→3 с колонкой `callMode`
  или явный отказ от `mode` в `Sticker`/`CallDraft`.

### Наблюдения без статуса дефекта

- `PotsyCallScreeningService`/`PotsyCallForegroundService`/`TelephonyActionReceiver` объявлены
  в `feature/telephony/AndroidManifest.xml`; `ANSWER_PHONE_CALLS` в манифесте отсутствует —
  SIM-кнопки ответа/сброса меняют только модель (описано в `docs/07` §11).
- В манифесте `:app` включён `usesCleartextTraffic="true"` (E2): предназначен для локальных
  OpenAI-compatible серверов; внешний `http://` отклоняется в `ProdAiStore` (описано в docs/00,
  docs/09).
- `UnknownCallerPolicy.SKIP` (примечание ревью K4) — платформенное поведение skip* применяется
  только к disallowed-вызовам, модель помечает ENDED; в доках отражено как ограничение.

## 4. Что не проверялось / ограничения

- Реальные провайдеры (LLM/STT/TTS/эмбеддинги) не вызывались (правило владельца) — покрытие
  только unit-тестами на MockWebServer/фикстурах (62 в `engine-openai`, 18 в `prod-support`).
- Instrumented-тесты (`:core:database:connectedDebugAndroidTest`) на `51ca321` не
  перезапускались: между `74b509a` и `51ca321` код БД не менялся, кроме `ToolCallDao.clear()` и
  `NetworkLogDao.pruneTo(limit)` (покрыты unit-тестами), миграция та же. Прогон 5/5 — на `74b509a`.
- Эмулятор/UI-скриншоты на `51ca321` не переснимались (последний прогон — J1/K4 на `74b509a`).
- Прошивка: размеры/SHA256SUMS проверены на диске (`sha256sum -c` OK); `pio run`/`ctest` на
  `51ca321` не перезапускались (прошивка в `51ca321` не менялась); платы не прошивались.

## 5. Итог

- Все 15 файлов `docs/*.md` сверены с кодом на `51ca321`; расхождения исправлены в 13 файлах
  (00–11, STATUS) и зафиксированы в этом отчёте. Критерий «все доки соответствуют коду»
  выполнен с оговоркой: три дефекта кода (D-1…D-3) не исправлялись по условиям задачи
  (docs-only) и требуют отдельной задачи (код + миграция/перегенерация схемы).
- Гейты на `51ca321`: unit 276/276 (XML 0 fail), `assembleProdDebug` + `testDemoDebugUnitTest`
  `BUILD SUCCESSFUL`; артефакты прошивки валидны (`sha256sum -c` OK).
- Документы `docs/00` §2.1, `docs/09` §7.1, `docs/10` §1.1 — актуальная точка входа.
