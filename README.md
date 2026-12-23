# Potsy-Project

**Potsy-Project** — персональный ИИ-ассистент и «второй мозг» Local-First: нативное Android-приложение
(Kotlin + Jetpack Compose) в связке с носимым устройством-компаньоном на **ESP32-S3** (кубик
`xiaozhi-cube-154` и `zhengchen-154`) по BLE.

- Приложение: `android/` — мультимодульный Gradle-проект, все экраны живые и интерактивные
  на демо-бэкенде (`demo` flavor, `:core:mock`), готовые контракты (`:core:contracts`) для
  подключения настоящих движков (LLM/STT/TTS/эмбеддинги/BLE/SIP).
- Прошивка: `firmware/` — ESP-IDF/PlatformIO прошивка для обеих плат с кнопочным управлением,
  экранным UI и BLE-протоколом Potsy Link; собрана поверх проверенной базы
  [CoPots](https://github.com/potslab/CoPots) (GPL-3.0-or-later).
- Документация: `docs/` — 12 файлов: архитектура, дизайн-система, БД, AI-провайдеры, аудио/Vault/RAG,
  инструменты/MCP, телефония, BLE-спека, безопасность, бэклог и план реализации.

## Что умеет (первая поставка)

**Android (`demo` flavor):**
- `Core` — персональный агент: 3D-аватар из частиц (`PotsyParticleAvatar`), потоковый чат,
  трейс вызовов инструментов, карточки-артефакты, предпросмотр звонка, PTT.
- `Pulse` — лента дня, HUD-статус (BLE, REC, режим), стикеры на свайпах, детальный экран
  встречи (waveform, саммари, транскрипт с диаризацией, стикеры), «Итоги дня», «Фраза дня».
- `Stickers` — проактивные карточки действий (TASK, CALENDAR_EVENT, NOTE_IDEA, CONTACT,
  PROMISE, CALL_DRAFT, QUOTE) с принятием/редактированием/отклонением и архивом.
- `Vault` — Obsidian-совместимое хранилище: дерево, Markdown-просмотр/редактор, граф связей,
  гибридный поиск; подключение папки через SAF.
- `Link` — устройство ESP32-S3 (спаривание, живое превью экрана, раскладка кнопок, OTA),
  телефония (режимы A/B/C, предпросмотр звонка, активный ИИ-звонок с транскриптом,
  «Занят — автоприём агентом», журнал, расписание звонков, секретарь), AI Hub (профили
  маршрутизации, OpenAI-compatible провайдеры, LiteRT-LM + Hugging Face, GigaAM-v4, Piper),
  инструменты/MCP/приватность.
- Настоящие системные точки Android: `CallScreeningService`, чтение журнала звонков и
  контактов, планировщик звонков (WorkManager), проверка ролей и разрешений.

**Прошивка (обе платы):**
- Экран 240×240: часы/идл, агент (баблы, статус), стикеры, звонок (входящий/активный),
  меню (яркость, звук, язык, справка по кнопкам, диагностика).
- Кнопки: TALK (GPIO0), UP (GPIO40 кубик / GPIO10 zheng), DOWN (GPIO39) — клик, двойной клик,
  удержание; PTT-запись Opus 16 кГц.
- BLE GATT «Potsy Link» (см. `docs/08_ESP32_S3_BLE_SPEC.md`): аудио вверх/вниз, CTRL-события,
  UI-состояние, чат-стрим, алерты стикеров, OTA-контроль. Без телефона прошивка полностью
  работает в офлайн-демо (навигация кнопками, экраны, часы).

## Быстрый старт

### Android

```bash
cd android
./gradlew assembleDemoDebug          # APK: app/build/outputs/apk/demo/debug/app-demo-debug.apk
./gradlew testDemoDebugUnitTest      # unit-тесты (включая Room-схемы/миграции где применимо)
adb install -r app/build/outputs/apk/demo/debug/app-demo-debug.apk
```

Требования: JDK 17+, Android SDK с `platforms/android-36` и `build-tools/36.0.0`,
`ANDROID_HOME`/`local.properties` (`sdk.dir=/home/al/Android/Sdk`).

### Прошивка

```bash
cd firmware/sdk/firmware/esp32
pio run -e xiaozhi-cube-154          # кубик
pio run -e zhengchen-154             # zhengchen
```

Готовые объединённые образы (`merged.bin`, пишутся с `0x0`) и инструкции — в
[`firmware/README.md`](firmware/README.md) и `docs/08_ESP32_S3_BLE_SPEC.md`.
Кубик: `/dev/ttyACM0`, автосброс работает. Zhengchen: `/dev/ttyUSB0` (CH340), только ручной
BOOT+RST и `--before no_reset`.

## Структура репозитория

```text
.
├── README.md  AGENTS.md
├── docs/                       # 00..11 — полный пакет спецификаций
├── android/                    # приложение (Gradle, Kotlin 2.2, Compose, Hilt, Room)
│   ├── app/                    # Application, DI, MainActivity, SpatialShell, flavor demo/prod
│   ├── core/{model,common,contracts,designsystem,security,database,mock,engine-openai,prod-support}/
│   └── feature/{pulse,core-agent,stickers,vault,ai-hub,companion,telephony,settings}/
├── firmware/                   # ESP32-S3 прошивка (форк CoPots/HerPots, GPL-3.0-or-later)
│   ├── sdk/firmware/           # ESP-IDF проект + PlatformIO env'ы
│   ├── docs/                   # документы базы и Potsy Link
│   └── LICENSE NOTICE.md
└── scripts/                    # сборка/прошивка/публикация артефактов
```

## Документация

| Файл | Назначение |
|---|---|
| `docs/00_OVERVIEW_AND_HANDOFF.md` | обзор, что сделано, что подключать второму агенту, чеклист |
| `docs/01_ARCHITECTURE.md` | слои, потоки данных, модули, DI mock→prod |
| `docs/02_DESIGN_SYSTEM.md` | OLED+Neon токены, `PotsyParticleAvatar`, навигация, анимации |
| `docs/03_DATABASE_AND_MIGRATIONS.md` | Room-схема, FTS5, векторы, миграции |
| `docs/04_AI_PROVIDERS_AND_MODELS.md` | OpenAI-compatible, LiteRT-LM/HF, GigaAM-v4, Piper |
| `docs/05_AUDIO_VAULT_RAG_AND_STICKERS.md` | запись, Vault, RAG, промпты и JSON-схемы |
| `docs/06_AGENT_TOOLS_AND_MCP.md` | инструменты, матрица допуска, MCP |
| `docs/07_TELEPHONY_SPEC.md` | звонки: режимы A/B/C, секретарь, диаризация, handsfree |
| `docs/08_ESP32_S3_BLE_SPEC.md` | железо кубика/zhengchen, BLE GATT, кнопки, UI, прошивка |
| `docs/09_SECURITY_PRIVACY_AND_TESTING.md` | угрозы, Air-Gap, секреты, тест-план |
| `docs/10_BACKEND_AGENT_TASKLIST.md` | бэклог второго агента с DoD |
| `docs/11_IMPLEMENTATION_PLAN.md` | план реализации, этапы, роли, риски |

## Лицензии

- `android/` — Apache-2.0 (см. `android/LICENSE`).
- `firmware/` — GPL-3.0-or-later, производная от [CoPots](https://github.com/potslab/CoPots),
  [hermes-gadget-sdk](https://github.com/Adolanium/hermes-gadget-sdk) (MIT) и PotsCharm (GPL-3.0).
  Атрибуция — в `firmware/NOTICE.md` и `firmware/LICENSE`.
