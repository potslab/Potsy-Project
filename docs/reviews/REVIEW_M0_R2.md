# R3 — Повторное независимое ревью M0 после REWORK (R1 → R2) + проверка E4/E5

- Задача: `t_f219d799` (R3), исполнитель @linus, 2026-12-23.
- Репозиторий: `/home/al/code/potsy`, ветка `main`.
- Срез ревью: **`54fb524`** (`R2-fix3: док и подсказка над системной навигацией (navigationBarsPadding),
  nav inset в contentPadding, гейт`). Сверено: `HEAD == origin/main == 54fb524c17a7a1491b5d03a5da7be69b7ced28d2`
  (`git ls-remote origin refs/heads/main`).
  Цепочка: R1 `b9a0c84` → R2 `1e322a6` → `579d393` → `9bc1f07` → `54fb524`;
  E4 `052363f` → `a36df19` → `1861f13`; E5 `17cd572` → `2f70b65`.
- Метод: все гейты выполнены **в чистом detached worktree на `54fb524`**
  (`~/.hermes/profiles/linus/cache/scratch/r3_m0/wt`, `local.properties` скопирован);
  рабочее дерево `/home/al/code/potsy` не менялось, кроме этого отчёта и скриншотов
  `release/screenshots/m0_r3/` (локальный коммит, без push).
- Правило владельца соблюдено: платные/бесплатные генерации через провайдерские API не
  выполнялись; платы не прошивались; чужие файлы не правились — только этот отчёт и скриншоты.

## 1. Вердикт: **ACCEPT**

Код, сборки, тесты, прошивки и релизные образы M0 соответствуют требованиям и проверены
исполнением (не отчётом). Все 2 P0 + 10 P1 из `docs/reviews/REVIEW_M0.md` §4 **закрыты**
(таблица §3), в т.ч. P1-9 (D-1) и P1-10 (через E5). E4 и E5 приняты ранее на неизменившемся
коде и перепроверены по тестам/коду/манифесту/живому демо (§4, §5).

Открытых P0/P1 нет. Остаточные замечания — только P2 (доводка UI по списку J1 и **дрейф
документов** §6/§7) и не блокируют приёмку кода; дрейф документов вынесен в **обязательства
до тега** (§8 п.1) — без него релизные docs (docs/00, docs/01, docs/10) будут противоречить коду.

**Готовность к релизу `v0.1.0-alpha`:** код и артефакты готовы; условия тега — §8 п.1–4
(синхронизация docs, пересборка APK из HEAD для ассетов релиза, push/релиз 0.12).

## 2. Таблица проверок (команда → результат)

Все команды выполнены реально; выводы — в сессии ревью и в
`~/.hermes/profiles/linus/cache/scratch/r3_m0/` (`gradle2.log`, `instr.log`, `host.log`,
`firmware/pio_*.log`, `parse_tests.py`, `schema_check.py`, `contrast2.py`, `fwdiff.py`).

