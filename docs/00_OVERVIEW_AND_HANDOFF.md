# 00 — Обзор проекта и передача второму агенту (handoff)

Статус: рабочий документ передачи. Состояние зафиксировано на коммите `51ca321`
(ветка `main`, срез 2026-12-22): Android — K1 `25fdd87` + K2, K3 `5f32897`, K4
`92b14d1`/`74b509a` (телефония SIM), E1 `cab3c1a`/`402d72d` (`:core:engine-openai`),
E2 `51ca321` (`:core:prod-support`: настройки/AI Hub/провайдеры/история агента на реальных
хранилищах); прошивка — Potsy Link v1 `572d30e`/`878ca24` + rework `4a9112d`. Всё, что в репозитории
ещё не написано, помечено **(план)**: у такого пункта указан целевой контракт/класс из
`:core:contracts` / `:core:model` или спецификация из `docs/01`, `docs/02`, `docs/08`.
Сверка docs↔код — [`docs/reviews/DOCS_ALIGNMENT.md`](reviews/DOCS_ALIGNMENT.md).

Смежные документы: [01_ARCHITECTURE](01_ARCHITECTURE.md) (слои, потоки, DI),
[02_DESIGN_SYSTEM](02_DESIGN_SYSTEM.md) (UI-система и аватар),
[03](03_DATABASE_AND_MIGRATIONS.md) · [04](04_AI_PROVIDERS_AND_MODELS.md) ·
[05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) · [06](06_AGENT_TOOLS_AND_MCP.md) ·
[07](07_TELEPHONY_SPEC.md) · [08_ESP32_S3_BLE_SPEC](08_ESP32_S3_BLE_SPEC.md) ·
[09](09_SECURITY_PRIVACY_AND_TESTING.md) · [10](10_BACKEND_AGENT_TASKLIST.md) ·
[11_IMPLEMENTATION_PLAN](11_IMPLEMENTATION_PLAN.md). Исходный бриф —
[ORIGINAL_BRIEF](ORIGINAL_BRIEF.md) (§5 — требования к этому пакету), дополнение
владельца по звонкам/секретарю — [USER_ADDENDUM](USER_ADDENDUM.md).

## 1. Что такое Potsy-Project (в двух абзацах)

**Potsy** — локальный Android-ассистент («второй мозг», Local-First) в связке с носимым
устройством-компаньоном на ESP32-S3 по BLE. Телефон — мозг и GATT-сервер: фоновый захват
аудио → VAD → GigaAM-v4 → диаризация → транскрипт в Obsidian-совместимый Vault + саммари +
проактивные стикеры действий; агент (ReAct/Function Calling) на локальной LiteRT-LM или
OpenAI-compatible LLM; локальные Piper TTS и эмбеддинги; телефония (VoIP/SIP Режим A,
CallScreening + Assisted Dialer Режим B, плагин Режим C) с агентом-секретарём и handsfree
через ESP32; MCP-клиент и опциональный локальный MCP-сервер.

Устройство (прошивка `firmware/`, форк CoPots, GPL-3.0-or-later) — глаза/уши/кнопки/динамик:
экран 240×240 (Idle/Agent/Stickers/Call/Menu), три кнопки TALK/UP/DOWN, PTT-аудио Opus 16 кГц,
BLE-протокол **Potsy Link v1** (`7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01` + 7 характеристик).
Полный контракт BLE — [08_ESP32_S3_BLE_SPEC](08_ESP32_S3_BLE_SPEC.md), единый источник UUID в
коде — `PotsyGatt` (`android/core/model/.../PotsyGatt.kt`).

Жёсткое правило владельца: **во время разработки не выполнять платные и бесплатные генерации
через провайдерские API** — ни LLM, ни STT/TTS/эмбеддинги. Проверка движков — только сборкой,
юнит-тестами, моками и локальными моделями; реальные генерации владелец запускает сам.

## 2. Что уже реализовано (факт на диске)

> **Релиз `v0.1.0-alpha` (2026-12-23):** принят ревью R3 (`docs/reviews/REVIEW_M0_R2.md`,
> вердикт ACCEPT). GitHub Release: https://github.com/potslab/Potsy-Project/releases/tag/v0.1.0-alpha —
> `potsy-android-prod-debug.apk` (20 602 113 Б, sha256 `92c72cba…cb1eec`), `potsy-android-demo-debug.apk`
> (19 937 703 Б, sha256 `de280042…6f0df26`), merged-образы прошивки (sha256 — в
> `release/firmware/SHA256SUMS.firmware`), `SHA256SUMS`. Фактическое состояние на HEAD релиза —
> `docs/HANDOFF.md` и таблица ниже (обновлена под E4/E5/R2).

### 2.1. Android: `android/` (релиз `v0.1.0-alpha`, E2–E5 + R2)

Что фактически есть в репозитории (18 Gradle-модулей: `settings.gradle.kts`):

