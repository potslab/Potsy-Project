# STATUS — Potsy-Project на 2026-12-21 21:45 MSK (пауза по команде владельца)

> **Актуальный handoff на паузу 2026-12-22 21:40** — [`HANDOFF.md`](HANDOFF.md). Ниже — исторический снимок.

> **Исторический снимок** на момент паузы 2026-12-21 21:45 (HEAD тогда — `dbf81cb`, ветка
> `wip/k3-rework`). Актуальное состояние на 2026-12-22 (HEAD `51ca321`) —
> [`00_OVERVIEW_AND_HANDOFF.md`](00_OVERVIEW_AND_HANDOFF.md) §2, [`10_BACKEND_AGENT_TASKLIST.md`](10_BACKEND_AGENT_TASKLIST.md) §1.1 и
> [`reviews/DOCS_ALIGNMENT.md`](reviews/DOCS_ALIGNMENT.md). Ниже — только то, что было верно на
> момент паузы.

Всё остановлено безопасно, прогресс сохранён локально и на GitHub
(`potslab/Potsy-Project`). Этот файл — точка входа для продолжения работы.

## 1. Как остановлено

- Воркер `kodi` на карточке K3 (`t_46618f5b`) снят с выполнения (`hermes kanban reclaim`),
  карточка переведена в `blocked (needs_input)` с причиной «Пауза по команде владельца».
- Незакоммиченные правки K3-rework сохранены отдельным коммитом в ветке **`wip/k3-rework`**
  (`301266d`), основная ветка `main` осталась чистой на `dbf81cb` (K3 в принятом ревью виде).
- Эмулятор `pots_test` остановлен (`adb emu kill`), Gradle-демоны остановлены (`./gradlew --stop`).
- Других активных воркеров на доске нет; дочерние карточки K4/D2/J1/R1 ждут (todo).

## 2. Что уже сделано и подтверждено

### Репозиторий и GitHub
- Локально: `/home/al/code/potsy`, GitHub: `https://github.com/potslab/Potsy-Project` (public).
- Ветки на GitHub: `main` (`dbf81cb`), `wip/k3-rework` (`301266d`).
- README.md, AGENTS.md, .gitignore, scripts/ (`build-android.sh`, `build-firmware.sh`,
  `start-emulator.sh`, `publish-release.sh`).

### Документация (`docs/`, 14 файлов)
- `01_ARCHITECTURE.md`, `02_DESIGN_SYSTEM.md`, `08_ESP32_S3_BLE_SPEC.md`, `11_IMPLEMENTATION_PLAN.md`
  — написаны Archi (authoritative).
- `00_OVERVIEW_AND_HANDOFF.md`, `03_DATABASE_AND_MIGRATIONS.md`, `04_AI_PROVIDERS_AND_MODELS.md`,
  `05_AUDIO_VAULT_RAG_AND_STICKERS.md`, `06_AGENT_TOOLS_AND_MCP.md`, `07_TELEPHONY_SPEC.md`,
  `09_SECURITY_PRIVACY_AND_TESTING.md`, `10_BACKEND_AGENT_TASKLIST.md` — написаны Pifiya (D1,
  коммит `acf9844`), сверка с итоговым кодом (D2) ещё впереди.
- `ORIGINAL_BRIEF.md` — исходное ТЗ, `USER_ADDENDUM.md` — требования владельца по звонкам,
  секретарю и handsfree.

### Прошивка ESP32-S3 (F1 — DONE, тесла)
- Форк CoPots (GPL-3.0-or-later): Potsy Link v1 — новый BLE GATT-протокол (`docs/08`),
  NimBLE-порт (central, LE SC passkey, bond в NVS), экраны Idle/Agent/Stickers/Call/Menu,
  кнопки TALK/UP/DOWN (клик/двойной/долгий/hold), офлайн-демо без телефона, PTT Opus 16к/60мс.
