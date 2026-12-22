# R1 — Независимое ревью поставки M0 (сборки, тесты, спека, docs, эмулятор)

- Задача: `t_51fc1785` (R1), исполнитель @linus, 2026-12-22.
- Репозиторий: `/home/al/code/potsy`, ветка `main`.
- Срез ревью: **`b9a0c84`** (J1: дизайн-ревью + docs/02 + токен `THINKING`), родители —
  `c9a752b` (D2), `51ca321` (E2), `74b509a` (K4 rework).
- Метод: все гейты выполнены **в чистом detached worktree на `b9a0c84`**
  (`~/.hermes/profiles/linus/cache/scratch/r1_m0/wt`, `local.properties` скопирован; после
  прогона worktree удалён) — рабочее
  дерево `/home/al/code/potsy` в момент ревью содержало незакоммиченные правки параллельной
  задачи **t_0e9b946b (E3, kodi, status=running)** (8 изменённых файлов + 4 новых в
  `android/core/prod-support`, `core/model`, `core/contracts`, `core/engine-openai`,
  `feature/core-agent`); они к M0 не относятся и в вердикт не входят.
- Правило владельца соблюдено: платные/бесплатные генерации через провайдерские API не
  выполнялись; платы не прошивались; чужие файлы не правились — только этот отчёт и скриншоты
  в `release/screenshots/m0/`.

## 1. Вердикт: **REWORK**

Сборки, тесты, артефакты и документация — **зелёные** (Android demo/prod, 276 unit-тестов,
обе прошивки, merged-образы побайтово совпадают с `release/firmware/`, 7/7 host-тестов,
приложение на эмуляторе стартует, 5 пространств работают, краша нет).

Вердикт REWORK — из-за дефектов, не соответствующих собственной спеке и брифу (часть
подтверждена мной лично на эмуляторе и кодом):

- **P0** (2): «шов» заливки `GlassCard` на полноширинных карточках (виден живьём на «Итогах
  дня», `08_digest.png`); служебные/dev-строки в пользовательском UI телефонии и Core (видны
  живьём на `07_calls.png`).
- **P1** (8): тёмные системные иконки статус-бара; вырождение кольцевых форм аватара в полосу
  (`CALL_ACTIVE`/`AMBIENT_REC`); контраст `TextMuted` 3.26–3.51:1 < 4.5; 453 raw `.dp` в
  feature/app при 0 использований `PotsyDimens`; предпросмотр звонка без обязательных полей
  и с CTA в верхней половине; HUD без скрима и конфликт цветов профиля; противоречие
  тумблеров и строки `routingPolicy` в «Системе»; активный звонок: рассогласование
  таймера/транскрипта и тройное кодирование состояния.
- **P1 (данные/контракт)** (2): `MIGRATION_1_2` добавляет `recording_sessions.pinned`, которого
  нет в `RecordingSessionEntity`/`2.json` (D-1 из D2; тест `Migration1To2Test` закрепляет
  фантомную колонку); BLE-контракт звонка: телефон шлёт только `UI_STATE`, `CALL_STATE (0x20)`
  не кодируется и `CALL_ACTION (0x21)` не обрабатывается, тогда как прошивка рисует экран
  звонка и действия только по `CALL_STATE` — требования `docs/USER_ADDENDUM.md` (текст о
  звонке на ESP32 + действия «Ответить/Перезвонить/Отклонить», отображение маршрута
  handsfree на устройстве) по проводу сейчас недостижимы.

Подробный список дефектов — §4. Все дефекты design-ревью J1 (`docs/reviews/DESIGN_REVIEW.md`)
воспроизведены и подтверждены; ниже они сведены с моими фактами и точными строками.

## 2. Таблица проверок (команда → результат)

Все команды выполнены реально, вывод — в сессии ревью. Android — в worktree на `b9a0c84`,
прошивка/host — в основном дереве (каталог `firmware/` чист, последний коммит по нему
`4a9112d`).