| Модуль | Фактическое содержимое | Статус |
|---|---|---|
| `:core:model` | 15 файлов: `Recording.kt`, `Sticker.kt`, `Agent.kt`, `Ai.kt`, `Vault.kt`, `Telephony.kt`, `Companion.kt`, `PotsyGatt.kt`, `PotsyCtrlCodec.kt`, `BleFrames.kt`, `BleFrameCodec.kt`, `Voice.kt`, `Privacy.kt`, `Ui.kt`, `Digest.kt` | готово |
| `:core:common` | `AppResult`, `DispatcherProvider`/`AppDispatchers`, `AudioLevelBus`, `AppLogger`, `ClockProvider`/`SystemClockProvider`, `Formatters`, `SecretPatterns` | готово |
| `:core:contracts` | 7 файлов: `Providers.kt`, `VaultContracts.kt`, `AgentContracts.kt`, `TelephonyContracts.kt`, `CompanionContracts.kt`, `UiRepositories.kt`, `AiProviderConfig.kt` — все 20 контрактов + `ProviderConfigStore`, `NetworkPolicy`, `NetworkLogSink`, `NetworkCallRecord` | готово |
| `:core:security` | `CryptoManager`, `KeystoreCryptoManager` (AES-256-GCM), `SafeStorage`/`DataStoreSafeStorage`, `SecretRedactor`, `ConfigExporter` | готово |
| `:core:database` | Room **v2**: 17 `@Entity` (вкл. `scheduled_calls`), 15 DAO (вкл. `scheduledCallDao`), `Converters`, `Fts5Callback`, `FtsIndex`, `PotsyMigrations.MIGRATION_1_2`, схемы `schemas/.../{1,2}.json`, 10 unit + 5 instrumented тестов | готово (D-1 закрыт: `pinned` удалён из миграции) |
| `:core:mock` | `MockContractsModule` (@Binds всех 20 контрактов) + `MockLlmProvider`, `MockEmbeddingProvider`, `MockSttProvider`, `MockTtsProvider`, `MockModelCatalogRepository`, `MockAgentOrchestrator`, `MockMcpClient`, `MockDeviceTools`, `MockVaultRepository`, `MockRagEngine`, `MockAudioPipelineService`, `MockCompanionBleClient`, `MockTelephonyGateway`, `MockFeatureRepositories`/`MockHubRepositories` (7 mock-репозиториев UI), фикстуры (`AiFixtures`, `RecordingStickerFixtures`, `VaultFixtures`, `SystemFixtures`) | готово |
| `:core:engine-openai` | 11 файлов main: `OpenAiCompatibleClient`, `OpenAiLlmProvider`, `OpenAiEmbeddingProvider`, `OpenAiSttProvider`, `OpenAiTtsProvider`, `NetworkGate` (+`RoomNetworkLogSink` с ротацией `network_log` до `MAX_LOG_ENTRIES = 1000`, `StoreNetworkPolicy`, `BlockedByAirGapException`), `AudioCodecs`, `AudioSources`, `InMemoryAiProviderConfigStore`, `JsonSupport`, `di/EngineOpenAiModule`; 8 файлов в `src/test` (62 `@Test`) | реализовано (E1), подключено к контрактам через `:core:prod-support` (E2) |
| `:core:prod-support` | 33 файла main `.kt` (+ `AndroidManifest.xml` с `PotsyAudioService`): `ProdSettingsRepository` (DataStore `potsy_prod_settings` + `SafeStorage` для ключей), `ProdAiStore` (`AiProviderConfigStore`), `ProdProviders` (`ProdLlmProvider`/`ProdEmbeddingProvider`/`ProdSttProvider`/`ProdTtsProvider`/`ProdModelCatalogRepository`), `RoutingLlmProvider` (профили/Air-Gap/`AgentSource` по endpoint), `DefaultAgentOrchestrator` (ReAct+tool calling, подтверждения, трейсы, артефакты, стикер-предложения, звонок-предпросмотр), `DefaultDeviceTools` + `ProdToolDefinitions` (internal object со схемами, не Hilt-биндинг) + `PermissionResolver` (20 определений, 11 рабочих веток), `ProdAiHubRepository`, `ProdAgentRepository` (Room `chat_messages`/`tool_calls`, `__meta_turn__:`/`__meta_artifact__:`), `ProdFeatureRepositories` (`ProdPulseRepository`, `ProdStickerRepository`), `ProdVaultRepository`/`ProdRagEngine`/`ProdMcpClient`/`ProdCompanionBleClient`/`ProdCompanionRepository` (заглушки без `NotImplementedError`), аудио-пайплайн E4 (`audio/*`: `DefaultAudioPipelineService`, `PotsyAudioService`, `DefaultVoicePttController`, `ProdCaptureSessionStore`, `SessionSummaryGenerator`, `AudioAnalysis`, `WavFileSink`, `PcmAudioSource`, `TtsAudioPlayer`, `VoiceText`), BLE-стек E5 (`ble/*`: `PotsyBleTransport`, `AndroidPotsyBleTransport`, `PotsyLinkSession`, `PotsyGattSpec`, `PairingMachine`, `NotifyPump`, `CallActionHandler`, `BlePermissionChecker`), `ProdSeed`, `ProdStore`, `ProdMisc`; 19 файлов `src/test` (вкл. 43 `@Test` audio и 42 `@Test` ble) | реализовано (E2 + E3 + E4 + E5): реальны настройки/AI Hub/провайдеры/история агента, маршрутизация LLM, оркестратор и DeviceTools, аудио-пайплайн, BLE GATT server Potsy Link v1; Vault/RAG/MCP — безопасные заглушки до следующих задач |
| `:core:designsystem` | тема (`PotsyColors`, `PotsyTypography`, `PotsyDimens`, `PotsyShapes`, `PotsyTheme`), аватар (`PotsyParticleAvatar` + `ParticleBudget`/`AvatarShapes`/`Shader`/`ParticleEngine`), компоненты (`GlassCard`, `NeonReactiveBorder`, `NeonTabRow`, `SpatialDeck`, `MorphingCommandDock`, `HudStatusBar`, `SignalRing`, `AudioWaveform`, `MarkdownLite`, `PotsyBackground`, `PotsyGlyphs`, `PotsyControls`, `PotsyHaptics`) | готово |
| `:app` | `PotsyApplication` (`@HiltAndroidApp`), `MainActivity` (edge-to-edge, `SpatialShell`), `SpatialShell` (5 пространств + overlay), `DemoShowcase`, `AppCoreModule`; flavor `demo` — `DemoBindingsModule` + `MockContractsModule` (через `demoImplementation`); flavor `prod` — `ProdBindingsModule` (35 `@Provides`, вкл. `@Named("appMode")`, на живые реализации из `:core:prod-support` + `OpenAi*Provider`/`RoutingLlmProvider` из `:core:engine-openai`/prod-support; `ProdStubs.kt` удалён в `51ca321`) + `ProdTelephonyModule` (`PotsyDatabase.build`, `AndroidTelephonyGateway`, `ProductionTelephonyRepository`); манифест `:app`: `INTERNET`, `usesCleartextTraffic="true"` (для локальных OpenAI-compatible серверов; внешний `http://` отклоняется в `ProdAiStore`) | готово (E2–E5: оркестратор/инструменты/маршрутизация/аудио/компаньон BLE; MCP — заглушка) |
| `:feature:pulse`, `core-agent`, `stickers`, `vault`, `ai-hub`, `companion`, `telephony`, `settings` | 8 модулей с экранами и ViewModel на контрактах (`TelephonyScreen`, `CallLogScreen`, `SecretaryScheduleScreen`, `OutgoingCallPreviewScreen`, `ActiveAiCallScreen`, `VaultScreen`, `VaultGraphScreen`, …); `:feature:telephony` включает `PotsyCallScreeningService`, `PotsyCallForegroundService`, `ScheduledCallWorker`, `SecretaryController`, `SimCallStateMachine`, `AudioRouteController`, `ScreeningRuleEngine`, `ScreeningPolicyStore`, `TelephonyActionReceiver`, `ActiveCallNotificationBuilder`, `TelephonyNotificationManager`, `CallLogDeduper` | готово (K1/K2/K3/K4) |

Проверенные гейты на `74b509a` (независимое ревью Linus, задача `t_ee0e0b0f`; дата среза
2026-12-22):