| # | Проверка | Команда | Результат |
|---|---|---|---|
| 1 | Android build demo+prod + unit-тесты (обоих flavor) | `cd wt/android && ./gradlew --offline clean -q && ./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest testProdDebugUnitTest` | **BUILD SUCCESSFUL in 15s**, `490 actionable tasks: 203 executed, 282 from cache, 5 up-to-date`, `EXIT=0` |
| 2 | Unit-тесты (разбор XML) | разбор `wt/android/**/build/test-results/**/TEST-*.xml` (81 файл) | **478 tests / 0 fail / 0 err / 0 skip**, 81 XML / 77 уникальных сьютов; по модулям: prod-support 158, engine-openai 62, telephony 56, designsystem 45, mock 44, core-agent 22, model 20, database 10, app 9×2 (demo+prod), pulse 9, common 6, companion 6, settings 6, ai-hub 5, vault 5, stickers 4, security 2 |
| 3 | `@Test` в исходниках | `git grep -ho '@Test\b' HEAD -- 'android/**/src/test/**/*.kt' \| wc -l`; `.../src/androidTest/...` | **469** unit (+ **5** instrumented = 474 суммарно; `478 = 469 + 9` app-тестов, исполняемых в demo и prod). Совпадает с docs/00:93–94 по числам (см. §7 R3-P2-7 о формулировке) |
| 4 | APK существуют, flavors | `ls -l wt/android/app/build/outputs/apk/*/debug/*.apk`; `aapt2 dump badging` | demo `app-demo-debug.apk` **19 937 703 Б**, `com.potslab.potsy.demo`, `0.1.0-demo`; prod `app-prod-debug.apk` **20 602 113 Б**, `com.potslab.potsy`, `0.1.0`; minSdk 26, targetSdk 36 |
| 5 | Права prod-APK | `aapt2 dump permissions app-prod-debug.apk` | INTERNET; BLUETOOTH + BLUETOOTH_ADMIN (maxSdk 30); BLUETOOTH_SCAN (neverForLocation) + BLUETOOTH_CONNECT + BLUETOOTH_ADVERTISE; READ_CALL_LOG/READ_CONTACTS/READ_PHONE_STATE/CALL_PHONE/READ_CALENDAR; POST_NOTIFICATIONS/USE_FULL_SCREEN_INTENT; RECORD_AUDIO, FOREGROUND_SERVICE(+MICROPHONE, +CONNECTED_DEVICE), MODIFY_AUDIO_SETTINGS, WAKE_LOCK, ACCESS_NETWORK_STATE, RECEIVE_BOOT_COMPLETED |
| 6 | Instrumented БД | `cd wt/android && ./gradlew --offline :core:database:connectedDebugAndroidTest` (эмулятор `pots_test`, API 34) | `Starting 5 tests on pots_test(AVD)` → `Finished 5 tests`, **BUILD SUCCESSFUL in 40s**, `EXIT=0` (FTS 3 + миграция 2) |
| 7 | Прошивка cube | `cd wt/firmware/sdk/firmware/esp32 && pio run -e xiaozhi-cube-154` | **SUCCESS 387.73 s**; RAM 11.1% (36 256 / 327 680 Б), Flash 46.3% (941 323 / 2 031 616 Б), `firmware.bin` 941 744 Б; `check_size: app 920 KB in the 1984 KB 'ota_0' slot, 54% free`; `EXIT=0` |
| 8 | Прошивка zhengchen | `pio run -e zhengchen-154` | **SUCCESS 301.74 s**; RAM 11.2% (36 624 / 327 680 Б), Flash 46.5% (944 915 / 2 031 616 Б), `firmware.bin` 945 344 Б; `app 923 KB … 53% free`; `EXIT=0` |
| 9 | Host-тесты ядра | `cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Release && cmake --build build/host -j8 && ctest --output-on-failure` (в worktree, `firmware/sdk/firmware`) | **7/7 passed** (`hg_core_tests` 34.97 s, `hg_copots_tests` 0.05 s, `hg_potsy_tests` 0.01 s, `hg_copots_codec_tests` 4.17 s, …), `Total Test time 39.26 s`, `EXIT=0` |
| 10 | `release/firmware/*.bin` ↔ `SHA256SUMS.firmware` | `cd release/firmware && sha256sum -c SHA256SUMS.firmware` | оба **OK**: cube `9bf184cdf852e658ff30ebda2a265285a0eb106ee66d28e52addf7645cb52a58` (1 072 816 Б), zheng `6c6be39affa6924b13796fca7a71df5e13db5889a5c6c2cd3065c8de378df877` (1 076 416 Б) |
| 11 | Сверка релизных образов с текущими исходниками | свежие `pio run` → `tools/make_merged.py` в worktree; побайтовый диф с `release/firmware/*.bin` (`fwdiff.py`) | размеры **идентичны** (1 072 816 / 1 076 416 Б), расходятся **107 байт**: встроенные дата/время сборки (bootloader `Dec 21 15:36:39` → `Dec 23 13:28:34`, app_desc `Dec 22 14:29:24` → `Dec 23 13:26:29`) и производные SHA-256 образа (0x52cf…, 0x200b0…, 0x105e8f…). Исходники прошивки не менялись с `4a9112d` (предок HEAD); сборка не воспроизводима побайтово (нет `CONFIG_APP_REPRODUCIBLE_BUILD`) — см. §7 R3-P2-5 |
| 12 | APK чистого билда — целостность zip | разбор локальных заголовков worktree-APK (`apk*.py`) | 180/180 локальных заголовков, **0 «сирот»**, суммарные разрывы 106 374 Б (в основном выравнивание). Для сравнения: APK из основного дерева (инкрементальная сборка, 20 656 608 Б) — 197 заголовков, 17 пустых «сирот», разрывы 825 260 Б — артефакт инкрементальности, не дефект; релиз собирать чисто |
| 13 | Эмулятор: установка и запуск demo-APK из worktree | `adb uninstall com.potslab.potsy.demo`, `install …/app-demo-debug.apk`, `am start …/MainActivity` | "Success"; `uiautomator dump` + скриншоты: Core, док, Pulse, Stickers, Vault, Companion, Звонки, Журнал, Предпросмотр, Активный звонок, Система (Air-Gap ON), PTT-удержание; крашей приложения нет (`logcat -b crash` пуст) |
| 14 | Живой PTT в demo (мок не сломан) | удержание кнопки дока `input swipe 540 2253 540 2253 1800` на Core | появился бабл пользователя «Закажи столик в «Пряном» на 20:00 на двоих» → план из 4 шагов → карточка «Звонок подготовлен — подтвердите» (`11_ptt_after.png`) |
| 15 | Тумблер Air-Gap в «Системе» | тап по тумблеру, сверка HUD и «Активной политики» | HUD `Air-Gap Local`; политика (только чтение): профиль Air-Gap Local, облачные запросы — запрещены, резервное облако — выключено (`10_settings_airgap.png`) |