| # | Проверка | Команда | Результат |
|---|---|---|---|
| 1 | Android build demo+prod | `cd wt/android && ./gradlew --offline assembleDemoDebug assembleProdDebug testDemoDebugUnitTest` | **BUILD SUCCESSFUL in 1m 10s**, `474 actionable tasks: 208 executed, 266 from cache`, `EXIT=0` |
| 2 | Android unit-тесты (XML) | разбор `wt/android/**/build/test-results/**/TEST-*.xml` (49 файлов) | **276 tests / 0 fail / 0 err / 0 skip**; по модулям: engine-openai 62, telephony 47, mock 42, designsystem 42, prod-support 18, model 12, database 10, common 6, security 2, ai-hub 5, core-agent 8, pulse 5, companion 4, settings 4, stickers 4, vault 5 (16 модулей) |
| 3 | `@Test` в исходниках (`HEAD`) | `git grep -h '@Test' HEAD -- 'android/**/src/test/**/*.kt' \| wc -l` | **276** (совпадает с XML); `src/androidTest` — **5** |
| 4 | APK существуют, flavors | `ls -l wt/android/app/build/outputs/apk/*/debug/*.apk`; `aapt2 dump badging` | demo `app-demo-debug.apk` **19 871 947 Б**, `package com.potslab.potsy.demo`, `versionName=0.1.0-demo`; prod `app-prod-debug.apk` **20 290 509 Б**, `com.potslab.potsy`, `0.1.0`; targetSdk 36; `flavorDimensions="mode"`, `demoImplementation(:core:mock)`, `prodImplementation(:core:engine-openai, :core:prod-support)` |
| 5 | APK из основного дерева (для сверки с docs/00) | `ls -l android/app/build/outputs/apk/*/debug/*.apk`; `cmp`-эквивалент по zip-содержимому | 17:06: demo 20 252 585 Б / prod 20 966 482 Б; **состав идентичен** моей сборке: 180 записей у обоих, uncompressed 42 215 702 / 43 167 766 Б, отличаются только zip-паддингом/порядком (zipalign `-c -P 16` — OK у обоих) |
| 6 | Прошивка cube | `cd firmware/sdk/firmware/esp32 && pio run -e xiaozhi-cube-154` | **SUCCESS 32.95 s**; RAM 11.1% (36 256 / 327 680), Flash 46.3% (941 323 / 2 031 616); `firmware.bin` 941 744 Б (апдейт-ту-дейт, исходники не менялись с `4a9112d`) |
| 7 | Прошивка zhengchen | `pio run -e zhengchen-154` | **SUCCESS 31.58 s**; RAM 11.2% (36 624 / 327 680), Flash 46.5% (944 915 / 2 031 616); `firmware.bin` 945 344 Б; бины в слоте 0x1f0000 |
| 8 | merged-образы = текущая сборка | `python3 tools/make_merged.py <env> --out-dir <scratch>`; `cmp` с `release/firmware/*`; `sha256sum -c SHA256SUMS.firmware` | кубик 1 072 816 Б `sha256 9bf184cd…52a58`; zhengchen 1 076 416 Б `sha256 6c6be39a…8df877`; **`cmp` — побайтово равны** committed release-файлам; `sha256sum -c` — `OK` ×2 |
| 9 | Host-тесты ядра | `cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Release && cmake --build build/host -j8 && ctest --test-dir build/host --output-on-failure` | сборка EXIT 0; **7/7 passed** (21.30 s): `hg_core_tests` 836 cases/0 failed, `hg_copots_tests` 68/0, `hg_potsy_tests` 27/0, `hg_copots_codec_tests`, `hg_cores3_board_tests`, `hg_cjk_tests`, `hg_tailtiny_tests` — passed |
| 10 | Секреты/ключи в репо | `git grep -nIE '(sk-…\|api[_-]?key=…\|Bearer …\|AIza…\|ghp_…\|PRIVATE KEY)' HEAD`; `git ls-files HEAD \| grep -iE '\.(jks\|keystore\|p12\|pem\|env)$\|secret'` | совпадений **0**; `local.properties` в `.gitignore`; `android/LICENSE`, `firmware/LICENSE`, `firmware/NOTICE.md` на месте |
| 11 | Эмулятор: установка/запуск | `adb -s emulator-5554 install -r app-demo-debug.apk; am start com.potslab.potsy.demo/.MainActivity` (AVD `pots_test`, API 34, 1080×2400) | `Success`; процесс `pid 13744` жив после 5 минут навигации; `logcat` — **0 `FATAL EXCEPTION`**; `mCurrentFocus=com.potslab.potsy.demo/MainActivity` |
| 12 | Эмулятор: 5 пространств | `uiautomator dump` + тапы по `MorphingCommandDock` (веер: Pulse/Core/Stickers/Vault/Link) | пройдены все 5: Core (аватар IDLE, чат, трейс инструментов), Pulse (виджет, стикеры, свайп-подсказка), Stickers (7 новых/6 принятых, фильтры, оверлей редактирования), Vault (SAF не подключён, кнопки), Link (вкладки Компаньон/Звонки/AI Hub/Система; «Звонки» — Режим A/B/C, SIP-поля, TTS-чипы) |
| 13 | Эмулятор: скриншоты | `adb exec-out screencap -p` | 8 файлов в `release/screenshots/m0/`: `01_core.png`, `02_dock_fan.png`, `03_pulse.png`, `04_stickers.png`, `05_vault.png`, `06_link.png`, `07_calls.png`, `08_digest.png` |
| 14 | Визуальная проверка (мой глаз) | `vision_analyze` `08_digest.png` | подтверждено: «шов» заливки во всех 4 KPI-карточках и карточках тезисов (P0-1); иконки статус-бара тёмные на тёмном (P1-2) |