- Обе сборки: `pio run -e xiaozhi-cube-154` и `-e zhengchen-154` → **SUCCESS**
  (юнит `.bin` 852 144 / 855 856 Б; RAM 10.7%/10.8%, Flash 41.9%/42.1%; слот 0x1f0000).
- Host-тесты: 7/7 ctest, `hg_potsy_tests` 19/19, `hg_core_tests` 828, `hg_copots_tests` 68.
- Артефакты (в git): `release/firmware/potsy-xiaozhi-cube-154-merged.bin` (983 216 Б,
  sha256 `d56f3965…61ee1e`), `release/firmware/potsy-zhengchen-154-merged.bin` (986 928 Б,
  sha256 `960c1d0b…f7367fa`), `release/firmware/SHA256SUMS.firmware`.
- Коммиты: `572d30e` (core Potsy Link), `878ca24` (esp32 + merged + README).
- **Не проверено на железе**: платы не подключены, прошивка не заливалась.

### Android (K1 — DONE, K2 — DONE, K3 — на ревью с 4 дефектами)
- **K1** (`25fdd87`): 13 модулей, `:core:model/common/contracts/security/database/mock`, `:app`
  с Hilt и flavors `demo`/`prod`; Room `PotsyDatabase` v1 (16 сущностей, FTS5 на bundled SQLite,
  схема `core/database/schemas/.../1.json`, `MIGRATION_1_2` + тест); 70 unit-тестов, 4
  instrumented-теста на эмуляторе (ревью Linus: принято).
- **K2** (`f8bf247`, rework `4f05849`): `:core:designsystem` — токены OLED+Neon, `GlassCard`,
  `NeonReactiveBorder`, `PotsyParticleAvatar` (3D-частицы, 7 состояний, AGSL glow API 33+
  с фолбэком), `MorphingCommandDock`, `SpatialDeck`, `HudStatusBar`, `AudioWaveform`,
  `PotsyHaptics`, `MarkdownLite`; ревью Linus принято.
- **K3** (`dbf81cb` + коммиты feature-модулей `76d03f2`, `beba329`, `a238460`, `19e60ab`,
  `2de08f7`, `55f1622`, `6d972db`, `29b0afa`, `dbf81cb`): все 8 feature-модулей + SpatialShell.
  По отчёту Kodi: `assembleDemoDebug` SUCCESS, 150/150 тестов, приложение запускается на
  эмуляторе, нет TODO/Coming soon/NavigationBar.
  **Ревью Linus (`changes_requested`, коммит `dbf81cb`) — 4 незакрытых дефекта:**
  1. `PotsyControls.kt:71-81` `PotsyButton` передаёт `active=enabled` → бесконечный
     `withFrameNanos`-цикл на каждой кнопке (ANR на вкладках LINK с 10–24 кнопками).
  2. `TelephonyScreens.kt:615-622` пустой `onSelect` у маршрута звонка (мёртвый контрол).
  3. Переполнение Row: `VaultScreen.kt:244`, `CompanionScreen.kt:119`, `NeonTabRow` (6 подвкладок
     AI Hub), `VaultGraphScreen.kt:211-218` — нужны `maxLines=1`/перенос и скриншоты.
  4. `VaultFixtures`: frontmatter `updated` не совпадает с `updatedAt`.
- **`wip/k3-rework`** (`301266d`) — частичный, **неверифицированный** снапшот исправлений
  этих 4 дефектов: 24 изменённых файла + новый `VaultFixturesTest.kt`; сборка/тесты после
  последних правок не подтверждены (воркер остановлен посреди работы).

