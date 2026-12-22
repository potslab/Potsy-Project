# HANDOFF — пауза 2026-12-22 21:40 MSK (выключение хоста по команде владельца)

Точка продолжения работы. Прошлый статус-снимок 21.12 — в `docs/STATUS.md` (исторический).

## 1. Как остановлено
- Воркер `kodi` на **E4** (`t_883d1ba8`) снят (`reclaim`), карточка переведена в `blocked (needs_input)`:
  «Пауза по команде владельца: хост выключается. Снапшот — ветка wip/e4-voice».
- Незакоммиченные правки E4 сохранены в ветке **`wip/e4-voice`** (`50ed5da`, запушена на GitHub):
  `VoiceContracts.kt`, `Voice.kt`, `MockVoicePttController.kt`, `MockContractsModule.kt`,
  `core/prod-support/audio/*` (`DefaultAudioPipelineService.kt`, `DefaultVoicePttController.kt`,
  `PcmAudioSource.kt`, `PotsyAudioService.kt`, `AudioAnalysis.kt`), `prod-support/AndroidManifest.xml`,
  `ProdMisc.kt` (−заглушка). **Сборка/тесты не подтверждены** — воркер остановлен посреди работы.
- `main` чистый, запушен: HEAD `2f70b65` (E5-fix поверх `17cd572` E5).
- Gradle-демон остановлен, эмулятор не запущен, активных воркеров нет, плата не была подключена.

## 2. Доска `potsy`
| Карточка | Статус | Примечание |
|---|---|---|
| K1–K4, F1, T2, D1, D2, J1, E1, E2, E3, E5 (+E5-fix), docs/02 | **done** | приняты ревью Linus (E5 — 21:07 22.12) |
| **E4** `t_883d1ba8` (kodi) | **blocked** | голосовой пайплайн; снапшот `wip/e4-voice` |
| **R2** `t_434a968a` (kodi, parent E4) | todo | REWORK по R1 (`docs/reviews/REVIEW_M0.md` §4): P0-1, P0-2, P1-1…P1-9, P2-1…P2-6 |
| **R3** `t_f219d799` (linus, parent R2) | todo | повторное ревью M0 после REWORK (ACCEPT/REWORK) |

R1 (`t_51fc1785`) — `done` с вердиктом **REWORK**: сборки/тесты/прошивка/доки зелёные, но 2 P0 +
10 P1 (UI/design, `MIGRATION_1_2`/`pinned`, BLE-контракт звонка). P1-10 (CALL_STATE/CALL_ACTION)
закрыт в E5.

## 3. Что готово на `main` (`2f70b65`)
- **E1** `:core:engine-openai` (OkHttp, SSE, tool calling, `/models`, embeddings, STT, TTS, Air-Gap + network log).
- **E3/E2** prod: `DefaultAgentOrchestrator` (ReAct, подтверждения, лимиты), `DefaultDeviceTools`,
  `PermissionResolver`, постоянное хранилище настроек и ключей, AI Hub на реальных провайдерах,
  история чата в Room.
- **K4**: телефония Android (CallScreeningService, журнал/контакты, WorkManager-расписание, секретарь, маршруты аудио).
- **E5**: реальный BLE-стек Potsy Link v1 (`PotsyGattServer`: GATT server/периферия, реклама
  `Potsy` + UUID, pairing через системный LE SC passkey + `PAIR_HELLO/ACCEPT/REJECT`, `PING/PONG`,
  `TIME_SYNC`, `UI_STATE`, `CHAT_STREAM`, `STICKER_ALERT`, `CALL_STATE/CALL_ACTION`, `OTA_CTRL`,
  чанкование по MTU, обработка разрешений) + кодеки в `:core:model`. Закрыт P1-10.

## 4. Артефакты
- **APK** (сборка 19:14 из `156cae7`, ДО E5): `/home/al/code/potsy-release-artifacts/` —
  `potsy-prod-debug-156cae7.apk` (21 274 701 Б, sha256 `0f0e2018…f7dff`),
  `potsy-demo-debug-156cae7.apk`. Prod APK установлен и запущен на эмуляторе (без краша).
  **В нём ещё нет реального BLE-стека E5** — после продолжения пересобрать APK из `main`.
- **Прошивка** (`release/firmware/`, сборка T2 от 22.12 14:30, `sha256sum -c` — OK):
  - `potsy-xiaozhi-cube-154-merged.bin` — 1 072 816 Б, sha256 `9bf184cdf852e658ff30ebda2a265285a0eb106ee66d28e52addf7645cb52a58`;
  - `potsy-zhengchen-154-merged.bin` — 1 076 416 Б, sha256 `6c6be39affa6924b13796fca7a71df5e13db5889a5c6c2cd3065c8de378df877`;
  - инструкция прошивки/привязки — `firmware/README.md` §«Как прошить и привязать к телефону».
  - На физических платах не прошивалось (плата не подключена).
- **Скриншоты**: `release/screenshots/m0/` (R1), `release/screenshots/design/` (J1, 28 шт.).
- **Отчёты**: `docs/reviews/REVIEW_M0.md` (R1 REWORK), `docs/reviews/DOCS_ALIGNMENT.md`,
  `docs/reviews/DESIGN_REVIEW.md`.
- **Kanban-тела**: `.kanban/*.md` (не в git: `.kanban/` в `.gitignore`).

## 5. Как продолжить
1. Поднять шлюз Hermes (диспетчер Kanban), если не поднят: `hermes gateway status` / `hermes gateway start`.
2. Продолжить **E4**: снять блок `hermes kanban --board potsy unblock t_883d1ba8` (упадёт в todo/ready)
   или `promote`. Kodi лучше начать с проверки `git log --oneline main..wip/e4-voice` и мержа/просмотра
   `50ed5da`, затем `./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest testProdDebugUnitTest`.
3. После E4 (review → approve) автоматически: **R2 → R3**. После R3 ACCEPT:
   пересобрать APK, подключить кубик и прошить, проверить привязку/голос, затем релиз `v0.1.0-alpha`
   (`scripts/publish-release.sh`) и обновить `docs/00`.
4. Проверки на хосте: `hermes kanban --board potsy list`; `git -C /home/al/code/potsy log --oneline -5`;
   AVD `pots_test` (`scripts/start-emulator.sh`).

## 6. Ожидания и ограничения
- Прототип на `main` умеет: чат/агент с реальными OpenAI-compatible LLM (облако или локальный сервер
  в LAN), embeddings, STT/TTS через OpenAI-compatible API, Air-Gap, телефонные интеграции Android,
  BLE-стек к кубику (E5). Голосовой захват/VAD/озвучка в приложении (E4) — в работе.
- Локальные модели на устройстве (LiteRT-LM, sherpa-onnx GigaAM/Piper) — этап M1 (вне текущей очереди,
  см. `docs/10`); реализованы OpenAI-compatible адаптеры и интерфейсы под локальные движки.
- Дефекты R1 (P0/P1) ещё чинятся в R2; `wip/e4-voice` неверифицирован.
- Ограничение Android: захват SIM-аудио сторонним приложением невозможен (`docs/07`); полный дуплекс — VoIP/SIP.