## 3. Спека vs код (`git grep HEAD`)

| Требование | Команда / источник | Факт | Итог |
|---|---|---|---|
| Нет `TODO`/`Coming soon` в feature/app | `git grep -nE 'TODO\|FIXME\|Coming soon' HEAD -- 'android/feature/*/src/main/*' 'android/app/src/*'` | 0 | ✅ |
| `NotImplementedError` | тот же grep | 1 рабочий throw: `AndroidTelephonyGateway.kt:164` (Режим A SIP, по AGENTS п.1) + комментарии/KDoc; в UI — dev-строка `TelephonyScreens.kt:175,656` | ⚠️ P0-2 |
| Нет SDK-импортов в feature/app | `git grep -nE '^import .*(sherpa\|litertlm\|litert\|ktor\|okhttp\|retrofit\|javax\.sip\|android\.bluetooth\|android\.net\.sip)' HEAD -- 'android/feature/*/src/main/*' 'android/app/src/main/*'` | 0 | ✅ |
| Feature зависит только от contracts/model/designsystem/common | `android/feature/*/build.gradle.kts` | все 8 модулей: `:core:designsystem`, `:core:contracts`, `:core:model`, `:core:common` + Compose/lifecycle/coroutines; `:feature:telephony` дополнительно `androidx.core.ktx`, `activity.compose`, `work.runtime.ktx` (платформенные API звонков) | ✅ |
| Нет hex-цветов в feature/app | `git grep -nE '0x[0-9A-Fa-f]{6,8}\|Color\(#' HEAD -- 'android/feature/*/src/main/*' 'android/app/src/main/*'` | 0 (hex только в `PotsyColors.kt`) | ✅ |
| Нет `NavigationBar`/`BottomNavigation` | grep по feature/app/designsystem | 0 | ✅ |
| `SpatialDeck`, `MorphingCommandDock`, `PotsyParticleAvatar`, `NeonReactiveBorder` | grep `fun …` по `android/` | все 4 есть в `:core:designsystem` (`components/`, `avatar/`) | ✅ |
| Аватар — 7 состояний | `core/model/.../Ui.kt:7-15` | `IDLE, LISTENING, THINKING, SPEAKING, AMBIENT_REC, CALL_ACTIVE, OFFLINE_ERROR` | ✅ |
| BLE UUID (8) | `PotsyGatt.kt:16-23` ↔ `firmware/.../potsy_link.hpp:31-39` ↔ `docs/08 §4.1` | 8 UUID (`…5e01`–`…5e08`) совпадают 1:1; `docs/08` таблица задаёт базу `…5e01` + суффиксы `…5e02`–`…5e08` | ✅ |
| BLE опкоды (11) | `PotsyGatt.Opcodes` ↔ `enum Opcode` в `potsy_link.hpp` ↔ `docs/08 §4.2` | 11/11 совпадают (`PING 0x01 … ACK 0x7F`, `PAIR_REJECT 0x32`); `CallStateWire`/`CallActionWire` есть в модели | ✅ (но см. P1-10 — не используются) |
| Room-таблицы ↔ docs/03 | разбор `2.json` (version 2, identityHash `a4cf6fd2…`) ↔ `docs/03` | 17 таблиц, все 17 имён и **все колонки** (по 3–34 на таблицу) упомянуты в docs/03; `MIGRATION_1_2` — см. P1-9 | ⚠️ P1-9 |
| Реальные интеграции звонков | manifest + grep | `PotsyCallScreeningService : CallScreeningService` (`BIND_SCREENING_SERVICE`, filter `android.telecom.CallScreeningService`, exported=true); `PotsyCallForegroundService` (`microphone`, exported=false); `TelephonyActionReceiver` (exported=false); `AndroidTelephonyGateway` — `CallLog.Calls` (`:529`), `ContactsContract` (`:576`), `TelephonyManager` CALL_STATE (API 31+/28–30/26–27, `:371-461`), `ACTION_CALL` (SIM confirm), `ScheduledCallWorker : CoroutineWorker` (`WorkManager.enqueueUniqueWork`, `:63-76`), `AudioRouteController`, `SecretaryController`/`SimCallStateMachine`; 10 permissions | ✅ |
| `docs/USER_ADDENDUM.md` в коде/UI | grep + чтение | Звонок по расписанию (WorkManager + `scheduled_calls`) ✅; журнал/контакты/скрининг/исходящий/статусы ✅; секретарь (сценарий `SecretaryController`, шаблон, саммари, стикеры «перезвонить/задача/контакт/обещание») ✅; уведомление на телефон (`ActiveCallNotificationBuilder`, действия) ✅; транскрипт с ролями, диаризация, переименование спикера и привязка к контакту (`RecordingDetailScreen.kt:306-434`, `RecordingDetailViewModel.kt:127-186`) ✅; **текст о звонке и действия на ESP32, маршрут handsfree на устройстве** — протокольно не замкнуто (P1-10) | ⚠️ P1-10 |
| Документация `docs/00`–`11` | `git ls-tree HEAD docs/`; скрипт проверки ссылок | все 12 файлов 00–11 на месте (+ ORIGINAL_BRIEF, USER_ADDENDUM, STATUS, reviews/); **87 относительных markdown-ссылок — 0 битых**; 54 backtick-пути: 22 «нерезолвленных» — ложные срабатывания (сокращения `.../`, артефакты сборки, `docs/01` без `.md`, `local.properties` намеренно вне git, `REVIEW_M0.md` — этот отчёт) | ✅ |
| README ↔ структура | `README.md:79` | дерево перечисляет 7 core-модулей, отсутствуют `:core:engine-openai`, `:core:prod-support` (фактически 9 core + app + 8 feature = 18) | ⚠️ P2-3 |

