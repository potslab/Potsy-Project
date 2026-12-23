# HANDOFF — итог M0 / релиз `v0.1.0-alpha` (2026-12-23)

Рабочий прототип M0 собран и принят независимым ревью R3 (`ACCEPT`, `docs/reviews/REVIEW_M0_R2.md`).
Этот файл — актуальный снимок; прошлая пауза — в `docs/STATUS.md` (исторический).

## 1. Что готово
- **Android** (`android/`, 18 модулей, flavors `demo`/`prod`):
  - `:core:engine-openai` (E1): OkHttp-клиент, OpenAI-compatible LLM (SSE + tool calling), embeddings,
    STT, TTS, Air-Gap (`NetworkGate`, ручные редиректы через гейт), журнал сети;
  - `:core:prod-support` (E2–E5): постоянные настройки (DataStore + SafeStorage/Keystore), AI Hub на
    реальных провайдерах, история чата/трейсов в Room, `RoutingLlmProvider`, `DefaultAgentOrchestrator`
    (ReAct, подтверждения, лимиты, артефакты), `DefaultDeviceTools` + `PermissionResolver`;
    голосовой пайплайн `audio/*` (`AudioRecord` 16 кГц, energy-VAD/уровни, WAV → STT →
    Room/Transcripts, авто-саммари/стикеры, PTT `LISTENING→THINKING→SPEAKING` через `TtsProvider` +
    `AudioTrack`, runtime-запрос `RECORD_AUDIO`, `PotsyAudioService` foreground, «Записать» в Pulse);
    реальный BLE-стек Potsy Link v1 `ble/*` (GATT server/периферия, реклама `Potsy` + UUID,
    `PairingMachine` — LE SC passkey + `PAIR_HELLO/ACCEPT/REJECT`, `NotifyPump`, чанки ≤ MTU-3,
    `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`CALL_STATE`/`CALL_ACTION`/`OTA_CTRL`, `PING/PONG`,
    `TIME_SYNC`); Vault/RAG/MCP — безопасные заглушки без падений.
  - `:app` + 8 feature-модулей (K1–K4, R2): 5 пространств (`Pulse`, `Core`, `Stickers`, `Vault`,
    `Link`), `SpatialShell` + `MorphingCommandDock` (поднят над системной навигацией:
    `navigationBarsPadding`), 3D-частицы `PotsyParticleAvatar`, дизайн-токены, телефония Режим B
    (CallScreeningService, CallLog/Contacts, WorkManager-расписание, секретарь).
  - R1 REWORK (R2) закрыт: P0-1/P0-2, P1-1…P1-10, P2; миграция `pinned` (D-1) исправлена;
    `docs` синхронизированы (D2/R3).
- **Прошивка** (`firmware/`, форк CoPots GPL-3.0-or-later): Potsy Link v1 — BLE GATT-клиент
  (NimBLE central, LE SC passkey, bond), экраны Idle/Agent/Stickers/Call/Menu, кнопки TALK/UP/DOWN,
  офлайн-демо, PTT Opus; merged-образ пишется на `0x0`. На железе не проверялось.
- **Документация**: `docs/00`–`docs/11`, отчёты `docs/reviews/{REVIEW_M0,REVIEW_M0_R2,DOCS_ALIGNMENT,DESIGN_REVIEW}.md`.

## 2. Доска `potsy` — все задачи закрыты
`done`: K1–K4, F1, T2, D1, D2, J1, R1, R2, R3, E1–E5 (+ fix-коммиты), docs/02.
R3 (`t_f219d799`) — `ACCEPT`. Открытых P0/P1 нет.

## 3. Артефакты релиза `v0.1.0-alpha`
- GitHub Release: https://github.com/potslab/Potsy-Project/releases/tag/v0.1.0-alpha
  - `potsy-android-prod-debug.apk` — основной APK (реальные провайдеры);
  - `potsy-android-demo-debug.apk` — витрина на mock-данных;
  - `potsy-xiaozhi-cube-154-merged.bin` (sha256 `9bf184cd…2a58`, 1 072 816 Б);
  - `potsy-zhengchen-154-merged.bin` (sha256 `6c6be39a…8df877`, 1 076 416 Б);
  - `SHA256SUMS.firmware`, `SHA256SUMS`.
- Локальная копия APK: `/home/al/code/potsy-release-artifacts/` (prod/demo, sha256 в имени).
- Скриншоты: `release/screenshots/{m0,m0_r2_fix*,m0_r3,design}`.

## 4. Как тестировать
1. **Телефон**: установить `potsy-android-prod-debug.apk` (Android 10+). В приложении:
   Link → AI Hub → добавить OpenAI-compatible провайдера (Base URL `https://.../v1` или LAN-адрес
   локального сервера — Ollama/llama.cpp/OmniRoute), ключ, «Тест», выбрать модели Main/Summarizer,
   STT и TTS. Проверить: чат в Core (текст + PTT), «Записать» в Pulse (транскрипт/саммари), стикеры,
   звонки, AI Hub, Air-Gap в «Системе». Эмулятор на рабочем столе не запускать — владелец проверяет на
   телефоне (headless-эмулятор `pots_test` — только для техпроверок).
2. **Кубик**: подключить USB-C (data) → `/dev/ttyACM0` (если нет — BOOT+RST). Прошить:
   ```
   esptool --chip esp32s3 -p /dev/ttyACM0 -b 460800 --before default_reset --after hard_reset \
     write_flash -z --flash-mode dio --flash-size 16MB --flash-freq 80m 0x0 \
     release/firmware/potsy-xiaozhi-cube-154-merged.bin
   ```
   После перезагрузки: Idle (часы, Потсик, OFFLINE). Привязка: на кубике `UP`/`DOWN` → Menu →
   «Привязать телефон» (TALK) → 6-значный код; в приложении Link → Компаньон → «Привязать», ввести
   код в системном диалоге. Детали — `firmware/README.md`, `docs/08` §4.4.

## 5. Что осталось (после M0, не блокирует прототип)
- Проверка на железе: прошивка, спаривание, экран/кнопки/звук, живой обмен с телефоном (нужно
  согласие владельца и подключённая плата).
- P2-доводка UI (R3-P2-1…3, 6 и отложенные пункты `DESIGN_REVIEW.md` §4).
- Локальные on-device движки: LiteRT-LM (MVP-2), sherpa-onnx GigaAM/Piper (MVP-3).
- Vault SAF + гибридный RAG (MVP-4), MCP-клиент, SIP/Режим A, персистентность Pulse/Stickers,
  Opus-кодек/ring buffer и ESP32 audio-маршрут, `AudioCleanupWorker`, релизная подпись APK.
- Трекер — доска `potsy`; бэклог — `docs/10`.

## 6. Полезные команды
- `hermes kanban --board potsy list`
- `cd android && ./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest testProdDebugUnitTest`
- `cd firmware/sdk/firmware/esp32 && pio run -e xiaozhi-cube-154 && pio run -e zhengchen-154`
- `scripts/publish-release.sh v0.1.0-alpha` — публикация релиза (APK + прошивки + SHA256SUMS).