## 3. Закрытие дефектов R1 (`docs/reviews/REVIEW_M0.md` §4)

| ID | Статус | Мое подтверждение (код/тест/живой кадр) |
|---|---|---|
| **P0-1** шов `GlassCard` | **закрыт** | `NeonReactiveBorder.kt:121` `propagateMinConstraints = true`; `GlassCard.kt:58–63` подложка `Modifier.matchParentSize()`; живьём `03_pulse_end.png` — заливка доходит до рамки во всех карточках (vision-проверка: «явного шва не видно») |
| **P0-2** dev-строки в UI | **закрыт** | `UiStringsGateTest` (2 теста) зелёный; grep по `feature/*/src/main` + `app/src/main` даёт 0 совпадений `NotImplementedError`, `SafeStorage`, `127.0.0.1`, `ws://`, `CallScreeningService` в UI-коде (вне комментариев/KDoc); живьём экраны Звонков/Системы/Core без `prod`/исключений/адресов. Остаточный техножаргон — из списка J1 P2-13 (§7 R3-P2-3) |
| **P1-1** кольца аватара | **закрыт** | `AvatarShapes.kt:164` `torusPoint` строит тор в плоскости XY (ось Z); `11_active_call`/`09_active_call.png` — двойное кольцо `CALL_ACTIVE` читается как кольцо, не полоса |
| **P1-2** тёмные иконки статус-бара | **закрыт** | `MainActivity.kt:54–56` `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), …)`; `03_pulse_end.png` — все иконки/время белые |
| **P1-3** контраст `TextMuted` | **закрыт** | `PotsyColors.kt:27` `TextMuted = 0xFF7682A0`; мой пересчёт WCAG 2.x: на VoidBlack **5.31**, ObsidianSurface **5.05**, смеси GlassElevated 0.58/0.72 поверх Void/Obsidian — **5.01 / 4.93 / 4.90 / 4.85** (`secondary` 7.63–8.35) — все ≥ 4.5 |
| **P1-4** raw `.dp` в feature/app | **закрыт** | `0` совпадений `[0-9]+.dp` в `feature/*/src/main` и `app/src/main`; `LocalPotsyDimens` — 94 использования; `RawDpGateTest` (1 тест) зелёный; `EdgeToEdgeDockGateTest` 4/4 |
| **P1-5** предпросмотр звонка | **закрыт** | `08_call_preview.png`: поля КОМУ/ЦЕЛЬ/РАЗРЕШЁННЫЕ ДАННЫЕ/ЛИМИТ 60·120·180 с/Голос агента/Распознавание/ПРИВЕТСТВИЕ; CTA «Подтвердить и позвонить» `[183,2222][646,2262]` и «Отмена» `[861,2222][996,2262]` — нижняя половина, над жестовой полосой |
| **P1-6** HUD без скрима, конфликт цветов профиля | **закрыт** | `SpatialShell.kt:372–384` — градиентный скрим (`voidBlack 0.94 → 0.62 → 0`, высота `hudScrimHeight`); HUD и чип профиля — единый источник (`RoutingPolicySyncTest` 3 теста); живьём HUD `Локально → облако` = выбранный чип `Локально → облако · выбрано`; Air-Gap ON → HUD `Air-Gap Local` |
| **P1-7** тумблеры vs `routingPolicy` | **закрыт** | `10_settings_airgap.png` + dump: «Активная политика (только чтение)» следует за тумблерами и HUD; `RoutingPolicySyncTest` (air gap changes hud profile and ai hub follows policy; prod seeds agree; fallback toggle mirrors privacy and persists) |
| **P1-8** активный звонок: таймер/транскрипт, кодирование состояния | **закрыт** (с P2) | `09_active_call.png`: аватар `CALL_ACTIVE` (двойное кольцо), статус «Агент отвечает», маршрут `ESP32` — по одному разу, живой таймер `0:00…0:20`, транскрипт с репликами; **новое наблюдение** — мок дублирует одну и ту же финальную реплику ×4 (R3-P2-1) и бейдж роли агента «Другое» (R3-P2-2) |
| **P1-9 (D-1)** `pinned` в `MIGRATION_1_2` | **закрыт** | `schemas/…/2.json`: version 2, **17** таблиц, hash `a4cf6fd2339343f9015c542f1aab9388`, колонки `pinned` нет (и в `1.json` — 16 таблиц, нет); DDL в `PotsyMigrations.kt` удалён; instrumented `Migration1To2Test` 2/2 + `FtsIndexInstrumentedTest` 3/3 зелёные на эмуляторе |
| **P1-10** BLE `CALL_STATE`/`CALL_ACTION` | **закрыт (E5)** | `PotsyGatt.Opcodes.CALL_STATE = 0x20`, `CALL_ACTION = 0x21`, `CallStateWire`/`CallActionWire`; `PotsyCtrlCodec.encodeCallState` (:311) / `decodeCallAction` (:317); `PotsyLinkSession.sendCallState` шлёт `UI_STATE` + CTRL `CALL_STATE` (комментарий :122–125); в prod `CompanionViewModel.kt:295 → ProdCompanionBleClient.sendCallState` (`ProdMisc.kt:279,297`), входящий `CALL_ACTION` → `PotsyLinkSession:249 onCallAction` → `ProdCallActionDispatcher` (`CallActionHandler.kt:25`) → `TelephonyGateway`; тесты: `PotsyLinkSessionTest` «send call state emits ui state json and ctrl call state with handsfree flag»; `ProdCallActionDispatcherTest` 3 (в т.ч. `callback blocked by air gap`); `ProdCompanionBleClientTest` 15 |
| P2-1 (D-2) KDoc 19→20 | закрыт | `VaultFixtures`/`MockVaultRepository` — «20» |
| P2-2 (D-3) `CallDraft.mode` | **не закрыт (отложено)** | `callMode` в `stickers`/`2.json` отсутствует — перенесено в обязательства (§8 п.5), миграция 2→3 — отдельная задача |
| P2-3 README | закрыт | `README.md:79` — дерево `core/{…,engine-openai,prod-support}` (9 core + app + 8 feature = 18) |
| P2-4 main-thread лукап в скрининге | закрыт | `PotsyCallScreeningService.kt:50–58` — лукап контактов/календаря через `lookupWithTimeout(SCREENING_LOOKUP_BUDGET_MS, fallback)`; постинги/уведомления/`sendCallState` — в `TelephonyRuntime.backgroundScope.launch` (:93) после `respondToCall` (:69) |
| P2-5 мёртвые импорты | закрыт | `LocalPotsyDimens` в `CoreAgentScreen.kt`/`PulseScreen.kt` используется (94 использования в feature/app) |
| P2-6 размеры APK в docs/00 | закрыт | docs/00 §2.2 обновлён на чистую сборку (81 XML/478 тестов/APK-размеры) |
| P2-7 (18 P2 J1) | **частично, отложено** | исправлены P2-1 (формат меты), P2-11 (дубли AI Hub), P2-12 (Air-Gap), P2-14 (оверлей), P2-15 (composer); остальные — в §8 п.5 (R3-P2-3 перечисляет самые заметные живьём) |