- `./gradlew assembleDemoDebug` → `BUILD SUCCESSFUL`, APK
  `android/app/build/outputs/apk/demo/debug/app-demo-debug.apk` (19 871 879 Б);
  `assembleProdDebug` → `BUILD SUCCESSFUL`, `app-prod-debug.apk` (20 208 525 Б).
- `./gradlew testDemoDebugUnitTest` → **258** unit-тестов, 0 падений (`git grep -c @Test` на HEAD
  даёт 258; по модулям: `:core:engine-openai` 62, `:feature:telephony` 47, `:core:mock` 42,
  `:core:designsystem` 42, `:core:model` 12, `:core:database` 10, `:core:common` 6,
  `:core:security` 2, feature-модули 5+4+8+5+4+4+5).
- `./gradlew :core:database:connectedDebugAndroidTest` на AVD `pots_test` (API 34) →
  **5/5**: `FtsIndexInstrumentedTest` (3) + `Migration1To2Test` (2).
- Demo-APK ставится и стартует на эмуляторе; экраны 5 пространств и overlay проверены
  скриншотами ревью (K3 — `5f32897`, K4 — `74b509a`).

Проверено в R2-fix3 (edge-to-edge + требование владельца 23.12: нижний док над системной
навигационной панелью; дата среза 2026-12-23, дерево `/home/al/code/potsy`, база коммита
`9bc1f07` + коммит R2-fix3):

- `SpatialShell`: `MorphingCommandDock` — `Modifier.align(Alignment.BottomCenter).navigationBarsPadding()`;
  `voiceDockNotice` — `navigationBarsPadding()`; нижние `contentPadding` PULSE/STICKERS/VAULT/Core
  и `linkPadding` — `dimens.dockClearance + navBottom`, где
  `navBottom = WindowInsets.navigationBars.getBottom(...)` (высота системной панели).
  Overlay-экран `OutgoingCallPreviewScreen` (`TelephonyScreens.kt:798`) не тронут: у него свой
  `navigationBarsPadding()` внутри `systemBarsPadding()`-контейнера, inset не удваивается.
- Гейт `EdgeToEdgeDockGateTest` (4 теста, demo+prod): source-проверка `navigationBarsPadding()`
  на доке и подсказке + `dockClearance + navBottom` во всех нижних отступах; до правки 4/4 FAILED,
  после — зелёный.
- `./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest testProdDebugUnitTest`
  → `BUILD SUCCESSFUL` (EXIT=0); APK: `app-demo-debug.apk` 20 656 608 Б,
  `app-prod-debug.apk` 21 228 914 Б.
- Unit-тесты: 81 XML-файл (77 уникальных сьютов) / **478** тестов / 0 fail / 0 err / 0 skip
  (474 `@Test` в исходниках на срезе = 469 unit + 5 androidTest; app-тесты исполняются в demo и prod, поэтому 478 = 469 + 9).
- Эмулятор `emulator-5554` (AVD `pots_test`, API 34, 1080×2400, 420dpi, gesture nav, headless):
  `dumpsys window` — `navigationBars frame=[0,2337][1080,2400]` (63 px = 24 dp);
  `uiautomator` — `Голос / PTT [469,2182][611,2324]`, `Пространства [246,2190][372,2316]`,
  `Раскрыть док [708,2190][834,2316]`, веер `[151,1916]…[929,2094]` (до фикса PTT
  `[469,2245][611,2387]` — 50 px низа кнопки в системной панели). Кадры:
  `release/screenshots/m0_r2_fix3/01_core.png`, `02_dock_fan.png`, `03_pulse.png` (на Core и Pulse
  между доком и полосой жеста виден зазор).

Проверено в R2-fix2 (замечание R2-fix-ревью linus по P1-6/P1-7 на Core; дата среза
2026-12-23, дерево `/home/al/code/potsy`, база коммита `579d393` + коммит R2-fix2):

- `./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest testProdDebugUnitTest`
  → `BUILD SUCCESSFUL` (EXIT=0); APK: `app-demo-debug.apk` 20 656 608 Б,
  `app-prod-debug.apk` 21 228 914 Б.
- Unit-тесты: 79 XML-файлов (76 уникальных сьютов) / **470** тестов / 0 fail / 0 err / 0 skip
  (`@Test` в HEAD = 470).
- R2-fix2 (Core-переключатель профиля): `CoreAgentUiState.PROFILE_OPTIONS =
  RoutingProfile.entries.toList()` (все 4 профиля, включая `LOCAL_CLOUD`), подписи чипов —
  `RoutingProfile.label` (тот же источник, что HUD `HudStatusBar`), кламп
  `indexOf(...).coerceAtLeast(0)` убран (индекс валиден по построению). Тест
  `CoreProfileOptionsTest` (3): покрытие всех `RoutingProfile.entries` + выбранный чип совпадает
  с HUD для mock- (`SystemFixtures.routingPolicy.profile`) и prod-seed
  (`ProdSeed.routingPolicy.profile`; `:core:prod-support` добавлен в `testImplementation`
  `:feature:core-agent`, `ProdSeed` стал публичным). Эмулятор (demo-APK, чистые данные):
  Core — чип `Локально → облако` выбран, HUD `Локально → облако`; тап `Гибридный` → HUD
  `Гибридный`; тап `Air-Gap Local` → HUD `Air-Gap Local`, обратный тап возвращает
  `Локально → облако`. Кадры: `release/screenshots/m0_r2_fix2/01_core.png` (`Локально → облако`),
  `02_core_hybrid.png` (после выбора `Гибридный`).
- `./gradlew --offline :core:database:connectedDebugAndroidTest` на перезапущенном
  `emulator-5554` (AVD `pots_test`, API 34, `-gpu host`) → **5/5** (без изменений кода БД).

Проверено в R2-fix (rework M0 по R1 + R2-ревью linus; дата среза 2026-12-23, дерево `/home/al/code/potsy`,
база коммита `1e322a6` + коммит R2-fix):

- `./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest testProdDebugUnitTest`
  → `BUILD SUCCESSFUL` (EXIT=0); APK: `app-demo-debug.apk` 20 656 608 Б,
  `app-prod-debug.apk` 21 229 155 Б.
- Unit-тесты: 78 XML-файлов (75 уникальных сьюта) / **467** тестов / 0 fail / 0 err / 0 skip
  (`@Test` в HEAD = 467); новые гейты R2/R2-fix: `UiStringsGateTest` 2, `TelephonyPresentationTest` 9,
  `RawDpGateTest` 1 (demo+prod — ноль сырых `.dp` в `feature/*/src/main` и `app/src/main`),
  `RoutingSyncTest` 2, `RoutingPolicySyncTest` 3, `SettingsViewModelTest` 6.