## 4. Дефекты

Формат: файл:строка (на `b9a0c84`) — суть — как проверено — что исправить. Приоритет: P0 блокер
приёмки, P1 существенный, P2 доводка.

### P0 — блокеры приёмки

**P0-1. Заливка `GlassCard` не заполняет карточку («шов» справа).**
- Где: `android/core/designsystem/.../components/GlassCard.kt:58-66` (внутренний `Box` с
  `.background(glass)` без min-констрейнта ширины) + `NeonReactiveBorder.kt:72` (`Box(modifier =
  modifier)` с `propagateMinConstraints = false` по умолчанию).
- Проверено: живьём на `release/screenshots/m0/08_digest.png` (мой запуск на эмуляторе) —
  в 4/4 KPI-карточках и в карточках тезисов заливка обрывается вертикально, справа до рамки
  тёмная полоса; разная ширина заливки = ширина контента. Совпадает с J1 P0-1.
- Исправить: `propagateMinConstraints = true` в `NeonReactiveBorder` **или** подложка
  `Modifier.matchParentSize()` под контентом `GlassCard`; проверить wrap-content баблы
  (`widthIn(max = 312.dp)`); добавить compose-скрин-тест full-width `GlassCard` с одним
  коротким `Text` (инвариант — `docs/02` §2.3).