## 4. E4 — голосовой пайплайн prod

- Код E4 не менялся с принятия `1861f13`: `git diff 1861f13..HEAD -- android/core/prod-support/src/main/kotlin/com/potslab/potsy/prod/audio` пуст;
  файлы `feature/core-agent`, `feature/pulse` тронуты R2 (`1e322a6`, `9bc1f07`) только в части чипов профиля/подписей/тестов (P1-6/P1-7).
- Состав (`prod/audio`, 10 файлов, 2243 стр.): `DefaultAudioPipelineService` (449), `SessionSummaryGenerator` (401),
  `DefaultVoicePttController` (359), `AudioAnalysis` (227), `ProdCaptureSessionStore` (219), `PotsyAudioService` (159),
  `PcmAudioSource` (156), `VoiceText` (109), `TtsAudioPlayer` (84), `WavFileSink` (80).
- Захват/VAD/уровни/WAV: `AudioRecord` 16 кГц PCM16 → energy-VAD/уровни ≤ 30 Гц → WAV в `files/audio/`; тесты
  `AudioAnalysisTest` 7 (VAD silence/noise/speech, split/merge, minSpeechMs; уровни ≤30 Гц; RMS/полосы),
  `AudioPipelineServiceTest` 8 (порядок событий, ошибки источника, отсутствие разрешения, стоп из нотификации,
  foreground-launch failure), `WavFileSinkTest` 2 (корректный WAV-заголовок/патч размеров).
- PTT: `DefaultVoicePttController` (LISTENING→THINKING→SPEAKING→IDLE, ошибки), `DefaultVoicePttControllerTest` 15
  (too short, cancel, recording error, STT/TTS error mapping без dev-жаргона, Air-Gap, timeout, пустые ответы).