- `./gradlew --offline :core:database:connectedDebugAndroidTest` на `emulator-5554`
  (AVD `pots_test`, API 34) → **5/5** (`Migration1To2Test` 2 — включая `runMigrationsAndValidate`
  через Room, `FtsIndexInstrumentedTest` 3).
- R2-fix (P1-6/P1-7): единственный источник профиля маршрутизации и резервного облака —
  `SettingsRepository.routingPolicy`; HUD читает `routingPolicy.profile`; demo-репозитории
  делят `MockRoutingState`, prod `ProdAiStore` зеркалит `settings.routingPolicy`; seeds mock и
  prod выровнены (`LOCAL_CLOUD`, `fallbackToCloud=true`, `privacy.allowCloudFallback=true`);
  тумблер «Резервное облако» привязан к `routingPolicy.fallbackToCloud`; провайдер в карточке
  политики — человеческое имя (`OpenAI`). Подтверждено `RoutingSyncTest` / `RoutingPolicySyncTest`
  и кадрами эмулятора: Air-Gap ON → HUD `Air-Gap Local` + политика `Air-Gap Local / запрещены /
  выключено`; OFF → `Локально → облако` и `включено` у обоих.
- Demo-APK на эмуляторе: 9 кадров в `release/screenshots/m0_r2_fix/` (Core, dock fan, Итоги дня,
  Звонки, предпросмотр звонка, активный звонок, Система, карточка политики, Система+Air-Gap);
  проверено: шов `GlassCard` отсутствует, иконки статус-бара светлые, HUD со скримом, dev-строк
  в UI нет, `CALL DRAFT`/блоки предпросмотра и активный звонок соответствуют P1-5/P1-8.
- Ограничение среды (не блокер): Compose-скрин-тест full-width `GlassCard` с коротким `Text`
  не добавлен — в офлайн-кэше нет `ui-test-junit4 1.10.x` (BOM `2026.03.01` пинит 1.10.6,
  в кэше максимум 1.9.0, `--offline` не разрешает); инвариант подтверждён реализацией
  (`matchParentSize()`-подложка + `NeonReactiveBorder(propagateMinConstraints=true)`) и кадрами
  `03_digest.png`/`05_call_preview.png`.
- Stale `pinned`/D-1 в docs/09 и docs/10 исправлены; миграция 1→2 без `pinned` (`schemas/.../2.json`).

Проверено на `51ca321` (E2, сверка D2, 2026-12-22):

- `git grep -c @Test` → **276**; XML-результаты `testDemoDebugUnitTest`: 276 tests / 0 fail /
  0 err / 0 skip (16 модулей, +18 в `:core:prod-support`: `ProdAiHubRepositoryTest` 9,
  `ProdSettingsRepositoryTest` 5, `ProdAgentRepositoryTest` 2, `ProdSafetyTest` 2).
- `./gradlew --offline assembleProdDebug testDemoDebugUnitTest` → `BUILD SUCCESSFUL` (задачи
  up-to-date после сборки E2); APK: `app-demo-debug.apk` 20 252 585 Б (17:06),
  `app-prod-debug.apk` 20 966 482 Б (16:59).
- `:core:database:connectedDebugAndroidTest` на `51ca321` не перезапускался (код БД между
  `74b509a` и `51ca321` не менялся: только `ToolCallDao.clear`/`NetworkLogDao.pruneTo`, оба
  покрыты unit-тестами; миграция та же).

Важные факты реализации, которые нельзя «потерять» при доработке:

1. **FTS5 только на bundled SQLite.** Системный SQLite Android (3.39 на API 34) собран без
   модуля fts5, поэтому `PotsyDatabase.build()` ставит `BundledSQLiteDriver()`
   (`androidx.sqlite:sqlite-bundled:2.6.2`) и `Fts5Callback`. `PotsyDatabase.inMemory()` (для
   JVM/Robolectric тестов) FTS-таблицы не создаёт — FTS5 покрыт `JdbcFts5Test` (sqlite-jdbc) и
   instrumented-тестами на устройстве. Подробно — [docs/03](03_DATABASE_AND_MIGRATIONS.md).
2. **`apiKey` — `String`** в `OpenAiProvider`/`LlmProviderConfig`; в `model_configs`,
   `mcp_servers` и `network_log` секретов быть не должно: ключи живут только в `SafeStorage`
   (шифрованный DataStore поверх Android Keystore).
3. **`prod`-flavor** после E2 (`51ca321`) и E3 связывает контракты с живыми реализациями:
   `:core:engine-openai` (E1) даёт `OpenAi*Provider`/`NetworkGate`, `:core:prod-support`
   (E2) — `ProdSettingsRepository`, `ProdAiStore` (`AiProviderConfigStore`), обёртки
   `ProdEmbeddingProvider`/`ProdSttProvider`/`ProdTtsProvider` (явная ошибка «Провайдер не
   настроен» при пустом `baseUrl`), `ProdAiHubRepository`, `ProdAgentRepository` (Room
   `chat_messages`/`tool_calls`), `ProdPulseRepository`, `ProdStickerRepository`; E3 —
   `RoutingLlmProvider` (`AIR_GAP`/`LOCAL_CLOUD`/`CLOUD_LOCAL`/`HYBRID`, `AgentSource` по
   endpoint), `DefaultAgentOrchestrator` (ReAct, tool calling, ASK-подтверждения, трейсы,
   артефакты, стикер-предложения, звонок-предпросмотр) и `DefaultDeviceTools` +
   `ProdToolDefinitions` + `PermissionResolver`, аудио E4 (`DefaultAudioPipelineService`,
   `PotsyAudioService`, `DefaultVoicePttController`, `ProdCaptureSessionStore`,
   `SessionSummaryGenerator`). Безопасные заглушки без `NotImplementedError`
   остались для `ProdVaultRepository`, `ProdRagEngine`,
   `ProdMcpClient`, `ProdCompanionBleClient`, `ProdCompanionRepository` (реальные
   Vault/RAG/MCP/BLE-стек впереди); телефония Режима B — `ProdTelephonyModule`
   (`AndroidTelephonyGateway`/`ProductionTelephonyRepository`).
   `ProdStubs.kt` удалён. В `prod`-манифесте добавлены `INTERNET` и `usesCleartextTraffic`
   (только для локальных OpenAI-compatible серверов; внешний `http://` отклоняется в `ProdAiStore`).
4. **`DemoBindingsModule` не подключает `MockContractsModule` вручную** — модуль `:core:mock`
   попадает в `demo` через `add("demoImplementation", project(":core:mock"))` и Hilt находит
   `MockContractsModule` (`@InstallIn(SingletonComponent::class)`) на classpath. В `prod`
   `:core:mock` отсутствует, поэтому дубликатов привязок нет.