### Kanban (доска `potsy`)
| ID | Задача | Статус |
|---|---|---|
| `t_11654887` | K1: Android фундамент | done (Linus approved) |
| `t_d32304dc` | F1: Прошивка Potsy Link | done (Tesla) |
| `t_979a059f` | D1: Документы 00,03-07,09,10 | done (Pifiya) |
| `t_d48af004` | docs/02: API 33 для AGSL | done |
| `t_77a06a45` | K2: core:designsystem | done (Linus approved) |
| `t_46618f5b` | K3: feature-модули + SpatialShell | **blocked** (нужно доделать 4 фикса + ревью) |
| `t_ee0e0b0f` | K4: реальные звонки/секретарь (CallScreeningService, CallLog, WorkManager) | todo (ждёт K3) |
| `t_c8e077a8` | D2: сверка docs с кодом | todo (ждёт K4, F1) |
| `t_2160ba7b` | J1: дизайн-ревью на эмуляторе | todo (ждёт K4) |
| `t_51fc1785` | R1: независимое ревью M0 | todo (ждёт K4, D2, J1) |

## 3. Изменения окружения (важно для продолжения)

- Профиль `tesla` (и `joni`): провайдер `plusvibe` отвечал HTTP 400 на модель
  `deepseek-v4.1-flash-1214` (ключ ограничен claude-моделями). По команде владельца переключены
  на провайдер `plusvibedef` с той же моделью (ключ `HERMES_PROVIDER_PLUSVIBEDEF_AAB3997A_API_KEY`
  добавлен в `~/.hermes/profiles/{tesla,joni}/.env`, в config.yaml — `model.provider: plusvibedef`
  и блок `providers.plusvibedef`). Проверено: HTTP 200.
- `firmware/sdk/firmware/esp32/managed_components/` скопирован из локального CoPots (не в git,
  в `.gitignore`); `android/local.properties` (`sdk.dir=/home/al/Android/Sdk`) не в git.
- `docs/reviews/REVIEW_M0.md` и `docs/reviews/DOCS_ALIGNMENT.md` ещё не созданы (R1/D2 впереди).

## 4. Как продолжить (пошагово)

1. **K3**: `hermes kanban --board potsy unblock t_46618f5b` (уже unblocked? снять block),
   затем либо продолжить `wip/k3-rework` (проверить сборку `./gradlew assembleDemoDebug
   testDemoDebugUnitTest`, дописать оставшиеся правки из ревью, закоммитить, `request-review`
   → Linus), либо пересоздать K3 с ссылкой на комментарий Linus. После approve K3 станет `done`.
2. **K4** (`t_ee0e0b0f`) автоматически станет ready после K3; запустится `kodi`. Напоминание:
   сборки запускать один раз в конце (правило владельца), не более 2 воркеров на доске.
3. После K4: параллельно **D2** (`pifiya`) и **J1** (`joni`) — 2 воркера; затем **R1** (`linus`).
4. Финальная приёмка Archi: проверить артефакты, обновить `docs/00`/`docs/10`, собрать финальный
   APK и (при необходимости пересборки) прошивку, опубликовать GitHub Release:
   `scripts/publish-release.sh v0.1.0-alpha` (APK + merged-бины + SHA256SUMS).
5. Проверить UI на эмуляторе (`scripts/start-emulator.sh potsy_test`, `adb install -r`, скриншоты
   в `release/screenshots/`).

## 5. Известные ограничения / открытые вопросы

- Прошивка не проверена на физических платах (не подключены); нужна прошивка и отчёт с логами
  при явном разрешении владельца.
- Android `demo` flavor работает на mock-бэкенде; реальные LLM/STT/TTS/SIP/BLE-клиент — M1
  (см. `docs/00`, `docs/10`). В `demo` есть реальные системные интеграции звонков (K4).
- Реальный захват SIM-аудио сторонним приложением невозможен (ограничение Android) — см.
  `docs/07_TELEPHONY_SPEC.md`; полный дуплекс — Режим A (VoIP/SIP).
- `wip/k3-rework` не собирался после последних правок — проверять сборкой перед продолжением.
- Ревью Linus через `review_dispatch` занимает заметное время (30–60 мин на крупную карточку).
- `release/` пока без финального релиза (APK в `android/app/build/outputs/apk/demo/debug/`
  от 21:42 — из WIP-сборки, не публиковать как релиз).