- Авто-саммари/стикеры: `SessionSummaryGeneratorTest` 7 (timeout/error → unavailable, retry «исправь JSON», фильтр стикеров);
  `ProdCaptureSessionStoreTest` 4 (Room + `Transcripts/…`, postProcess failure не роняет захват).
- Ошибки и Air-Gap: `VoiceText.kt` — `VoiceErrorText` (NOT_CONFIGURED, AIR_GAP, TOO_SHORT, NOT_RECOGNIZED, STT_FAILED,
  TTS_FAILED, PLAYBACK_FAILED, AGENT_FAILED, CANCELLED) + `mapProviderError` (исключения/`SafeStorage`/«не настроен» →
  NOT_CONFIGURED; 401/403/ключ → «Проверьте ключ доступа в AI Hub»; таймаут/сеть → «Нет связи с сервисом…»);
  `VoiceConfig.readiness` — облачный движок требует baseUrl, в Air-Gap только локальный endpoint (локальные
  GigaAM/Piper не подключены → подсказка), покрыто тестом «air gap blocks cloud stt and tts with local hint».
- Манифест `:core:prod-support`: `RECORD_AUDIO`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`,
  `FOREGROUND_SERVICE_CONNECTED_DEVICE`, `POST_NOTIFICATIONS`, `MODIFY_AUDIO_SETTINGS`; сервис `.audio.PotsyAudioService`
  `exported=false`, `foregroundServiceType="microphone|connectedDevice"` — виден в `aapt2 dump permissions` prod-APK (§2 #5).
- Dev-строки: KDoc `VoiceText` («P0-2: никаких NotImplementedError, SafeStorage, имён классов и стектрейсов в UI»),
  `UiStringsGateTest` зелёный, grep чист (см. §3 P0-2).
- Demo-мок не сломан: живой PTT-жест на Core отработал полный сценарий (§2 #14), `MockVoicePttController.simulated=true`,
  `CoreAgentViewModel` в demo ведёт mock-ветку (симуляция) — пользовательские тексты на месте.
- Итог E4: **принято** (соответствует принятому `1861f13`; регрессий нет; 43 `@Test` только в `prod/audio`).

## 5. E5 — реальный BLE-стек Potsy Link v1

- Код E5 не менялся с принятия `2f70b65`: `git log 2f70b65..HEAD -- .../prod/ble .../PotsyCtrlCodec.kt .../PotsyGatt.kt` пуст;
  в `ProdMisc.kt` — только 2 добавленных импорта (`052363f`).
- Состав `prod/ble` (8 файлов): `AndroidPotsyBleTransport` (344), `PotsyLinkSession` (336), `PairingMachine` (162),
  `NotifyPump` (131), `PotsyGattSpec` (115), `PotsyBleTransport` (74), `CallActionHandler` (69), `BlePermissionChecker` (43);
  кодеки/константы — `:core:model` `PotsyGatt.kt` (58), `PotsyCtrlCodec.kt` (349), `BleFrames.kt` (117), `BleFrameCodec.kt` (105).
- Соответствие `docs/08` §4 (сверка с кодом):
  - GATT: сервис `7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01`, **7** характеристик (…5e02…5e08), CCCD `0x2902` на **6** notify
    (`AUDIO_DOWNLINK`, `CTRL_EVENTS`, `UI_STATE`, `CHAT_STREAM`, `STICKER_ALERT`, `OTA_CTRL`) — `PotsyGattSpecTest` 2;
  - реклама: `ADV_IND` с 128-битным UUID сервиса, scan response — service data `Potsy` под тем же UUID
    (docs/08 §4.1a, совпадает с `AndroidPotsyBleTransport`/`PotsyGattSpec`);
  - фрейминг: входящий `CTRL_EVENTS` `[len:u16le][opcode][args]` ≤ 512; JSON ≤ 2048; notify-чанки `≤ min(MTU,247)-3`,
    очередь ≤ 32 — `NotifyPumpTest` 4, `PotsyGattSpecTest` (mtu chunking), `PotsyLinkSessionTest` 11;
  - опкоды: `PING 0x01`, `PONG 0x02`, `BUTTON 0x10`, `TIME_SYNC 0x11`, `CALL_STATE 0x20`, `CALL_ACTION 0x21`,
    `PAIR_HELLO 0x30`, `PAIR_ACCEPT 0x31`, `PAIR_REJECT 0x32`, `PTT_STATE 0x40`, `ACK 0x7F`;
    `CallStateWire` (IDLE…ENDED 0..4), `CallActionWire` (ANSWER…CALLBACK 0..5);
  - pairing: код 6 цифр, окно **120 с**, LE SC passkey + `PAIR_HELLO/ACCEPT/REJECT` — `PairingMachineTest` 7
    (expiry, mismatch, invalid hello/non-digit, code-before-hello, hello-before-code);
  - `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`OTA_CTRL`/`CALL_STATE`/`CALL_ACTION`: `PotsyLinkSessionTest` 11
    (ping/pong sequence, time sync, ui state + ctrl call state + handsfree flag, JSON-схемы стикера/чата/OTA,
    rejection > 2048, link down reset), `ProdCompanionBleClientTest` 15 (start pairing advertises + accepts hello,
    без разрешений — ошибка без открытия транспорта, reconnect по bond, забытие устройства, сканирование,
    CALL_ACTION → telephony, async-отказ advertising сбрасывает рекламу);
  - права: `BLUETOOTH_SCAN (neverForLocation)`, `BLUETOOTH_CONNECT`, `BLUETOOTH_ADVERTISE` + legacy `BLUETOOTH/ADMIN (maxSdk 30)` в prod-APK (§2 #5); `BlePermissionChecker` — проверка runtime-разрешений (тест «start pairing without permissions returns clear error»).
- `docs/08` §4.1a называет `AndroidPotsyBleTransport`, `PotsyGattSpec`, `PotsyLinkSession`, `NotifyPump` — имена совпадают с кодом.
- UI компаньона (demo, мок): экран открывается, поиск/привязка/OTA-кнопки на месте, контент прокручивается до конца
  (`12_link_end.png`: последний блок выше дока, y≤1853 < 2182) — блокировки контента доком нет.
- В демо-режиме экран показывает **техножаргон** («Телефон — GATT server · системный диалог кода на Android»,
  «LINK LINKED», «fw 0.1.0», «аватар: IDLE») — это J1 P2-10/P2-13, не функциональный дефект (§7 R3-P2-3).
- **Требует железа (не проверялось):** реальный bond по системному passkey-диалогу; реклама/скан на реальном
  BT-контроллере; подключение ESP32-S3 (обе платы) и MTU-обмен; PING/PONG, TIME_SYNC, UI_STATE, CHAT_STREAM,
  STICKER_ALERT, CALL_STATE/CALL_ACTION, OTA_CTRL по проводу; отображение экранов/кнопок кубика и zhengchen;
  аудио uplink/downlink (Opus) на устройстве; поведение при разрыве/переподключении.
- Итог E5: **принято** (код и тесты соответствуют docs/08 §4; 42 `@Test` в `prod/ble` + 20 в `:core:model`).

## 6. Актуальность документации

| Документ | Статус | Факты |
|---|---|---|
| `docs/02_DESIGN_SYSTEM.md` | **актуален** | `TextMuted #7682A0` + WCAG ≥4.5 зафиксировано (подтверждено пересчётом §3 P1-3); инварианты `GlassCard`/`NeonReactiveBorder`, `PotsyDimens` (xs 4 … xxl 32, radii 12/18/24/999, touch 48), §8.1 (тексты, скролл под HUD со скримом, статус-бар, thumb-zone) — совпадают с кодом |
| `docs/03_DATABASE_AND_MIGRATIONS.md` | **актуален** | D-1 закрыт (DDL `pinned` удалён, `2.json` 17 таблиц, hash `a4cf6fd2…`); 17 `@Entity`, 15 DAO (проверено: 15 `interface …Dao`), 10 unit (2 файла) + 5 instrumented; `Migration1To2Test` валидирует через Room — зелёный на устройстве |
| `docs/08_ESP32_S3_BLE_SPEC.md` | **актуален** | §4.1a и таблицы §4 совпадают с `PotsyGatt`/`PotsyGattSpec`/`PotsyLinkSession`/`NotifyPump`/`AndroidPotsyBleTransport` (UUID, 7 характеристик, CCCD ×6, MTU 247, опкоды, pairing 120 с/6 цифр, чанки `min(MTU,247)-3`, очередь 32) |
| `README.md` | **актуален** | дерево модулей: 9 core (вкл. `engine-openai`, `prod-support`) + `app` + 8 feature; команды гейтов совпадают с `AGENTS.md` |
| `docs/00_OVERVIEW_AND_HANDOFF.md` | **дрейф (P2)** | 50: `:core:model` «13 файлов» — фактически **15** (нет `PotsyCtrlCodec.kt`, `Voice.kt`); 57: `:core:prod-support` «15 файлов main / 14 `src/test`» — фактически **33** `.kt` main (34 файла с манифестом) и **19** `src/test`; в списке нет `ble/*`; «Vault/RAG/MCP/BLE — безопасные заглушки» — BLE реализован (E5); 59: `:app` «MCP/BLE — заглушки», «34 `@Provides` + `@Named("appMode")` в `ProdModeModule`» — фактически **35** `@Provides` в `ProdBindingsModule.kt` (вкл. `@Named("appMode")` на :416), `ProdModeModule` нет; 238–239: «реальный GATT-стек — E5» (уже сделано); 332–336: «аудио/MCP/компаньон — безопасные заглушки … (E4–E5)» (E4/E5 сделаны); 357: строка `CompanionBleClient` — «GATT-стек — E5» и «что осталось: GATT server … CALL_STATE/OTA_CTRL» (сделано в E5); 366: `PotsyAudioService (ForegroundService …)` в списке «пока план» — фактически есть (E4, манифест `:core:prod-support`) |
| `docs/01_ARCHITECTURE.md` | **дрейф (P2)** | 213: «Vault/RAG/MCP/BLE — безопасные заглушки до следующих задач» — BLE не заглушка (E5) |
| `docs/10_BACKEND_AGENT_TASKLIST.md` | **дрейф (P2)** | 59: заголовок §1.1 «Фактический статус на HEAD `51ca321` (E2 …)», при этом MVP-5 помечен «сделано (E4)»; **70: MVP-7 «план»** — `ProdCompanionBleClient` «безопасная in-memory модель» — фактически E5 принят (`17cd572`/`2f70b65`) |
| `docs/HANDOFF.md` | исторический снимок | помечен датой (2026-12-22 21:40), намеренно не обновлён после E4/R2 — дефектом не считаю; при релизе заменить актуальным снимком |

## 7. Новые замечания R3 (все — P2)

| ID | Где | Суть | Что сделать |
|---|---|---|---|
| R3-P2-1 | `core/mock/.../telephony/MockTelephonyGateway.kt:312–337` (`startCallProgress`, добавлено в `1e322a6`) | живoй транскрипт звонка **дублирует одну и ту же финальную реплику** каждые 3 с до `MAX_LIVE_TRANSCRIPT_LINES`: в `09_active_call.png` — 4 одинаковые строки «Администратор 0:12/0:15/0:18/0:20 — "Бронь подтверждена, ждём вас в 20:00."» | в моке дописывать разные реплики (или сдвигать текст), а не копию `last` |
| R3-P2-2 | `feature/telephony/.../TelephonyScreens.kt` (`TranscriptRow`, `entry.role.label`) + `SpeakerRole` (USER/CONTACT/OTHER) | реплики агента подписаны «Агент», но бейдж роли — **«Другое»** (`OTHER.label`) | завести роль агента в маппинге подписи (или бейдж «Агент») без ломки `:core:model`-enum (маппинг в UI) |
| R3-P2-3 | `StickersScreen.kt:124,273`; `VaultScreen.kt:89,107,117,138`; `VaultViewModel.kt:47`; `CompanionScreen.kt:96,102,172,184,247,392,400,401`; `CompanionScreen.kt` (тема: `cyan/violet/amber/mint`) | остатки J1 P2-13 (техножаргон/сырые enum в UI): бейджи стикеров `CALL_DRAFT`, `CALENDAR_EVENT`, `CONTACT`, `PROMISE` (`type.name`); «SAF», «Document tree URI», `content://com.android.externalstorage.documents/tree/primary%3APotsyVault`, «FTS5 + ВЕКТОРЫ»; «Телефон — GATT server · системный диалог кода на Android», `LINK LINKED`, `LINKED`, «fw 0.1.0», «аватар: IDLE», `RINGING`; имена тем латиницей | заменить на человеческие подписи (J1 P2-10/P2-13), расширить `UiStringsGateTest` на `.name`-интерполяции в `PotsyBadge`/`text =` |
| R3-P2-4 | `docs/00:50,57,59,238–239,332–336,357,366`; `docs/01:213`; `docs/10:59,70` | дрейф документов после E4/E5 (см. §6) — противоречит AGENTS.md «код и документация обязаны совпадать» и критерию M0 «все ссылки на пути/классы актуальны» | синхронизировать (обязательство §8 п.1) |
| R3-P2-5 | `firmware/sdk/firmware/esp32` | сборка прошивки не воспроизводима побайтово: в образ вшиваются дата/время сборки и производный SHA-256 (107 байт разницы при идентичных исходниках; размеры совпадают) | опционально включить `CONFIG_APP_REPRODUCIBLE_BUILD=y` в `sdkconfig.defaults` обеих плат; до тех пор в отчётах о релизе сверять sha256 именно с `release/firmware/SHA256SUMS.firmware`, а не с результатом пересборки |
| R3-P2-6 | `core/designsystem/.../avatar/AvatarShapes.kt:116` (KDoc над `ring`) | комментарий «ось кольца — Y» противоречит новой реализации (`torusPoint` :164 строит XY-плоскость, ось Z) | поправить комментарий |
| R3-P2-7 | `docs/00:94` | «`@Test` в исходниках HEAD+новый файл = 474» — неточно: 474 = 469 unit + 5 androidTest; арифметика `478 = 469 + 9` (app в demo+prod) сходится | уточнить формулировку при синхронизации docs |

Наследуемые отложенные P2 (не новые): P2-2 (`CallDraft.mode` → миграция 2→3), compose-скрин-тест `GlassCard`
(нет `ui-test-junit4 1.10.x` в офлайн-кэше), остальные пункты `DESIGN_REVIEW.md` §4 (P2-2…P2-18), нон-блокеры
родительского ревью (source-grep `EdgeToEdgeDockGateTest`; тумблер «Резервное облако» при Air-Gap ON не disabled;
4-й чип профиля за кромкой `horizontalScroll` без fade).

## 8. Трекаемые обязательства

1. **До тега `v0.1.0-alpha` (обязательно):** синхронизировать docs по списку R3-P2-4/R3-P2-7
   (`docs/00` строки 50, 57, 59, 94, 238–239, 332–336, 357, 366; `docs/01:213`; `docs/10:59, 70`) и заменить
   `docs/HANDOFF.md` актуальным снимком. Без этого релизные документы противоречат коду.
2. **До тега:** пересобрать APK **из HEAD `54fb524`** (текущие релизные APK в
   `/home/al/code/potsy-release-artifacts/` собраны из `156cae7` — без E5); сборка чистая (не инкрементальная —
   см. §2 #12); sha256/размеры вписать в релизные заметки.
3. **Релиз 0.12 (Archi):** push локального коммита отчёта, GitHub Release `v0.1.0-alpha` с APK + merged-образами
   (сверить с `release/firmware/SHA256SUMS.firmware`), обновить docs/00 «факт на диске».
4. **Проверка на железе (после разрешения владельца, `AGENTS.md` §9):** прошить кубик и zhengchen, проверить
   привязку/голос/BLE по списку §5 «Требует железа»; результат — отдельным отчётом.
5. **Доводка UI (P2, отдельная карточка):** R3-P2-1, R3-P2-2, R3-P2-3 + отложенные P2-2 (`CallDraft.mode`) и
   `DESIGN_REVIEW.md` §4.
6. **Опционально:** R3-P2-5 (reproducible firmware build), R3-P2-6 (KDoc).

## 9. Что не проверено и почему

| Не проверено | Причина / граница верификации |
|---|---|
| Прошивка на железе: заливка, дисплей/кнопки/динамик, живое BLE-спаривание/обмен с телефоном, аудио Opus по BLE | платы не подключались/не прошивались (`AGENTS.md` п.9); BLE-клиент проверен JVM-тестами (`PotsyLinkProtocolTest` 42, `ProdCompanionBleClientTest` 15) и кодом, но не по радио |
| Реальные вызовы LLM/STT/TTS/эмбеддингов | правило владельца: во время разработки никаких генераций; покрыто unit-тестами (engine-openai 62, prod-support 158) |
| prod-flavor на эмуляторе | на эмуляторе проверен demo-пакет; prod собран (APK 20 602 113 Б) и проверен `aapt2` (права, пакет, версия) |
| Reduced Motion, fontScale 1.3, ландшафт/планшет, все 7 состояний аватара покадрово, диалог предпросмотра расписания | наследуется из `DESIGN_REVIEW.md` §8; в этой сессии не перепроверялось |
| Побайтовая воспроизводимость прошивки | сборка не воспроизводима (R3-P2-5); сверены размеры и природа отличий (даты/производные хеши) |

## 10. Артефакты

- Отчёт: `docs/reviews/REVIEW_M0_R2.md` (этот файл).
- Скриншоты моего прогона (demo-APK из `54fb524`, `emulator-5554` / AVD `pots_test`, API 34, 1080×2400 420dpi):
  `release/screenshots/m0_r3/01_core.png`, `02_dock_fan.png`, `03_pulse_end.png`, `04_stickers.png`,
  `05_vault.png`, `06_link_companion.png`, `07_calls.png`, `08_call_preview.png`, `09_active_call.png`,
  `10_settings_airgap.png`, `11_ptt_after.png`, `12_link_end.png`.
- Вспомогательные материалы (вне репозитория): `~/.hermes/profiles/linus/cache/scratch/r3_m0/`
  (`wt/` — worktree `54fb524`, `gradle2.log`, `instr.log`, `host.log`, `firmware/pio_*.log`, `shots/`,
  `parse_tests.py`, `schema_check.py`, `contrast2.py`, `fwdiff.py`, `fwdump.py`, `list_tests.py`).
- Worktree и эмулятор остаются для возможных уточнений; коммит отчёта и скриншотов — локальный, без push.
