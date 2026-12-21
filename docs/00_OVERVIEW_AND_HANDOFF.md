# 00 — Обзор проекта и передача второму агенту (handoff)

Статус: рабочий документ передачи. Состояние зафиксировано на коммитах
`25fdd87` (Android-фундамент K1) и `878ca24` (прошивка Potsy Link v1), ветка `main`,
дата среза — 2026-12-21. Всё, что в репозитории ещё не написано, помечено **(план)**:
у такого пункта указан целевой контракт/класс из `:core:contracts` / `:core:model`
или спецификация из `docs/01`, `docs/02`, `docs/08`.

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

### 2.1. Android: `android/` (коммит `25fdd87`)

Что собирается и проверяется сейчас:

| Модуль | Фактическое содержимое | Статус |
|---|---|---|
| `:core:model` | 13 файлов: `Recording.kt`, `Sticker.kt`, `Agent.kt`, `Ai.kt`, `Vault.kt`, `Telephony.kt`, `Companion.kt`, `PotsyGatt.kt`, `BleFrames.kt`, `BleFrameCodec.kt`, `Privacy.kt`, `Ui.kt`, `Digest.kt` | готово |
| `:core:common` | `AppResult`, `DispatcherProvider`/`AppDispatchers`, `AudioLevelBus`, `AppLogger`, `ClockProvider`/`SystemClockProvider`, `Formatters`, `SecretPatterns` | готово |
| `:core:contracts` | 6 файлов: `Providers.kt`, `VaultContracts.kt`, `AgentContracts.kt`, `TelephonyContracts.kt`, `CompanionContracts.kt`, `UiRepositories.kt` — все 20 контрактов | готово |
| `:core:security` | `CryptoManager`, `KeystoreCryptoManager` (AES-256-GCM), `SafeStorage`/`DataStoreSafeStorage`, `SecretRedactor`, `ConfigExporter` | готово |
| `:core:database` | Room v1: 16 `@Entity`, 14 DAO, `Converters`, `Fts5Callback`, `FtsIndex`, `PotsyMigrations.MIGRATION_1_2`, `schemas/.../1.json`, 10 unit + 4 instrumented теста | готово |
| `:core:mock` | `MockContractsModule` (@Binds всех 20 контрактов) + `MockLlmProvider`, `MockEmbeddingProvider`, `MockSttProvider`, `MockTtsProvider`, `MockModelCatalogRepository`, `MockAgentOrchestrator`, `MockMcpClient`, `MockDeviceTools`, `MockVaultRepository`, `MockRagEngine`, `MockAudioPipelineService`, `MockCompanionBleClient`, `MockTelephonyGateway`, 7 mock-репозиториев UI, фикстуры (`AiFixtures`, `RecordingStickerFixtures`, `VaultFixtures`, `SystemFixtures`) | готово |
| `:core:designsystem` | **только тема**: `theme/PotsyColors.kt` (`PotsyColors`, `LocalPotsyColors`, `LocalReducedMotion`), `theme/PotsyTheme.kt` (`PotsyTheme`, `PotsyBackground`). Компоненты, аватар, dock, deck — **(план)** по [docs/02](02_DESIGN_SYSTEM.md) | частично |
| `:app` | `PotsyApplication` (`@HiltAndroidApp`), `MainActivity` (edge-to-edge, `PotsyTheme` → `PotsyBackground` → текст «POTSY»), `AppCoreModule`, `DemoBindingsModule` (flavor `demo`), `ProdBindingsModule` + `ProdStubs.kt` (flavor `prod`), flavors `demo`/`prod` | каркас |
| `:feature:pulse`, `core-agent`, `stickers`, `vault`, `ai-hub`, `companion`, `telephony`, `settings` | только `build.gradle.kts` (пустые source-set'ы). Экраны, ViewModel, `SpatialShell` — **(план)**, задачи 0.6 в [docs/11](11_IMPLEMENTATION_PLAN.md) | план |

Проверенные гейты на `25fdd87` (независимое ревью Linus, задача `t_11654887`):

- `./gradlew assembleDemoDebug` → `BUILD SUCCESSFUL`, APK
  `android/app/build/outputs/apk/demo/debug/app-demo-debug.apk` (18 591 197 Б);
  `assembleProdDebug` — зелёный (заглушки компилируются).
- `./gradlew testDemoDebugUnitTest` → **70** unit-тестов, 0 падений: `:core:model` 12,
  `:core:common` 6, `:core:security` 2, `:core:database` 10 (`DatabaseTest` 7 + `JdbcFts5Test` 3),
  `:core:mock` 40 (`AgentOrchestratorTest` 13, `DeviceLinkTest` 11, `MockProvidersTest` 2,
  `RepositoriesTest` 14).
- `./gradlew :core:database:connectedDebugAndroidTest` на AVD `pots_test` (API 34) →
  **4/4**: `FtsIndexInstrumentedTest` (3) + `Migration1To2Test` (1).
- Demo-APK ставится и стартует на эмуляторе без крэшей (topResumedActivity `MainActivity`).

Важные факты реализации, которые нельзя «потерять» при доработке:

1. **FTS5 только на bundled SQLite.** Системный SQLite Android (3.39 на API 34) собран без
   модуля fts5, поэтому `PotsyDatabase.build()` ставит `BundledSQLiteDriver()`
   (`androidx.sqlite:sqlite-bundled:2.6.2`) и `Fts5Callback`. `PotsyDatabase.inMemory()` (для
   JVM/Robolectric тестов) FTS-таблицы не создаёт — FTS5 покрыт `JdbcFts5Test` (sqlite-jdbc) и
   instrumented-тестами на устройстве. Подробно — [docs/03](03_DATABASE_AND_MIGRATIONS.md).
2. **`apiKey` — `String`** в `OpenAiProvider`/`LlmProviderConfig`; в `model_configs`,
   `mcp_servers` и `network_log` секретов быть не должно: ключи живут только в `SafeStorage`
   (шифрованный DataStore поверх Android Keystore).
3. **`prod`-flavor** связывает каждый контракт с классом из `ProdStubs.kt`, который кидает
   `NotImplementedError("подключить движок: ...")`. Это ваша точка замены: реализовали движок —
   убрали соответствующий `Prod*`-стаб и подключили реальный `@Binds`.
4. **`DemoBindingsModule` не подключает `MockContractsModule` вручную** — модуль `:core:mock`
   попадает в `demo` через `add("demoImplementation", project(":core:mock"))` и Hilt находит
   `MockContractsModule` (`@InstallIn(SingletonComponent::class)`) на classpath. В `prod`
   `:core:mock` отсутствует, поэтому дубликатов привязок нет.
5. **`MainActivity` пока показывает заглушку-текст** — это ожидаемо для этапа K1; экран
   заменяется в задаче 0.6 (`SpatialShell`).
6. **Версия БД — 1**, а `MIGRATION_1_2` уже зарегистрирована в билдере как шаблон и проверена
   `Migration1To2Test` (миграция вызывается тестом напрямую, `VERSION` ещё не поднимали).

### 2.2. Прошивка: `firmware/` (коммит `878ca24`, отчёт `t_d32304dc`)

- Ядро Potsy Link (без платформы): `firmware/sdk/firmware/core/include/hg/potsy_link.hpp`,
  `core/src/potsy_link.cpp` — фрейминг `[len:u16le][payload]` (CTRL ≤ 512 Б, JSON ≤ 2048 Б,
  нарезка по `MTU-3`, MTU 247), все опкоды CTRL, JSON-схемы `UI_STATE`/`CHAT_STREAM`/
  `STICKER_ALERT`/`OTA_CTRL`, `GestureDetector` (CLICK/DOUBLE/LONG/HOLD), `device_id_from_mac`,
  `make_pair_code`.
- Приложение: `core/include/hg/potsy_app.hpp`, `core/src/potsy_app.cpp` — экраны
  Idle/Agent/Stickers/Call/Menu, кнопочная таблица, привязка, чат/стикер/звонок/OTA, офлайн-демо.
- ESP32-порт: `esp32/main/port_potsy_ble.{hpp,cpp}` (NimBLE central, LE SC passkey-entry only,
  bond в NVS), `esp32/main/potsy_main.inc`, `esp32/main/main.cpp`, `esp32/main/board.cpp`
  (раскладка кнопок TALK=GPIO0, UP=GPIO40 кубик / GPIO10 zhengchen, DOWN=GPIO39),
  `esp32/boards/xiaozhi-cube-154/sdkconfig.defaults`, `esp32/boards/zhengchen-154/sdkconfig.defaults`.
- Host-тесты: `firmware/sdk/firmware/tests/test_potsy_link.cpp` — `hg_potsy_tests` (19/19,
  зарегистрирован в `firmware/sdk/firmware/CMakeLists.txt`), те же кейсы входят в `hg_core_tests`
  (828 проверок), `hg_copots_tests` — 68; `ctest` — 7/7.
- Сборки `pio run -e xiaozhi-cube-154` и `-e zhengchen-154` — `SUCCESS`; юнит-бины 852 144 Б и
  855 856 Б в слоте `ota_0 0x1f0000` (2 031 616 Б); RAM 10.7% / 10.8%, Flash 41.9% / 42.1%.
  Merged-образы и суммы:
  `release/firmware/potsy-xiaozhi-cube-154-merged.bin` (983 216 Б, sha256
  `d56f3965…1ee1e`), `release/firmware/potsy-zhengchen-154-merged.bin` (986 928 Б, sha256
  `960c1d0b…367fa`), `release/firmware/SHA256SUMS.firmware`.
- **На железе не проверялось**: платы не прошивались (AGENTS.md §9 — только с разрешения
  владельца), живая BLE-связка с телефоном не проверялась (на стороне Android ещё нет
  `CompanionBleClient`-реализации).

### 2.3. Документация `docs/`

Есть: `ORIGINAL_BRIEF.md`, `USER_ADDENDUM.md`, `01_ARCHITECTURE.md`, `02_DESIGN_SYSTEM.md`,
`08_ESP32_S3_BLE_SPEC.md`, `11_IMPLEMENTATION_PLAN.md` и этот пакет — `00`, `03`–`07`, `09`, `10`.
Несоответствие кода и docs проверяется на ревью (grep имён классов/путей/таблиц/UUID); при
расхождении правится docs (или код, если ошибка в коде).

## 3. Карта репозитория

```text
Potsy-Project/
├── AGENTS.md                     # контракт агентов, правила, гейты
├── README.md
├── docs/                         # 00..11 + ORIGINAL_BRIEF + USER_ADDENDUM
├── android/
│   ├── settings.gradle.kts       # 16 модулей
│   ├── gradle/libs.versions.toml # version catalog (AGP 9.1.1, Kotlin 2.2.10, Room 2.8.5, ...)
│   ├── app/                      # PotsyApplication, MainActivity, DI, flavors demo/prod
│   │   └── src/{main,demo,prod}/java/com/potslab/potsy/...
│   ├── core/
│   │   ├── model/                # чистые data-классы и enum'ы (JVM)
│   │   ├── common/               # AppResult, AudioLevelBus, SecretPatterns, ...
│   │   ├── contracts/            # все интерфейсы для prod-реализаций
│   │   ├── designsystem/         # пока только theme/ (остальное — план, docs/02)
│   │   ├── security/             # Keystore, SafeStorage, SecretRedactor, ConfigExporter
│   │   ├── database/             # Room + FTS5; schemas/<db>/1.json; androidTest/
│   │   └── mock/                 # mock-реализации всех контрактов + фикстуры + тесты
│   └── feature/                  # 8 модулей: пока только build.gradle.kts (план 0.6)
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
./gradlew assembleProdDebug            # prod-заглушки компилируются
./gradlew testDemoDebugUnitTest        # 70 unit-тестов (JVM/Robolectric)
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
ctest --test-dir build/host --output-on-failure   # ctest 7/7 в прошлом прогоне
```

Критерии успеха — в `AGENTS.md` (раздел «Команды проверки (гейты)») и
[docs/11](11_IMPLEMENTATION_PLAN.md). Прошивать физические платы без явного разрешения
владельца **запрещено** (AGENTS.md §9). Кубик — `/dev/ttyACM0` (автосброс), zhengchen —
`/dev/ttyUSB0` (CH340, только ручной BOOT+RST, `--before no_reset`, merged с `0x0`).

## 5. Что должен сделать второй (backend) агент

Задача второго агента — заменить `Prod*`-заглушки рабочими реализациями контрактов
`:core:contracts` (и, где нужно, добавить production-репозитории UI), **не меняя контракты и
не импортируя SDK в `feature/*`/`:app`** (AGENTS.md §1). UI-модули и компоненты дизайн-системы
пишутся параллельно первым агентом (задачи 0.5–0.7 в docs/11); до их появления `feature/*`
пусты, а `MainActivity` — заглушка.

| Контракт (`:core:contracts`) | Prod-стаб сейчас | Что нужно реализовать | Спека |
|---|---|---|---|
| `LlmProvider` | `ProdLlmProvider` | OpenAI-compatible SSE + tool calling; LiteRT-LM (`.litertlm`, NPU→GPU→CPU) | [04](04_AI_PROVIDERS_AND_MODELS.md) |
| `EmbeddingProvider` | `ProdEmbeddingProvider` | локальные эмбеддинги / `/v1/embeddings` | [04](04_AI_PROVIDERS_AND_MODELS.md), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `SttProvider` | `ProdSttProvider` | GigaAM-v4 через `sherpa-onnx` (CTC/RNN-T int8, VAD, диаризация, «Мой голос»), cloud `/v1/audio/transcriptions` | [04](04_AI_PROVIDERS_AND_MODELS.md), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `TtsProvider` | `ProdTtsProvider` | Piper через `sherpa-onnx` (голоса, preview, мультиспикер), cloud `/v1/audio/speech` | [04](04_AI_PROVIDERS_AND_MODELS.md) |
| `ModelCatalogRepository` | `ProdModelCatalogRepository` | каталоги HF `litert-community`, GigaAM, Piper; загрузка с Range+SHA-256, прогресс/пауза/удаление, SAF-импорт | [04](04_AI_PROVIDERS_AND_MODELS.md) |
| `AgentOrchestrator` | `ProdAgentOrchestrator` | ReAct/Function Calling цикл, права, подтверждения, артефакты, звонок-предпросмотр, стикер-предложения | [06](06_AGENT_TOOLS_AND_MCP.md) |
| `DeviceTools` | `ProdDeviceTools` | 11 встроенных инструментов (Vault/Transcripts/Calendar/Contacts/Tasks/Telephony/Web/Companion/Artifacts) + матрица `PermissionLevel` | [06](06_AGENT_TOOLS_AND_MCP.md) |
| `McpClient` | `ProdMcpClient` | Streamable HTTP / SSE клиент, `tools/list`, `tools/call`; опц. локальный MCP-сервер на 127.0.0.1:8765 | [06](06_AGENT_TOOLS_AND_MCP.md) |
| `VaultRepository` | `ProdVaultRepository` | SAF-дерево, чтение/запись MD + frontmatter, `[[wikilinks]]`, граф, синхронизация/конфликты | [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `RagEngine` | `ProdRagEngine` | индексация Vault в FTS5 + `embeddings`, гибридный поиск BM25+vector+RRF | [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md), [03](03_DATABASE_AND_MIGRATIONS.md) |
| `AudioPipelineService` | `ProdAudioPipelineService` | `ForegroundService` (`microphone|connectedDevice`), Opus ring buffer, VAD, склейка сессий, сохранение в Vault | [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |
| `CompanionBleClient` | `ProdCompanionBleClient` | GATT server (peripheral) Potsy Link v1: реклама `Potsy`, 7 характеристик, bond SC passkey, фрейминг `BleFrameCodec`, аудио Opus 60 мс, `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`CALL_STATE`/`OTA_CTRL` | [08](08_ESP32_S3_BLE_SPEC.md) |
| `TelephonyGateway` | `ProdTelephonyGateway` | Режим A (SIP/VoIP full-duplex), Режим B (CallScreeningService + Assisted Dialer), секретарь, расписание (`ScheduledCallWorker`), handsfree ESP32, плагин-хук Режим C | [07](07_TELEPHONY_SPEC.md) |
| `PulseRepository`, `StickerRepository`, `AgentRepository`, `AiHubRepository`, `CompanionRepository`, `TelephonyRepository`, `SettingsRepository` | `Prod*Repository` | production-репозитории поверх Room/DataStore/контрактов; UI-модели без изменений контрактов | [03](03_DATABASE_AND_MIGRATIONS.md), [04](04_AI_PROVIDERS_AND_MODELS.md), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) |

Дополнительно (системные точки и сервисы, которых сейчас нет в манифесте — там только
`MainActivity`; в `app/src/main/AndroidManifest.xml` объявлены `allowBackup="false"`, Hilt,
edge-to-edge):
`PotsyAudioService` (`ForegroundService`, `microphone`/`connectedDevice`),
`PotsyCallScreeningService` (`CallScreeningService`, роль `ROLE_CALL_SCREENING`),
`ScheduledCallWorker`/`VaultIndexWorker`/`AudioCleanupWorker` (WorkManager),
`PotsyBleServerService` (GATT server + foreground `connectedDevice`), BroadcastReceiver'ы
телефонии, `PotsyNotificationChannels`. Точные имена/пакеты — предложение, зафиксировано в
[07](07_TELEPHONY_SPEC.md) и [10](10_BACKEND_AGENT_TASKLIST.md); менять контракты `:core:contracts`
под них не требуется.

Порядок внедрения движка (правило DI из docs/01 §6):
1. Новый модуль-движок, например `:core:engine-openai`, `:core:engine-litert`,
   `:core:engine-sherpa`, `:core:telephony-sip` — зависит от `:core:contracts`, `:core:model`,
   `:core:common`, `:core:security`, `:core:database`; SDK-зависимости добавляются только в
   `android/gradle/libs.versions.toml` (AGENTS.md §5) и подключаются как
   `prodImplementation(project(":core:engine-..."))` в `android/app/build.gradle.kts`.
2. Реализация контракта в модуле (класс `@Inject constructor(...)`).
3. В `app/src/prod/.../ProdBindingsModule.kt` заменить `@Binds` с `Prod*` на реальный класс;
   удалить соответствующий стаб из `ProdStubs.kt`.
4. `./gradlew assembleProdDebug testDemoDebugUnitTest` остаются зелёными; demo-поведение не
   меняется (mock-модуль не трогается, если меняется контракт — сначала обновите mock).

Ограничения: контракты `:core:model`/`:core:contracts` — JVM-only (без `android.*`, docs/01 §7);
 новые поля добавляются с дефолтами и с миграцией БД (docs/03); все внешние вызовы — через
профиль маршрутизации и Air-Gap (docs/09); звонки и изменяющие действия — только с подтверждением.

## 6. Чеклист этапов MVP → v1 → v2

Полный бэклог с зависимостями и DoD — [docs/10](10_BACKEND_AGENT_TASKLIST.md). Здесь — сжатый
чеклист для контроля.

**MVP (M1a, «локальное ядро работает на устройстве»)**
- [ ] `:core:designsystem` компоненты + `PotsyParticleAvatar` (7 состояний, аудио-реактивность) и
      `SpatialShell` с 5 пространствами присутствуют в коде (задачи 0.5–0.6, первый агент) —
      *зависимость для приёмки UI, не для запуска движков*.
- [ ] OpenAI-compatible адаптер: `/v1/models`, `/v1/chat/completions` SSE + tool calling,
      `/v1/embeddings`, `/v1/audio/transcriptions`, `/v1/audio/speech`; ключи — в `SafeStorage`;
      `ConfigExporter` round-trip без ключей.
- [ ] LiteRT-LM: каталог HF `litert-community`, загрузка с Range+SHA-256, SAF-импорт, бэкенд
      Auto NPU→GPU→CPU, RAM-гейт, бенчмарк TTFT/tok/s.
- [ ] GigaAM-v4 через `sherpa-onnx` (CTC int8 + RNN-T int8), VAD, диаризация по маршруту +
      speaker embedding, «Мой голос».
- [ ] Piper TTS через `sherpa-onnx` (каталог, превью, скорость/паузы).
- [ ] `VaultRepository` (SAF) + `RagEngine` (FTS5 BM25 + vector + RRF) на реальных данных;
      `VaultIndexWorker`.
- [ ] `AudioPipelineService` как `ForegroundService` (`microphone`), Opus ring buffer, склейка
      сессий, автосохранение транскрипта в Vault (`Transcripts/`), авто-саммари.
- [ ] `AgentOrchestrator` (ReAct) + `DeviceTools` (11 инструментов) + матрица прав + подтверждения.
- [ ] `CompanionBleClient`: GATT server Potsy Link v1, спаривание SC passkey, UI_STATE/CHAT/
      PTT/аудио; проверка на реальной плате — только с разрешения владельца.
- [ ] Гейты: `assembleDemoDebug`, `assembleProdDebug`, `testDemoDebugUnitTest`,
      `:core:database:connectedDebugAndroidTest`, `pio run` ×2, `ctest`.

**v1 (M1b, «полный продукт v1»)**
- [ ] `Prod*Repository` для всех 7 UI-репозиториев (история чата/трейсы/артефакты, стикеры,
      дайджест, AI Hub настройки, компаньон, телефония, настройки/приватность).
- [ ] Стикеры: извлечение строгими JSON-схемами, accept → CalendarContract/Tasks/Vault-заметка,
      уведомление на ESP32 (`STICKER_ALERT`), «Итоги дня», обещания.
- [ ] Телефония Режим A (SIP-мост, полный дуплекс, исходящий звонок агента, транскрипт с
      диаризацией), Режим B (`CallScreeningService`, «Занят» → секретарь, Assisted Dialer),
      `ScheduledCallWorker`, handsfree через ESP32, уведомления с действиями.
- [ ] MCP-клиент (Streamable HTTP/SSE) + локальный MCP-сервер (127.0.0.1:8765).
- [ ] Air-Gap: перехватчик сети, `network_log` с `blockedByAirGap`, UI-индикатор.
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
2. Возьмите верхнюю незавершённую задачу из [docs/10](10_BACKEND_AGENT_TASKLIST.md) (MVP-1 —
   фонд сети и OpenAI-compatible адаптер; MVP-2 — LiteRT; MVP-3 — `sherpa-onnx` STT/TTS;
   MVP-4 — Vault/RAG; MVP-5 — аудио-сервис; MVP-6 — оркестратор/инструменты; MVP-7 — BLE;
   MVP-8 — телефония).
3. Проверьте на текущем коде, что контракт вам подходит; если нужны поля — добавляйте их в
   `:core:model` с дефолтами и (при персистентности) миграцию БД по [docs/03](03_DATABASE_AND_MIGRATIONS.md).
4. Создайте модуль-движок и реализуйте контракт; протестируйте без реальной сети
   (MockWebServer/фейковые адаптеры/локальные файлы) — платные генерации запрещены.
5. Подключите в `ProdBindingsModule`, удалите стаб, прогоните `assembleProdDebug`,
   `assembleDemoDebug`, `testDemoDebugUnitTest`.
6. Отчёт: статус, изменённые/добавленные файлы, вывод гейтов (с числами), открытые вопросы.
   Артефакты/коммиты — локально; пушить без указания владельца не нужно.

Точка входа в текущий UI-код (когда его допишет первый агент): `PotsyApplication` →
`MainActivity` → `SpatialShell` (план) с `PotsySpace` (PULSE, CORE, STICKERS, VAULT, LINK).
Состояние экранов — только через репозитории из `:core:contracts` и `:core:model`;
переключение `demo`/`prod` — через flavor `mode` (`./gradlew assembleDemoDebug` vs
`assembleProdDebug`), локальный `appMode` доступен через `@Named("appMode")`.