5. **Точка входа UI** — `PotsyApplication` → `MainActivity` → `SpatialShell(repos)` с
   `PotsyRepositories`; состояние навигации (`PotsySpace`, overlay) — `rememberSaveable` в
   `SpatialShell`, overlay-экраны (`Digest`, `Recording`, `Graph`, `OutgoingPreview`,
   `ActiveCall`) — `sealed interface ShellOverlay`.
6. **Версия БД — 2** (`PotsyDatabase.VERSION = 2`), `MIGRATION_1_2` добавляет
   `scheduled_calls` + FTS. D-1 закрыт: DDL `pinned` удалён, `Migration1To2Test` валидирует
   схему через `runMigrationsAndValidate` (Room сверяет её с `2.json`).
7. **Уникальные правила владельца** (docs/09): ноль реальных генераций через API в
   разработке/тестах; секреты — только `SafeStorage`; `allowBackup=false`; звонки и изменяющие
   действия — с подтверждением.

### 2.2. Прошивка: `firmware/` (коммиты `572d30e`/`878ca24`, rework `4a9112d`)

- Ядро Potsy Link (без платформы): `firmware/sdk/firmware/core/include/hg/potsy_link.hpp`,
  `core/src/potsy_link.cpp` — фрейминг `[len:u16le][payload]` (CTRL ≤ 512 Б, JSON ≤ 2048 Б,
  нарезка по `MTU-3`, MTU 247), все опкоды CTRL (01/02/10/11/20/21/30/31/32/40/7F), JSON-схемы
  `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`OTA_CTRL`, `GestureDetector` (CLICK/DOUBLE/LONG/HOLD),
  `device_id_from_mac`, `make_pair_code`.
- Приложение: `core/include/hg/potsy_app.hpp`, `core/src/potsy_app.cpp` — экраны
  Idle/Agent/Stickers/Call/Menu, кнопочная таблица, привязка, чат/стикер/звонок/OTA, офлайн-демо;
  OTA — `info`/`info_result`/`reboot`, `begin` → `ota_not_supported`.
- ESP32-порт: `esp32/main/port_potsy_ble.{hpp,cpp}` (NimBLE central, LE SC passkey-entry only,
  bond в NVS), `esp32/main/potsy_main.inc`, `esp32/main/main.cpp`, `esp32/main/board.cpp`
  (раскладка кнопок TALK=GPIO0, UP=GPIO40 кубик / GPIO10 zhengchen, DOWN=GPIO39),
  `esp32/boards/xiaozhi-cube-154/sdkconfig.defaults`, `esp32/boards/zhengchen-154/sdkconfig.defaults`.
- Host-тесты (проверено на хосте 2026-12-22): `ctest` **7/7**; `hg_potsy_tests` — **27/27**
  (`firmware/sdk/firmware/tests/test_potsy_link.cpp`), `hg_core_tests` — **836**, `hg_copots_tests`
  — 68.
- Сборки `pio run -e xiaozhi-cube-154` / `-e zhengchen-154` — `SUCCESS`; юнит-бины
  `.pio/build/<env>/firmware.bin`: 941 744 Б / 945 344 Б (46.4% / 46.5% слота `ota_0`
  `0x1f0000`, 2 031 616 Б). Merged-образы и суммы:
  `release/firmware/potsy-xiaozhi-cube-154-merged.bin` (1 072 816 Б, sha256
  `9bf184cd…52a58`), `release/firmware/potsy-zhengchen-154-merged.bin` (1 076 416 Б, sha256
  `6c6be39a…8df877`), `release/firmware/SHA256SUMS.firmware` (`sha256sum -c` — OK).
- **На железе не проверялось**: платы не прошивались (AGENTS.md §9 — только с разрешения
  владельца), живая BLE-связка с телефоном не проверялась (на стороне Android
  реальный GATT-стек реализован в E5 — `PotsyBleTransport`/`AndroidPotsyBleTransport`,
  `PotsyLinkSession`, `PairingMachine`, `NotifyPump`, `CallActionHandler`; живое спаривание с
  кубиком на железе не проверялось).

### 2.3. Документация `docs/`

Есть: `ORIGINAL_BRIEF.md`, `USER_ADDENDUM.md`, `01_ARCHITECTURE.md`, `02_DESIGN_SYSTEM.md`,
`08_ESP32_S3_BLE_SPEC.md`, `11_IMPLEMENTATION_PLAN.md`, `STATUS.md` и этот пакет — `00`,
`03`–`07`, `09`, `10`, плюс отчёты `reviews/` (`DOCS_ALIGNMENT.md` и др.).
Несоответствие кода и docs проверяется на ревью (grep имён классов/путей/таблиц/UUID); при
расхождении правится docs (или код, если ошибка в коде). Последняя сверка —
[`docs/reviews/DOCS_ALIGNMENT.md`](reviews/DOCS_ALIGNMENT.md) (задача D2).

## 3. Карта репозитория

```text
Potsy-Project/
├── AGENTS.md                     # контракт агентов, правила, гейты
├── README.md
├── docs/                         # 00..11 + ORIGINAL_BRIEF + USER_ADDENDUM
├── android/
│   ├── settings.gradle.kts       # 18 модулей (`:app` + 9 core + 8 feature; вкл. :core:prod-support — E2)
│   ├── gradle/libs.versions.toml # version catalog (AGP 9.1.1, Kotlin 2.2.10, Room 2.8.5, ...)
│   ├── app/                      # PotsyApplication, MainActivity, SpatialShell, DemoShowcase, DI, flavors demo/prod
│   │   └── src/{main,demo,prod}/java/com/potslab/potsy/...
│   ├── core/
│   │   ├── model/                # чистые data-классы и enum'ы (JVM)
│   │   ├── common/               # AppResult, AudioLevelBus, SecretPatterns, ...
│   │   ├── contracts/            # 7 файлов: все интерфейсы для prod-реализаций
│   │   ├── designsystem/         # theme/, avatar/, components/ (docs/02)
│   │   ├── engine-openai/        # E1: OpenAI-compatible клиент, провайдеры, NetworkGate, audio codecs
│   │   ├── prod-support/         # E2: prod-настройки/AI Hub на DataStore+SafeStorage, обёртки провайдеров, Room-история агента
│   │   ├── security/             # Keystore, SafeStorage, SecretRedactor, ConfigExporter
│   │   ├── database/             # Room v2 + FTS5; schemas/<db>/{1,2}.json; androidTest/
│   │   └── mock/                 # mock-реализации всех контрактов + фикстуры + тесты
│   └── feature/                  # 8 модулей: экраны + ViewModel (+ telephony-сервисы K4)
├── firmware/
│   ├── README.md                 # сборка/прошивка/тесты Potsy Link v1
│   ├── NOTICE.md, LICENSE        # GPL-3.0-or-later (форк CoPots/HerPots), не удалять
│   ├── docs/                     # документация базы CoPots + potsy-port-spec.md
│   └── sdk/firmware/
│       ├── core/include/hg/{potsy_link.hpp,potsy_app.hpp}   # портируемое ядро
│       ├── core/src/{potsy_link.cpp,potsy_app.cpp}
│       ├── esp32/main/{port_potsy_ble.*,potsy_main.inc,board.cpp,main.cpp,...}
│       ├── esp32/boards/{xiaozhi-cube-154,zhengchen-154}/
│       ├── esp32/{platformio.ini,partitions.csv,tools/make_merged.py}
│       └── tests/test_potsy_link.cpp                        # hg_potsy_tests
├── release/firmware/             # merged.bin (обе платы) + SHA256SUMS.firmware
├── release/screenshots/          # скриншоты эмулятора (план 0.9)
└── scripts/                      # build-android.sh, build-firmware.sh, publish-release.sh, start-emulator.sh
```

## 4. Команды сборки и проверок

Android (хост al: JDK 17 `/usr/lib/jvm/default`, Android SDK `/home/al/Android/Sdk`,
`android/local.properties` с `sdk.dir=...`):

```bash
cd android
./gradlew assembleDemoDebug            # APK: app/build/outputs/apk/demo/debug/app-demo-debug.apk
./gradlew assembleProdDebug            # prod: живые провайдеры/AI Hub/настройки (prod-support) + AndroidTelephonyGateway
./gradlew testDemoDebugUnitTest        # 276 unit-тестов (JVM/Robolectric) на 51ca321
./gradlew :core:database:connectedDebugAndroidTest   # нужен эмулятор/устройство (AVD pots_test, API 34)
adb install -r app/build/outputs/apk/demo/debug/app-demo-debug.apk
```

Эмулятор: `bash scripts/start-emulator.sh pots_test` (headless, `-no-window -no-audio`, swiftshader).
Скрипт сборки: `bash scripts/build-android.sh` (`assembleDemoDebug testDemoDebugUnitTest`).

Прошивка (PlatformIO Core `/home/al/.local/bin/pio`, env'ы закреплены в `platformio.ini`):

```bash
cd firmware/sdk/firmware/esp32
pio run -e xiaozhi-cube-154
pio run -e zhengchen-154
python3 tools/make_merged.py xiaozhi-cube-154   # merged в release/firmware + SHA256SUMS
python3 tools/make_merged.py zhengchen-154
```

Host-тесты ядра прошивки (без платы):

```bash
cd firmware/sdk/firmware
cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Release
cmake --build build/host -j8
ctest --test-dir build/host --output-on-failure   # ctest 7/7 (проверено 2026-12-22)
```

Критерии успеха — в `AGENTS.md` (раздел «Команды проверки (гейты)») и
[docs/11](11_IMPLEMENTATION_PLAN.md). Прошивать физические платы без явного разрешения
владельца **запрещено** (AGENTS.md §9). Кубик — `/dev/ttyACM0` (автосброс), zhengchen —
`/dev/ttyUSB0` (CH340, только ручной BOOT+RST, `--before no_reset`, merged с `0x0`).

## 5. Что должен сделать второй (backend) агент

Статус на релизе `v0.1.0-alpha` (после E4 + E5 + R2): настройки/AI Hub/провайдеры/история агента,
маршрутизация LLM, оркестратор (ReAct/tool calling/подтверждения/трейсы), `DeviceTools`,
аудио-пайплайн (AudioRecord/VAD/STT/TTS/PTT), BLE-стек Potsy Link v1 и телефония Режима B в
`prod` реальные (`:core:prod-support` + `:core:engine-openai`). Безопасные заглушки (без
`NotImplementedError`) остались у Vault/RAG (SAF-дерево, RAG-индексация) и MCP-клиента; локальные
движки (LiteRT-LM, sherpa-onnx GigaAM/Piper) — следующие задачи (см. docs/10).
Остальное — по таблице.

Задача второго агента — заменить заглушки `Prod*` рабочими реализациями контрактов
`:core:contracts` (и, где нужно, добавить production-репозитории UI), **не меняя контракты и
не импортируя SDK в `feature/*`/`:app`** (AGENTS.md §1). UI-модули и компоненты дизайн-системы
написаны первым агентом (K2/K3/K4).

| Контракт (`:core:contracts`) | Prod-реализация (E2/E3) | Что осталось реализовать | Спека |
|---|---|---|---|
| `LlmProvider` | `ProdLlmProvider` + `RoutingLlmProvider` (профили/Air-Gap/`AgentSource` по endpoint; конфиг из `ProdAiStore`) | LiteRT-LM (`.litertlm`, NPU→GPU→CPU) и полноценный локальный движок; OpenAI-compatible путь готов (E1/E2/E3) | [04](04_AI_PROVIDERS_AND_MODELS.md) |
| `EmbeddingProvider` | `ProdEmbeddingProvider` (обёртка `OpenAiEmbeddingProvider`) | локальные эмбеддинги (ONNX) | [04](04_AI_PROVIDERS_AND_MODELS.md), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `SttProvider` | `ProdSttProvider` (обёртка `OpenAiSttProvider`) | GigaAM-v4 через `sherpa-onnx` (CTC/RNN-T int8, VAD, диаризация, «Мой голос») | [04](04_AI_PROVIDERS_AND_MODELS.md), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `TtsProvider` | `ProdTtsProvider` (обёртка `OpenAiTtsProvider`) | Piper через `sherpa-onnx` (голоса, preview, мультиспикер) | [04](04_AI_PROVIDERS_AND_MODELS.md) |
| `ModelCatalogRepository` | `ProdModelCatalogRepository` (OpenAI `/v1/models` через `LlmProvider`; остальные каталоги — seed) | каталоги HF `litert-community`, GigaAM, Piper; загрузка с Range+SHA-256, прогресс/пауза/удаление, SAF-импорт | [04](04_AI_PROVIDERS_AND_MODELS.md) |
| `AgentOrchestrator` | `DefaultAgentOrchestrator` (E3: ReAct, tool calling, ASK-подтверждения, трейсы, артефакты, звонок-предпросмотр, стикер-предложения, история в Room) | — (прототип готов) | [06](06_AGENT_TOOLS_AND_MCP.md) |
| `DeviceTools` | `DefaultDeviceTools` + `ProdToolDefinitions` + `PermissionResolver` (20 определений; рабочие vault/tasks/phone/contacts/calendar/companion/artifact/now, `web_search` — Air-Gap/не подключён) | RAG-поиск по транскриптам/заметкам (после E4), `web_search`-провайдер, остальные `ok=false` «не подключён в прототипе» | [06](06_AGENT_TOOLS_AND_MCP.md) |
| `McpClient` | `ProdMcpClient` (явные ошибки, реальный клиент — вне E2) | Streamable HTTP / SSE клиент, `tools/list`, `tools/call`; опц. локальный MCP-сервер на 127.0.0.1:8765 | [06](06_AGENT_TOOLS_AND_MCP.md) |
| `VaultRepository` | `ProdVaultRepository` (демо-заметки в памяти, SAF — вне E2) | SAF-дерево, чтение/запись MD + frontmatter, `[[wikilinks]]`, граф, синхронизация/конфликты | [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `RagEngine` | `ProdRagEngine` (пустой индекс/поиск без падений) | индексация Vault в FTS5 + `embeddings`, гибридный поиск BM25+vector+RRF | [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md), [03](03_DATABASE_AND_MIGRATIONS.md) |
| `AudioPipelineService` | `DefaultAudioPipelineService` + `PotsyAudioService` + `DefaultVoicePttController` (E4): `AudioRecord` 16 кГц PCM16 → energy-VAD/уровни → WAV `files/audio/` → `SttProvider` → Room+`Transcripts/…`; PTT `LISTENING→THINKING→SPEAKING` через `AgentOrchestrator`+`TtsProvider`+`AudioTrack`; авто-саммари/стикеры §8.1–8.2 (`SessionSummaryGenerator`) | Opus-кодек/ring buffer, BT и ESP32-маршруты захвата (AUDIO_UPLINK), локальные GigaAM/Piper, `AudioCleanupWorker` | [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `CompanionBleClient` | `ProdCompanionBleClient` → `PotsyBleTransport`/`AndroidPotsyBleTransport` + `PotsyLinkSession`/`PairingMachine`/`NotifyPump`/`CallActionHandler` (E5): GATT server (peripheral) Potsy Link v1 — реклама `Potsy`, 7 характеристик, bond SC passkey, фрейминг, `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`CALL_STATE`/`CALL_ACTION`/`OTA_CTRL`, 42 `@Test` | живое спаривание/обмен с прошитым кубиком на железе (не проверено); аудио-маршрут `AUDIO_UPLINK`/`AUDIO_DOWNLINK` Opus — транспорт готов, захват/AudioRecord→uplink — далее | [08](08_ESP32_S3_BLE_SPEC.md) |
| `TelephonyGateway` | `ProdTelephonyModule` → `AndroidTelephonyGateway` (Режим B) | Режим A (SIP/VoIP full-duplex, `SipCallEngine`), секретарь end-to-end, handsfree ESP32, плагин-хук Режим C; Режим B (CallScreening, журнал, WorkManager-расписание, `ScheduledCallWorker`) уже реализован | [07](07_TELEPHONY_SPEC.md) |
| `PulseRepository`, `StickerRepository`, `AgentRepository`, `AiHubRepository`, `CompanionRepository`, `TelephonyRepository`, `SettingsRepository` | `Prod*Repository` в `:core:prod-support`: `Settings`, `AiHub`, `Agent` (Room), `Pulse`/`Sticker` (демо-в-памяти) — живые; `Companion`/`Telephony` — реальные/обёртки (`ProductionTelephonyRepository`, `ProdCompanionRepository`) | персистентность Pulse/Sticker на реальных данных (после E4), остальное — по месту | [03](03_DATABASE_AND_MIGRATIONS.md), [04](04_AI_PROVIDERS_AND_MODELS.md), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |

Дополнительно (системные точки): манифест `:app` содержит `MainActivity`, `INTERNET` и
`usesCleartextTraffic="true"` (`app/src/main/AndroidManifest.xml`, `allowBackup="false"`);
манифест `:feature:telephony`
уже объявляет `PotsyCallScreeningService`, `PotsyCallForegroundService` (`microphone`) и
`TelephonyActionReceiver` с набором разрешений (docs/07 §11). `PotsyAudioService` (`ForegroundService`, `microphone`/`connectedDevice`, «Стоп») уже объявлен в
`core/prod-support/src/main/AndroidManifest.xml` (E4); BLE-транспорт `AndroidPotsyBleTransport` —
в составе приложения (E5). Остальные точки — **план**:
`VaultIndexWorker`/`AudioCleanupWorker` (WorkManager), `PotsyNotificationChannels` (общий набор каналов). Точные имена/пакеты — предложение,
зафиксировано в [07](07_TELEPHONY_SPEC.md) и [10](10_BACKEND_AGENT_TASKLIST.md); менять
контракты `:core:contracts` под них не требуется.

Порядок внедрения движка (правило DI из docs/01 §6):
1. Новый модуль-движок (пример уже есть: `:core:engine-openai`), например `:core:engine-litert`,
   `:core:engine-sherpa`, `:core:telephony-sip` — зависит от `:core:contracts`, `:core:model`,
   `:core:common`, `:core:security`, `:core:database`; SDK-зависимости добавляются только в
   `android/gradle/libs.versions.toml` (AGENTS.md §5) и подключаются как
   `prodImplementation(project(":core:engine-..."))` в `android/app/build.gradle.kts`.
2. Реализация контракта в модуле (класс `@Inject constructor(...)`).
3. В `app/src/prod/.../ProdBindingsModule.kt` заменить `@Provides` заглушки `Prod*` на
   реальный класс/модуль-движок (как сделано в E2 для `:core:prod-support`: `@Provides` в
   `ProdBindingsModule` → фабрика в `di/` модуля-движка).
4. `./gradlew assembleProdDebug testDemoDebugUnitTest` остаются зелёными; demo-поведение не
   меняется (mock-модуль не трогается, если меняется контракт — сначала обновите mock).

Ограничения: контракты `:core:model`/`:core:contracts` — JVM-only (без `android.*`, docs/01 §7);
 новые поля добавляются с дефолтами и с миграцией БД (docs/03); все внешние вызовы — через
профиль маршрутизации и Air-Gap (docs/09); звонки и изменяющие действия — только с подтверждением.

## 6. Чеклист этапов MVP → v1 → v2

Полный бэклог с зависимостями и DoD — [docs/10](10_BACKEND_AGENT_TASKLIST.md). Здесь — сжатый
чеклист для контроля.

**MVP (M1a, «локальное ядро работает на устройстве»)**
- [x] `:core:designsystem` компоненты + `PotsyParticleAvatar` (7 состояний, аудио-реактивность) и
      `SpatialShell` с 5 пространствами присутствуют в коде (задачи 0.5–0.6, коммиты K2/K3).
- [x] OpenAI-compatible адаптер: `/v1/models`, `/v1/chat/completions` SSE + tool calling,
      `/v1/embeddings`, `/v1/audio/transcriptions`, `/v1/audio/speech` — реализовано в
      `:core:engine-openai` (E1, 62 unit-теста) и подключено к контрактам через
      `:core:prod-support` (E2, `51ca321`); ключи — в `SafeStorage` (DataStore), `ConfigExporter`
      round-trip без ключей (2 теста `:core:security`). Живые вызовы провайдеров агентами не
      выполняются (правило владельца).
- [ ] LiteRT-LM: каталог HF `litert-community`, загрузка с Range+SHA-256, SAF-импорт, бэкенд
      Auto NPU→GPU→CPU, RAM-гейт, бенчмарк TTFT/tok/s.
- [ ] GigaAM-v4 через `sherpa-onnx` (CTC int8 + RNN-T int8), VAD, диаризация по маршруту +
      speaker embedding, «Мой голос».
- [ ] Piper TTS через `sherpa-onnx` (каталог, превью, скорость/паузы).
- [ ] `VaultRepository` (SAF) + `RagEngine` (FTS5 BM25 + vector + RRF) на реальных данных;
      `VaultIndexWorker`.
- [ ] `AudioPipelineService` как `ForegroundService` (`microphone`), Opus ring buffer, склейка
      сессий, автосохранение транскрипта в Vault (`Transcripts/`), авто-саммари.
- [x] `AgentOrchestrator` (ReAct) + `DeviceTools` (20 определений; рабочие vault/tasks/phone/
      contacts/calendar/companion/artifact/now) + `PermissionResolver` + подтверждения — E3
      (`DefaultAgentOrchestrator`, `DefaultDeviceTools`, `ProdToolDefinitions`); RAG-поиск по
      транскриптам и `web_search`-провайдер — после E4; MCP — отдельная задача.
- [ ] `CompanionBleClient`: GATT server Potsy Link v1, спаривание SC passkey, UI_STATE/CHAT/
      PTT/аудио; проверка на реальной плате — только с разрешения владельца.
- [ ] Гейты: `assembleDemoDebug`, `assembleProdDebug`, `testDemoDebugUnitTest`,
      `:core:database:connectedDebugAndroidTest`, `pio run` ×2, `ctest`.

**v1 (M1b, «полный продукт v1»)**
- [x] `Prod*Repository` для 7 UI-репозиториев (история чата/трейсы/артефакты, стикеры,
      дайджест, AI Hub настройки, компаньон, телефония, настройки/приватность): E2 —
      `ProdSettingsRepository`, `ProdAiHubRepository`, `ProdAgentRepository` (Room), обёртки
      `ProdPulseRepository`/`ProdStickerRepository`/`ProdCompanionRepository`, плюс
      `ProductionTelephonyRepository`; персистентность Pulse/Sticker — с E4.
- [ ] Стикеры: извлечение строгими JSON-схемами, accept → CalendarContract/Tasks/Vault-заметка,
      уведомление на ESP32 (`STICKER_ALERT`), «Итоги дня», обещания.
- [ ] Телефония Режим A (SIP-мост, полный дуплекс, исходящий звонок агента, транскрипт с
      диаризацией), Режим B (`CallScreeningService`, «Занят» → секретарь, Assisted Dialer),
      `ScheduledCallWorker`, handsfree через ESP32, уведомления с действиями.
- [ ] MCP-клиент (Streamable HTTP/SSE) + локальный MCP-сервер (127.0.0.1:8765).
- [ ] Air-Gap: `NetworkGate` + `network_log` с `blockedByAirGap` (ротация до 1000 записей) —
      сделано в E1/E2 для OpenAI-клиента; остальным клиентам (MCP, HF, веб-поиск) — предстоит;
      UI-индикатор — по готовности.
- [ ] SQLCipher для `potsy.db` (миграция существующей БД, см. docs/03), автоудаление аудио
      (`AudioCleanupWorker`), бэкап/экспорт.

**v2 (M2)**
- [ ] OTA прошивки по BLE (`OTA_CTRL` begin/chunk/end поверх v1 info/reboot).
- [ ] Режим C (плагин `PluginTelephonyBridge`) — экспериментальный.
- [ ] Оптимизация батареи (duty-cycle, авто-выгрузка моделей, particle budget), Macrobenchmark.
- [ ] Релизная подпись, Play-подобные проверки, CI/GitHub Actions.

## 7. С чего начать второму агенту (порядок чтения и действий)

1. Прочитайте `AGENTS.md` (правила и гейты) и [docs/01](01_ARCHITECTURE.md) (§3.3 контракты,
   §6 DI mock→prod).
2. Возьмите верхнюю незавершённую задачу из [docs/10](10_BACKEND_AGENT_TASKLIST.md) (E1 —
   `:core:engine-openai` и E2 — `:core:prod-support` сделаны; далее MVP-2 — LiteRT; MVP-3 —
   `sherpa-onnx` STT/TTS; MVP-4 — Vault/RAG; MVP-5 — аудио-сервис; MVP-6 — оркестратор/инструменты;
   MVP-7 — BLE; MVP-8 — телефония, Режим B реализован).
3. Проверьте на текущем коде, что контракт вам подходит; если нужны поля — добавляйте их в
   `:core:model` с дефолтами и (при персистентности) миграцию БД по [docs/03](03_DATABASE_AND_MIGRATIONS.md).
4. Создайте модуль-движок и реализуйте контракт; протестируйте без реальной сети
   (MockWebServer/фейковые адаптеры/локальные файлы) — платные генерации запрещены.
5. Подключите в `ProdBindingsModule`, прогоните `assembleProdDebug`,
   `assembleDemoDebug`, `testDemoDebugUnitTest`.
6. Отчёт: статус, изменённые/добавленные файлы, вывод гейтов (с числами), открытые вопросы.
   Артефакты/коммиты — локально; пушить без указания владельца не нужно.

Точка входа в UI-код: `PotsyApplication` → `MainActivity` → `SpatialShell(repos)` с `PotsySpace`
(PULSE, CORE, STICKERS, VAULT, LINK).
Состояние экранов — только через репозитории из `:core:contracts` и `:core:model`;
переключение `demo`/`prod` — через flavor `mode` (`./gradlew assembleDemoDebug` vs
`assembleProdDebug`), локальный `appMode` доступен через `@Named("appMode")`.