**P0-2. Служебные/dev-строки в пользовательском UI.**
- Где (HEAD): `android/feature/telephony/.../TelephonyScreens.kt:175` («SIP-движок в prod
  пока не подключён — адаптер бросает NotImplementedError…»), `:181` («…движок в prod —
  заглушка»), `:187` («…ws://127.0.0.1:8765/telephony … в prod не подключён»), `:202`
  («SIP-пароль (в prod не сохраняется — SafeStorage с движком)»), `:225` («Роль
  CallScreeningService»), `:285` («Мост к внешнему провайдеру: ws://127.0.0.1:8765/telephony…»),
  `:401` («Правила CallScreeningService: белый список → …»), `:656` («Режим A (VoIP/SIP):
  движок в prod не подключён — подтверждение вернёт ошибку»); `feature/core-agent/.../
  CoreAgentScreen.kt:262` («PTT в доке: запись → thinking → speaking»).
- Проверено: `git grep` по HEAD (строки выше) + живьём на `07_calls.png` (видны `prod`,
  `NotImplementedError`, `SafeStorage`, `127.0.0.1:8765`).
- Исправить: пользовательские формулировки и disabled-состояния («VoIP-звонки в этой сборке
  недоступны», бейдж «скоро»), имена исключений/адрес моста/`SafeStorage` — в лог; в Core
  убрать dev-инструкцию (оставить подсказку только в пустом чате); правила скрининга — без
  имён сервисов («docs/02` §8.1).

### P1 — существенные

**P1-1. Кольцевые формы аватара вырождаются в полосу (`CALL_ACTIVE`, `AMBIENT_REC`).**
- Где: `core/designsystem/.../avatar/AvatarShapes.kt:117-165` — `ring`/`doubleRing` строят тор в
  плоскости XZ (`torusPoint`: ось кольца — Y); `ParticleEngine.kt:344-349` — `autoSpinPitch`
  даёт 0f для всех, кроме THINKING/OFFLINE_ERROR, т.е. у `CALL_ACTIVE`/`AMBIENT_REC` pitch
  остаётся 0 при взгляде камеры вдоль Z.
- Проверено: чтение кода + кадр J1 `release/screenshots/design/18_active_call.png` (по дампу
  `Аватар: CALL_ACTIVE`, визуально плоская полоса частиц).
- Исправить: базовый наклон сцены/стартовый pitch ~55–65° для ring-состояний либо строить
  кольцо в плоскости XY; тест на невырожденность проекции по Y (инвариант — `docs/02` §3.1).

**P1-2. Тёмные иконки статус-бара на тёмном фоне.**
- Где: `android/app/src/main/java/com/potslab/potsy/MainActivity.kt:46` —
  `enableEdgeToEdge()` без `SystemBarStyle.dark(...)`; манифест — `Theme.Material.NoActionBar`,
  приложение всегда тёмное.
- Проверено: `vision_analyze` `08_digest.png` — время/батарея/сеть почти сливаются с фоном;
  то же на остальных кадрах J1.
- Исправить: `enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
  navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))`; проверить светлую/тёмную
  системную тему.

**P1-3. Контраст `TextMuted` ниже нормы `docs/02` §7.**
- Факт (пересчитано мной по WCAG): `#5B6580` на `VoidBlack #04050A` — **3.51:1**, на
  `ObsidianSurface` — **3.34:1**, на `GlassElevated` 0.58/0.72 над Void — **3.36 / 3.26:1**;
  требование `docs/02` §7 — ≥ 4.5:1. `TextSecondary #9AA6C2` — 8.35:1.
- Где: `core/designsystem/.../theme/PotsyColors.kt:24` (`TextMuted`), используется для
  читаемых подписей/таймкодов в feature-экранах (J1 перечислил конкретные подписи).
- Исправить: читаемые подписи/таймкоды/бейджи на `textSecondary` (или поднять токен до
  `#7682A0`, 5.31:1 на VoidBlack, + обновить `ThemeTokensTest`); гейт по grep.

**P1-4. Размеры в экранах не через `PotsyDimens`.**
- Факт: в `android/feature/*/src/main` — **393** вхождения `[0-9]+.dp`, в `android/app/src/main`
  — **60** (итого **453**); использований `LocalPotsyDimens.current`/`dimens.*` в feature/app —
  **0** (только 2 импорта без использования: `CoreAgentScreen.kt:51`, `PulseScreen.kt:50`).
- Нарушение: `AGENTS.md` п.2, `docs/02` §2.3 и §8.1 («Размеры и отступы в `feature/*` и `:app`
  — только токены `PotsyDimens`/`PotsyShapes`, raw `.dp` запрещены»).
- Исправить: перевести отступы/радиусы/тач-зоны на `LocalPotsyDimens` (`xs/sm/md/lg/xl/xxl`,
  `cardPadding`, `touchTarget`, `dockHeight`), убрать мёртвые импорты, добавить grep-гейт.

**P1-5. Предпросмотр звонка не покрывает бриф и нарушает thumb-zone.**
- Где: `feature/telephony/.../TelephonyScreens.kt:611-672` (`OutgoingCallPreviewScreen`).
- Факт: нет обязательных полей «разрешённые данные» и «лимит времени» (`docs/ORIGINAL_BRIEF`
  §3.8, `docs/02` §8); выбор TTS/STT — read-only строка `Голос: ru_irina_medium · STT:
  gigaam-v4-ctc-int8…` (`:652-658`); приветствие собирается сырой подстановкой
  «Звоню по поручению Алексея — ${preview.goal}» (`:662-664`) — грамматика/имя собеседника/
  дисклеймер ИИ; CTA «Подтвердить и позвонить»/«Отмена» (`:667`) — сразу под карточкой в
  верхней половине экрана (в кадре J1 `16_call_preview.png` y 1098–1224 px = 46–51% высоты),
  без нижней панели и `navigationBarsPadding`; бейдж `CALL DRAFT` (`:631`) вылезает за правый
  паддинг.
- Исправить: блоки «Разрешённые данные» (чипы), «Лимит разговора» (60/120/180 с), выбор
  TTS/STT человеческими названиями; шаблон приветствия с именем/падежом и дисклеймером;
  CTA — фиксированная нижняя панель; при недоступном движке — disabled + причина.

**P1-6. HUD без скрима; профиль маршрутизации показан дважды и конфликтует по цвету.**
- Где: `:app` `SpatialShell.kt:320-327` — `HudStatusBar` лежит в `Box` поверх скролла
  (`align(TopCenter)`), скрима/градиента нет (`HudStatusBar.kt:113` — фон только у чипов);
  HUD показывает `HYBRID` (cyan), Core-чип —
  «Гибридный · выбрано» (amber); `Potsy 74% LINKED` смешивает батарею и статус связи.
- Проверено: `uiautomator` дампы (`01_core`: `Potsy 74% LINKED` + `HYBRID` + `Гибридный ·
  выбрано` одновременно; атрибуты цветов — из кода) + J1 кадры `03_stickers`, `12_pulse_feed`
  (контент уезжает под HUD).
- Исправить: градиентный скрим/клип под HUD; один источник профиля маршрутизации и один
  цвет; разбить батарею и статус связи.

**P1-7. «Система»: тумблеры и строка политики противоречат друг другу.**
- Где: `feature/settings/.../SettingsScreen.kt:195` (`checked =
  state.privacy.allowCloudFallback`) и `:202-203` (футер печатает `state.routingPolicy.allowCloud/
  fallbackToCloud/cloudProviderId`); `SettingsViewModel.kt:107` (`setAllowCloudFallback` →
  `updatePrivacy`), `routingPolicy` приходит из репозитория отдельно (`:68`).
- Проверено: чтение кода; J1 кадр `10_link_system.png` (тумблеры выкл — футер
  `allowCloud=true · fallback=true`).
- Исправить: синхронизировать тумблеры с `routingPolicy` или явно разделить два блока
  («Приватность» / «Активная политика — только чтение»); убрать дублирующий бейдж `AIR-GAP`.

**P1-8. Активный звонок: таймер/транскрипт и тройное кодирование состояния.**
- Где: `feature/telephony/.../TelephonyScreens.kt:690-745` (`ActiveAiCallScreen` с `:676`) —
  заголовок `"${state.name} · ${mode.label} · ${formatDuration(durationMs)}"` (`:696`), бейдж
  `СЕКРЕТАРЬ`, далее блок `РЕШЕНИЕ СКРИНИНГА` (`:740`), строка «Маршрут аудио: телефон /
  ESP32 / BT · handsfree: …» (`:725`) и `PotsyOptionRow` маршрутов.
- Проверено: код + J1 кадр `18_active_call.png` (таймер 0:02 при репликах до 0:07 — таймкоды
  транскрипта из фикстуры, не от clock звонка; маршрут и решение описаны по 2–3 раза; роли
  на английском; сквозь фон 98% просвечивает нижний экран — P2-14 J1).
- Исправить: таймкоды от одного call-clock; один статус-чип, одна строка маршрута, один
  блок решения (детали — свёрнуто); роли по-русски; фон оверлея alpha 1.0/blur.

**P1-9. `MIGRATION_1_2` создаёт колонку `pinned`, которой нет в сущности и схеме `2.json`.**
- Где: `core/database/.../PotsyMigrations.kt:16-19` — `ALTER TABLE recording_sessions ADD
  COLUMN pinned …` + `CREATE INDEX … index_recording_sessions_pinned`; в
  `core/database/.../entity/RecordingEntities.kt:12-25` 13 полей, `pinned` нет; в
  `schemas/.../2.json` колонки/индекса нет (проверено разбором `2.json`: 17 таблиц, у
  `recording_sessions` 13 колонок).
- Проверено также: `androidTest/.../Migration1To2Test.kt` (метод
  `migrate1To2_addsPinnedColumnAndKeepsFts5Tables`) прямо ассертит наличие `pinned` сырым SQL
  и **не открывает** мигрированную БД через Room, поэтому несовпадение схемы тест не ловит.
- Последствия: БД, поднятая миграцией с v1, получит 14-ю колонку во `recording_sessions` и
  индекс; Room при открытии сверяет фактическую схему с `2.json` (точное равенство набора
  колонок) → `IllegalStateException` на устройстве с v1. Свежая установка v2 не страдает.
- Исправить: одно решение — либо добавить `pinned: Boolean = false` + `Index("pinned")` в
  `RecordingSessionEntity` и перегенерировать `2.json` (тест миграции оставить), либо убрать
  DDL `pinned` из `MIGRATION_1_2`, поправить KDoc (`PotsyMigrations.kt:7`,
  `PotsyDatabase.kt:47`) и тест; в `Migration1To2Test` добавить открытие БД через
  `MigrationTestHelper`/Room-валидацию. Пока D-1 числится в `docs/03`/`docs/00` как
  известный дефект.

**P1-10. BLE-контракт звонка на стороне телефона не реализован (переданные требования
`USER_ADDENDUM` недостижимы по проводу).**
- Где: `core/mock/.../companion/MockCompanionBleClient.kt:145-180` и
  `core/prod-support/.../ProdMisc.kt:179` — `sendCallState(call)` кодирует **только
  `UI_STATE` JSON** (`screen="call"`, `avatar`, `title/subtitle`); нигде в Android нет
  кодирования CTRL `CALL_STATE (0x20)`; `PotsyGatt.CallStateWire`/`CallActionWire`
  (`core/model/.../PotsyGatt.kt:41-58`) не используются вне теста диапазона опкодов
  (`BleFrameCodecTest.kt:27-37`); обработчика `CALL_ACTION (0x21)` от устройства нет.
- Прошивка: `firmware/.../core/src/potsy_app.cpp:677-707` применяет `kCallState` (0x20) и
  только по нему заполняет `call_` (caller/summary/state/flags); `draw_call` при
  `call_.phase == None` рисует «Нет активного звонка», а кнопки `CALL_ACTION`
  (`kActAnswer/Decline/End/Intercept/Speaker`, `:533-566`) экран звонка шлёт только при
  активной фазе; `kCallFlagSpeaker` (`:566`, `:1268`) — от `CALL_STATE.flags`, а `handsfree`
  с Android не передаётся. `docs/08 §4.2` описывает `CALL_STATE`/`CALL_ACTION` как общий
  контракт.
- Последствия (USER_ADDENDUM, «Секретарь» и «Handsfree через устройство»): на ESP32 не
  появятся «кто звонил / о чём / действия» и маршрут handsfree по проводу — устройство
  покажет экран звонка без данных (в mock это маскируется обновлением `CompanionScreenPreview`
  в памяти). M1/E5 (реальный BLE-клиент) без этого упрётся в тупик.
- Исправить: добавить в `:core:model` кодеки `CallStateMsg`/`CallAction` (или typed-API
  `BleFrameCodec`) и слать `CALL_STATE` в `sendCallState` (caller, summary, state, dir,
  flags bit0 = `handsfree || speakerOn`), обрабатывать `CALL_ACTION` в контракте
  `CompanionBleClient` (события `BleEvent`), либо явно зафиксировать в `docs/08`/`docs/00`
  как открытый пункт M1 с карточкой в доске.

### P2 — доводка / документы

| ID | Где | Суть | Что сделать |
|---|---|---|---|
| P2-1 (D-2) | `core/mock/.../fixtures/VaultFixtures.kt:11`, `.../vault/MockVaultRepository.kt:22` | KDoc «19 заметок / граф 19 узлов», фактически 20 документов (D2) | поправить KDoc при следующей правке `:core:mock` |
| P2-2 (D-3) | `core/model/.../Sticker.kt:62` (`CallDraft.mode`) ↔ `StickerEntities.kt:48` + `2.json` `stickers` (34 колонки) | `CallDraft.mode` не персистится (`callMode` в таблице отсутствует) | миграция 2→3 с `callMode` или убрать поле из модели |
| P2-3 | `README.md:79` | дерево модулей перечисляет 7 core-модулей; нет `:core:engine-openai` и `:core:prod-support` (факт: 9 core + `:app` + 8 feature = 18) | обновить дерево/описание |
| P2-4 | `feature/telephony/.../PotsyCallScreeningService.kt:41-46` (`ContactsResolver.resolveParty`, `CalendarBusyChecker.isBusy`) | `onScreenCall` вызывается на main-thread, внутри — синхронные `contentResolver.query` (PhoneLookup) и чтение календаря; при медленном провайдере можно выйти за бюджет ответа скрининга | выполнять лукап с таймаутом/на фоновом потоке (система ждёт `respondToCall` до ~5 с) |
| P2-5 | `CoreAgentScreen.kt:51`, `PulseScreen.kt:50` | мёртвые импорты `LocalPotsyDimens` (0 использований) | удалить (связано с P1-4) |
| P2-6 | `docs/00` §2.1 (гейты `51ca321`) | зафиксированы размеры APK основного дерева (20 252 585 / 20 966 482 Б); чистая сборка `b9a0c84` даёт 19 871 947 / 20 290 509 Б при идентичном zip-содержимом (паддинг) | при релизе 0.12 перезаписать размеры/хеши фактических ассетов |
| P2-7 | design P2 (18 пунктов) | унаследованы из `docs/reviews/DESIGN_REVIEW.md` §4 (P2-1…P2-18): мета/даты Pulse, Vault-заметка/граф, waveform, роли транскрипта, расписание, Companion, AI Hub/Система, оверлеи, шрифты, fade у рядов | трекать в карточке правок UI; не дублирую |

## 5. Что не проверено и почему

| Не проверено | Причина / граница верификации |
|---|---|
| Прошивка на железе: заливка, дисплей/кнопки/динамик, живое BLE-спаривание с телефоном | платы не подключались/не прошивались (`AGENTS.md` п.9 — только с разрешения владельца); реального BLE-клиента в Android ещё нет (M1) |
| Реальные вызовы LLM/STT/TTS/эмбеддингов | жёсткое правило владельца: во время разработки никаких генераций; покрыто unit-тестами (62 `engine-openai`, 18 `prod-support`) |
| Instrumented-тесты (`:core:database:connectedDebugAndroidTest`, 5 `@Test`: FTS 3, миграция 2) | на `b9a0c84` не перезапускались (БД не менялась с `74b509a`, где было 5/5 по отчёту K4/D2); `Migration1To2Test` к тому же не валидирует схему через Room (см. P1-9) |
| prod-флейвор на эмуляторе (UI/манифест) | на эмуляторе проверен demo-пакет; prod собран, манифест/permissions проверены `aapt2` (10 permissions + WorkManager-разрешения; screening-сервис exported, FGS `microphone`, receiver exported=false) |
| Синхронизация GitHub и релиз `v0.1.0-alpha` | `git ls-remote origin refs/heads/main` = `62925ff`, локальный `HEAD` = `b9a0c84` — **12 локальных коммитов не запушены**; `gh release list -R potslab/Potsy-Project` пуст; это работа 0.12 (после R1), а не гейт R1 |
| Reduced Motion, fontScale 1.3, ландшафт/планшет, все 7 состояний аватара покадрово, создание расписания/AI-Hub-провайдера, Vault поиск/редактирование | наследуется из `DESIGN_REVIEW.md` §8; в этой сессии не перепроверялось |
| Работа E3 (`t_0e9b946b`, kodi) | незакоммиченные изменения в рабочем дереве параллельной задачи; в срез ревью `b9a0c84` не входят |

## 6. Трекаемые обязательства (не потерять)

1. P0-1, P0-2, P1-1…P1-8 — правки UI/designsystem (Kodi), с пересъёмкой эталонных кадров
   (в т.ч. «Итоги дня», «Звонки», предпросмотр/активный звонок) и повторным ревью.
2. P1-9 (D-1) — решение по `pinned`: сущность+схема либо удаление DDL; миграция 2→3 при
   необходимости; Room-валидация в `Migration1To2Test`.
3. P1-10 — BLE-кодеки `CALL_STATE`/`CALL_ACTION` и обработка `CALL_ACTION` на телефоне
   (или явная карточка M1/E5 с записью в `docs/00`/`docs/08`).
4. P2-1…P2-6 (вкл. README и `Migration1To2Test`), 18 P2 из `DESIGN_REVIEW.md`.
5. Instrumented-тесты перезапустить после правок БД; UI prod-флейвора — при следующем прогоне.
6. Релиз `v0.1.0-alpha` + push 12 коммитов в `potslab/Potsy-Project` (задача 0.12, Archi).

## 7. Артефакты

- Отчёт: `docs/reviews/REVIEW_M0.md` (этот файл).
- Скриншоты моего прогона (demo APK из `b9a0c84`, `emulator-5554` / AVD `pots_test`, API 34):
  `release/screenshots/m0/01_core.png`, `02_dock_fan.png`, `03_pulse.png`, `04_stickers.png`,
  `05_vault.png`, `06_link.png`, `07_calls.png`, `08_digest.png`.
- Вспомогательные выгрузки/скрипты ревью (вне репозитория):
  `~/.hermes/profiles/linus/cache/scratch/r1_m0/` (`gradle.log`, `pio_*.log`, `ctest.log`,
  `parse_tests.py`, `parse_schema.py`, `ble_compare.py`, `check_doclinks.py`, `contrast.py`,
  `ui_*.xml`, `shots/`, `merged/`). Worktree на `b9a0c84` удалён после прогона.
- Локальный коммит отчёта и скриншотов — без push.
