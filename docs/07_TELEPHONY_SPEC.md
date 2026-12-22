# 07 — Телефония: режимы, секретарь, handsfree и расписание

Статус: спецификация контрактов и реализации. Реальные контракты/модели —
`android/core/contracts/.../TelephonyContracts.kt`, `android/core/model/.../Telephony.kt`,
`android/core/contracts/.../UiRepositories.kt` (`TelephonyRepository`); демо-эталон —
`android/core/mock/.../telephony/MockTelephonyGateway.kt`, `core/mock/.../fixtures/SystemFixtures.kt`
(`restaurantTranscript`, `courierTranscript`, `callLog`, `scheduledCalls`, `roleState`,
`secretarySettings`).

Реализовано в production (Режим B, SIM):
- `feature/telephony/.../PotsyCallScreeningService` — `onScreenCall` (списки/контакты/«Занят»/
  календарь), `respondToCall`, запись `ScreeningDecision`, уведомления, `CALL_STATE` на ESP32.
- `app/src/prod/.../AndroidTelephonyGateway` + `ProductionTelephonyRepository` — `CallLog.Calls`,
  `ContactsContract`, `RoleManager`-роли, `ACTION_CALL`/`ACTION_DIAL`, Room (`call_sessions`,
  `scheduled_calls`), слушатель `TelephonyManager` CALL_STATE (`TelephonyCallback` API 31+ /
  `PhoneStateListener`) с таймаутом рингера, дедупликация журнала (`CallLogDeduper`).
- `feature/telephony/.../ScheduledCallWorker` — WorkManager, окно +5 мин, `missed`, повтор
  (`RepeatRuleParser`/`ScheduleCalculator`); **сам не набирает номер** — только уведомление
  «Позвонить агентом» (SIP) / «Позвонить по SIM» (`PendingIntent.getActivity` с
  `ACTION_CALL`/`ACTION_DIAL`) и «Отменить».
- `SecretaryController`, `AudioRouteController`, `ActiveCallNotificationBuilder`,
  `TelephonyNotificationManager`, `TelephonyActionReceiver`, `ScreeningPolicyStore`
  (списки/неизвестные номера редактируются в UI `ModesTab`).
- `PotsyCallForegroundService` объявлен только с типом `microphone` и предназначен для
  будущего движка Режима A (в Режиме B не стартует; `phoneCall`-тип требует
  `MANAGE_OWN_CALLS`/`ROLE_DIALER`).

Остаётся заглушкой в prod: Режим A (SIP-стек `SipCallEngine` — `NotImplementedError` в
`confirmCall`), `CallAgentDialog`/локальный STT/TTS в звонке, Режим C (`PluginTelephonyBridge`,
v2), `CallSummaryWorker`, `ScheduledCallReceiver` (AlarmManager), статус `blocked_air_gap`.
Требования владельца — [USER_ADDENDUM.md](USER_ADDENDUM.md). Смежные документы:
[04](04_AI_PROVIDERS_AND_MODELS.md) (GigaAM/Piper/LLM/маршрутизация), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md)
(аудио-пайплайн/Vault/RAG), [06](06_AGENT_TOOLS_AND_MCP.md) (`phone_prepare_call`/подтверждения),
[08](08_ESP32_S3_BLE_SPEC.md) (audio/handsfree/BLE), [03](03_DATABASE_AND_MIGRATIONS.md)
(таблицы `call_sessions`, `call_transcript_segments`, `scheduled_calls`), [09](09_SECURITY_PRIVACY_AND_TESTING.md)
(права/приватность/Air-Gap).

## 1. Контракт `TelephonyGateway` и модели

```kotlin
interface TelephonyGateway {                          // core/contracts/TelephonyContracts.kt
    fun roleState(): StateFlow<TelephonyRoleState>
    fun callLog(): Flow<List<CallLogEntry>>
    fun contacts(query: String): Flow<List<Contact>>
    suspend fun prepareCall(draft: CallDraft): AppResult<CallSession>
    suspend fun confirmCall(id: String): AppResult<CallSession>
    suspend fun endCall(): AppResult<Unit>
    suspend fun intercept(): AppResult<Unit>
    suspend fun answerCall(id: String): AppResult<Unit>
    suspend fun declineCall(id: String): AppResult<Unit>
    suspend fun setHandsfree(enabled: Boolean): AppResult<Unit>
    suspend fun setAudioRoute(route: AudioRoute): AppResult<Unit>
    suspend fun setBusyAutoAnswer(enabled: Boolean, greeting: String)
    suspend fun setSecretarySettings(settings: SecretarySettings)
    suspend fun scheduleCall(request: ScheduledCall): AppResult<ScheduledCall>
    suspend fun cancelScheduledCall(id: String): AppResult<Unit>
    /** Демо-триггер входящего вызова (в prod — реальный CallScreeningService). */
    suspend fun simulateIncomingCall(party: CallParty, mode: CallMode = CallMode.SIM_SCREENING): CallSession? = null
    val supportsIncomingSimulation: Boolean get() = false
    fun refreshRoleState() {}
    suspend fun onIncomingScreened(call: CallSession, decision: ScreeningDecision) {}
    suspend fun scheduledCall(id: String): ScheduledCall? = null
    suspend fun updateScheduledCall(schedule: ScheduledCall) {}
    val incomingCall: StateFlow<CallSession?>
    val activeCall: StateFlow<CallSession?>
    val callTranscript: StateFlow<List<CallTranscriptEntry>>
    val screeningDecision: StateFlow<ScreeningDecision?>
    val schedules: StateFlow<List<ScheduledCall>>
    val secretarySettings: StateFlow<SecretarySettings>
}
```

Модели (`model/Telephony.kt`, `AudioRoute` — `model/Recording.kt`):
- `CallState`: `IDLE`, `RINGING`, `DIALING`, `ACTIVE_AGENT`, `ACTIVE_USER`, `ENDED`.
- `CallDirection`: `INCOMING`, `OUTGOING`. `CallMode`: `SIP_VOIP` («VoIP/SIP»), `SIM_SCREENING`
  («SIM (скрининг)»), `PLUGIN` («Плагин»).
- `CallAction`: `ANSWER`, `DECLINE`, `END`, `INTERCEPT`, `SPEAKER`, `CALLBACK`.
- `CallParty(name, number?, contactId?)`; `CallSession(id, party, direction, mode, state,
  startedAt, endedAt?, goal?, summary = "", handsfree = false, audioRoute = PHONE_MIC,
  speakerOn = false, agentGreeting?, isSecretary = false, durationMs = 0, draftId?,
  recorded = true)`.
- `CallTranscriptEntry(id, callId, speaker, role: SpeakerRole, text, startMs, endMs,
  timestamp = 0)`.
- `SecretarySettings(busyAutoAnswerEnabled = false, greetingTemplate = "Здравствуйте! Я
  ассистент Алексея. Чем могу помочь?", maxDurationSec = 120, createStickers = true,
  notifyCompanion = true)`.
- `ScheduledCall(id, contactName, phoneNumber?, goal, scheduledAt, repeatRule?, enabled = true,
  mode = SIP_VOIP, status = "scheduled", maxDurationSec = 120)`.
- `CallLogEntry(id, party, direction, mode, state, startedAt, durationMs, summary = "",
  stickerIds = emptyList(), recorded = true)`.
- `Contact(id, name, phoneNumber, organization?, notes?)`.
- `ScreeningDecision(callId, action: CallAction, reason, rule?)`.
- `TelephonyRoleState(hasCallScreeningRole, hasDialerRole, hasContactsPermission,
  hasCallLogPermission, hasRecordAudioPermission)`.
- `TelephonyRepository` (`UiRepositories.kt`) — UI-обёртка: те же потоки + `prepareCall`,
  `confirmCall`, `endCall`, `intercept`, `answerIncoming`, `declineIncoming`, `setHandsfree`,
  `setBusyAutoAnswer`, `scheduleCall`, `cancelScheduledCall`, `searchContacts`.
- `AudioRoute`: `PHONE_MIC`, `PHONE_SPEAKER`, `BT_HEADSET`, `ESP32_HANDSFREE`.

Демо-эталон поведения (`MockTelephonyGateway`): `prepareCall(draft)` создаёт `CallSession` в
`CallState.IDLE` (`direction=OUTGOING`, `mode=SIP_VOIP`, `draftId=draft.id`, `summary=
"Ожидает подтверждения: <goal>"`) и кладёт в `pendingCalls`, возвращая `AppResult.Success`;
`confirmCall(id)` берёт из `pendingCalls` (иначе `AppResult.Error("Нет подготовленного
звонка: $id")`), переводит в `ACTIVE_AGENT` с `handsfree=true`, `audioRoute=
ESP32_HANDSFREE`, сидит транскрипт (`restaurantTranscript` → «Агент»/`OTHER`,
«Администратор»/`CONTACT`; `courierTranscript` → «Секретарь»/`OTHER`, «Курьер Игорь»/`CONTACT`)
и обновляет `durationMs` каждые 700 мс (живой транскрипт дописывает реплики до лимита 8
строк); `intercept()` → `ACTIVE_USER`, `handsfree=false`, `PHONE_MIC`, summary «Пользователь
перехватил звонок»; `answerCall/declineCall` для входящих; `setHandsfree` переключает
`ESP32_HANDSFREE`↔`PHONE_MIC`; `endCall()` → `ENDED`, `CallLogEntry` добавляется в начало
`callLog`. `simulateIncomingCall`: при `busyAutoAnswerEnabled=true` — `screeningDecision =
ANSWER/busy_auto_answer`, через 400 мс `RINGING→ACTIVE_AGENT`, `isSecretary=true`,
`agentGreeting=greetingTemplate`, `recorded = !secretaryEnabled && mode == SIP_VOIP`; иначе
`screeningDecision = CALLBACK/default`. Production-шлюз обязан сохранить эту семантику
состояний/потоков (события/поля), а отличия — только в реальных триггерах и транспорте.

## 2. Ограничения Android SDK (честно и явно)

| Что | Возможность стороннего приложения | Итог для Potsy |
|---|---|---|
| Доступ к **аудио SIM-звонка** (запись/подмена/стрим в приложение) | **Нет публичного API.** `CallScreeningService` не даёт аудио; `InCallService` (роль default dialer) управляет UI звонка, но аудиопоток остаётся у `Telephony`/`AudioManager` и недоступен для чтения/инъекции | Режим B не обещает захват SIM-аудио и полноценный голосовой диалог агента в SIM-звонке; максимум — скрининг, действия и суфлёр для пользователя |
| **Полный дуплекс + запись + TTS/STT агента** | Только если аудио идёт внутри приложения (VoIP/SIP через сеть) | Режим A — основной для агентских звонков/секретаря/расписания |
| **Входящие вызовы** (определение/отклонение/тишина) | `CallScreeningService` (API 24+; роль `ROLE_CALL_SCREENING` через `RoleManager` API 29+). Может `setDisallowCall`, `setRejectCall`, `setSilenceCall`, `setSkipCallLog`, `setSkipNotification`; `Call.Details` даёт номер/имя/направление (часть полей API 29+) | Режим B: скрининг + решения + уведомления; «Занят» может отклонять/молчаливо отклонять нежелательные звонки в SIM-режиме |
| **Ответ на SIM-звонок программно** | `CallScreeningService` не отвечает на звонок; ответ — через Telecom/`InCallService` (роль dialer) или системный UI. `CallRedirectionService` (API 29+) может перенаправить входящий SIM-звонок на другой номер/VoIP-точку (поддержка зависит от оператора/устройства) | Секретарь на SIM: полный голосовой сценарий — только через перенаправление на VoIP-точку (если поддерживается) или недоступен; в v1 — честный скрининг + уведомление «кто звонил/что нужно» не гарантируется (аудио нет) → секретарь полноценно работает в Режиме A |
| **Исходящий SIM-звонок** | `Intent.ACTION_CALL` (`CALL_PHONE` runtime) или `TelecomManager.placeCall` (роль dialer); `ACTION_DIAL` — без разрешения, с участием пользователя | Режим B: `prepareCall` → подтверждение → `ACTION_CALL`/`placeCall`; после соединения агент физически не слышит собеседника; суфлёр — подсказки пользователю |
| **Захват микрофона во время SIM-звонка** | Формально `RECORD_AUDIO` можно, но системный звонок имеет приоритет; на Android 10+ `VOICE_CALL`/`VOICE_COMMUNICATION`+`VoiceRxAudioSource` недоступны сторонним (приватные source). Громкая связь + микрофон даёт микс с эхом, качество непригодно для надёжного STT | Не использовать как штатный путь; экспериментальный «черновик заметки» — только с явным согласием и дисклеймером (v2, если вообще) |
| **Роли и политики Play/прошивок** | `ROLE_CALL_SCREENING` и `ROLE_DIALER` требуют явного выбора пользователем в системных настройках; некоторые OEM-прошивки ограничивают | UI онбординга: запрос ролей (`roleState`), понятные шаги, деградация без ролей |
| **Законодательство о записи разговоров** | Зависит от юрисдикции; уведомление второй стороны | UI-подтверждение согласия при включении записи/секретаря; индикатор; `CallSession.recorded` и настройка «не записывать»; секретарь объявляет себя («Я ассистент…») — см. §8 |

Эти ограничения — не «недоделки», а граница платформы; в UI/документации формулировать
именно так (см. USER_ADDENDUM: «для обычных SIM-звонков (Режим B) — CallScreening +
Assisted Dialer/суфлёр, без обещания невозможного захвата SIM-аудио»).

## 3. Режим A — VoIP/SIP full-duplex

Назначение: исходящие/входящие звонки агента и секретаря через SIP/WebRTC-точку, где аудио
целиком в приложении. `CallMode.SIP_VOIP`.

### 3.1. Архитектура (план; имена — предложение)

- Транспорт/сигнализация: SIP-стек (кандидаты — PJSIP/pjsua2, Linphone SDK, or WebRTC +
  SIP-шлюз (Asterisk/FreeSWITCH/провайдер SIP-to-WebRTC); выбор — отдельное tech-исследование
  с лицензиями/размером AAR/поддержкой Android 16 КБ pages; добавить в `libs.versions.toml`).
  Модуль-движок `:core:telephony-sip` (зависит от `:core:contracts`, `:core:model`,
  `:core:common`, `:core:security`, `:core:database`). Класс `SipCallEngine` (план):
  `register(account)`, `dial(target, headers)`, `answer()`, `hangup()`, `hold()`; события →
  `DefaultTelephonyGateway`.
- Учётные данные SIP (логин/пароль/домен/прокси) — в `SafeStorage` (шифрованно), не в
  комнате/логах/экспорте конфигов (docs/09 §3). Пользователь настраивает в Settings →
  Телефония (план: экран аккаунта SIP); без аккаунта Режим A недоступен (ошибка
  `AppResult.Error("SIP-аккаунт не настроен")`).
- Для интеграции с системным Telecom (вызовы, аудио-фокус, Bluetooth-гарнитура, CarPlay-like)
  рекомендуется `androidx.core:core-telecom` (self-managed `ConnectionService`,
  `CallManager`, разрешение `MANAGE_OWN_CALLS`) — даёт корректный `audioRoute`/фокус и
  управление аудио; либо классический `AudioRecord`/`AudioTrack`+`AudioManager` с
  `MODE_IN_COMMUNICATION` и `setCommunicationDevice`. Решение зафиксировать в ADR/доке.
- Аудио: 16 кГц моно PCM внутри, Opus-кодек для сети (24–32 кбит/с VOICE, 20 мс фреймы —
  под RTP); эхоподавление — встроенное в стек (PJSIP/Linphone/WebRTC AEC) или
  `AcousticEchoCanceler`; полный дуплекс: одновременно `AudioRecord`-поток (uplink) и
  `AudioTrack`/плеер (downlink).
- Входящие SIP-звонки: `SipCallEngine` → `DefaultTelephonyGateway` → `incomingCall`
  (`CallState.RINGING`, `CallMode.SIP_VOIP`) → секретарь/UI/уведомление (в т.ч. на ESP32,
  §6).

### 3.2. Диалог агента (исходящий звонок, `ACTIVE_AGENT`)

Конвейер (согласован с docs/04, docs/05):
1. `prepareCall(CallDraft)` → `CallSession(IDLE, OUTGOING, SIP_VOIP, draftId, goal)` — без
   звонка. `confirmCall(id)` — только после подтверждения пользователя (docs/06 §3.3):
   `dial(phoneNumber)` → `DIALING`; при ответе (200 OK) → `ACTIVE_AGENT`, `handsfree` по
   настройке маршрута (по умолчанию `ESP32_HANDSFREE`, если компаньон `LINKED`, иначе
   `PHONE_SPEAKER`/`PHONE_MIC`), запуск аудио и `CallAgentDialog`.
2. `CallAgentDialog` (план): системный промпт с `goal`, ограничениями (вежливость, не
   выдумывать, фиксировать договорённости), сценарий: приветствие → вопрос → уточнения →
   подтверждение → прощание. Greeting синтезируется `TtsProvider.synthesize(text,
   piperVoice, speed)` → Opus 24 кГц → сеть/ESP32. Реплики собеседника: `SttProvider`
   (GigaAM CTC/RNN-T локально; облако — только если разрешено профилем) + VAD-endpointing
   (docs/05 §3; `silencePauseMs` 800 мс) → `LlmProvider.streamChat` (main-конфиг) →
   TTS-поток. Barge-in: при обнаружении речи собеседника (VAD) остановить TTS-поток/очистить
   буфер воспроизведения и перейти к приёму; на ESP32 — кнопка TALK/PTT (docs/08 §3).
3. Транскрипт: каждый финализированный сегмент → `CallTranscriptEntry` (speaker: «Агент»/
   `OTHER` для агентского голоса, «Администратор»/`CONTACT`/имя из контактов для собеседника;
   `role`: `OTHER`/`CONTACT`, для пользователя при `ACTIVE_USER` — «Вы»/`USER`) + сохранение
   `call_transcript_segments` (docs/03 §3.4), `callTranscript` StateFlow. Диаризация по
   маршруту: uplink (микрофон/ESP32) — локальная сторона, downlink (SIP remote) — собеседник;
   если один канал/смешение — speaker embedding (docs/05 §4).
4. Завершение: `endCall()`/собеседник положил трубку/лимит длительности → `ENDED`;
   `durationMs = endedAt - startedAt`; саммари (`MeetingSummary`-промпт, docs/05 §8.1) →
   `CallSession.summary`; сохранение в Vault (`Transcripts/…md`, `Meetings/…md`) и
   `call_sessions.summary`; стикеры (docs/05 §8.2: `CALL_DRAFT`/`TASK`/`CALENDAR_EVENT`/
   `PROMISE`/`CONTACT`, `recordingId` или `callId` в контексте) → `StickerRepository` +
   `STICKER_ALERT` на ESP32; запись разговора (Opus-файл) — если `recorded=true`, путь в
   `Audio/`/`files/audio/` (миграция при необходимости, docs/03 §5.4), автоудаление по
   `PrivacySettings.autoDeleteAudioDays`.
5. `intercept()`: `ACTIVE_USER` — агент замолкает (TTS стоп), пользователь говорит сам;
   микрофон/маршрут: если `handsfree=true` — `ESP32_HANDSFREE` (или BT), иначе `PHONE_MIC`/
   `PHONE_SPEAKER` (`speakerOn`). Транскрипт продолжается с ролями «Вы»/`USER` и `CONTACT`.
   `setHandsfree(enabled)` переключает аудио-маршрут (телефон ↔ ESP32/BT) на живом звонке;
   ошибки (нет связи/маршрута) → `AppResult.Error`, состояние маршрута не меняется.

### 3.3. Секретарь во входящем `SIP_VOIP`-звонке

`SecretarySettings.busyAutoAnswerEnabled` ИЛИ правило (например «все входящие при DND»):
- `incomingCall` = `RINGING`, `isSecretary=true`, `agentGreeting=greetingTemplate`,
  `recorded` — по `SecretarySettings` и согласию (рекомендация: запись только при явном
  согласии/настройке; в демо `recorded = !secretaryEnabled && mode == SIP_VOIP` — для секретаря
  аудио может не записываться, но транскрипт текстом ведётся).
- Автоответ через 1–2 с после `RINGING` (демо: 400 мс) → `ACTIVE_AGENT`; `screeningDecision =
  ScreeningDecision(callId, ANSWER, "Режим «Занят»: отвечает агент-секретарь",
  rule="busy_auto_answer")`.
- Сценарий: приветствие `greetingTemplate` → выяснить кто звонит и что нужно → записать суть
  (ключевые пункты, имена, телефоны, время) → при необходимости взять обязательства
  («передам, что вы звонили») → попрощаться; лимит `maxDurationSec` (120 с) → мягкое
  завершение → `ENDED`.
- После звонка: `summary` (кто звонил, о чём, что делать), `CallLogEntry.summary`,
  `ScreeningDecision.reason`; если `createStickers=true` — стикеры: `CALL_DRAFT` («Перезвонить:
  <имя>»), `TASK`, `CONTACT` (имя/телефон), `CALENDAR_EVENT`, `PROMISE`; если
  `notifyCompanion=true` — на ESP32: экран уведомления (`STICKER_ALERT`/`CALL_STATE`/`UI_STATE`
  + текст «Курьер Игорь: доставка 18:00–20:00»), действия «Ответить»/«Перезвонить»/«Отклонить»
  (docs/08 §5); на телефоне — push-уведомление с действиями (`ActiveCallNotificationBuilder`/
  `TelephonyNotificationManager`,
  §6.3). Демо-фикстура: `courierTranscript` / `incomingCourierCall`.
- Пользователь в любой момент может перехватить: `intercept()` (если ещё идёт звонок) или
  «Перезвонить» после.

## 4. Режим B — SIM: `CallScreeningService` + Assisted Dialer

`CallMode.SIM_SCREENING`. Два независимых компонента:

### 4.1. `PotsyCallScreeningService` (реализовано)

```kotlin
class PotsyCallScreeningService : CallScreeningService() {   // android.telecom.CallScreeningService
    // шлюз берётся из TelephonyRuntime.gatewayOrNull() (Hilt-граф инициализирован в Application)
    override fun onScreenCall(callDetails: Call.Details) { ... }
}
```
- Манифест: `<service android:name=".telephony.PotsyCallScreeningService"
  android:permission="android.permission.BIND_SCREENING_SERVICE" android:exported="true">
  <intent-filter><action android:name="android.telecom.CallScreeningService"/></intent-filter>
  </service>`; роль: `RoleManager.ROLE_CALL_SCREENING` (API 29+) с fallback на
  `ACTION_CHANGE_DEFAULT`/настройки; `roleState().hasCallScreeningRole`.
- `onScreenCall(callDetails)`: `Handle` (`callDetails.handle?.schemeSpecificPart`) — номер;
  направление `callDetails.callDirection` (API 29+: `INCOMING`/`OUTGOING`; на API 26–28
  метода нет — считать входящим); имя контакта — `ContactsContract` (если
  `READ_CONTACTS`, иначе номер) через `ContactsResolver`.
- Правила (план, настраиваемые в Settings): чёрный/белый список, «неизвестные номера»,
  «режим Занят», контакты, перенаправление/переадресация (если доступно), спам-эвристики
  (локальные, без сети; в Air-Gap — только локальные правила). Результат —
  `ScreeningDecision(callId = "<номер/время>", action, reason, rule)` в `screeningDecision`.
- Ответ системе: `CallResponse.Builder()`: `ANSWER` → разрешить (`setDisallowCall(false)`),
  `DECLINE` → `setDisallowCall(true).setRejectCall(true).setSkipCallLog(false)`,
  `silence` (`CallAction.DECLINE` + правило `silence`) → `setSilenceCall(true)`;
  `CALLBACK` → обычный пропуск (`setDisallowCall(false)`). `respondToCall(callDetails,
  response)` — строго один раз.
- `simulateIncomingCall` в prod-шлюзе **не** используется как триггер (оставить дефолтную
  `null`/или внутреннюю для тестов): реальные входящие приходят из `onScreenCall`; для
  звонков, которые система разрешила, шлюз не получает аудио (см. §2) — создаёт
  `CallSession(RINGING, SIM_SCREENING)` для UI/лога и `screeningDecision`, а после
  пропуска фиксирует `ENDED` + `CallLogEntry` (длительность/аудио недоступны — `durationMs=0`
  или из `CallLog.Calls` c `READ_CALL_LOG`; `recorded=false`).
- «Занят» в SIM: при `busyAutoAnswerEnabled` сервис может отклонять/приглушать выбранные
  звонки (`screeningDecision` rule `busy_auto_answer`), но **не ведёт голосовой диалог**;
  уведомление «пропущенный: <кто>» + `CALL_DRAFT`-стикер «Перезвонить» (с пометкой, что
  разговор не записан). Тихий ринг (`SILENCE`) не помечается пропущенным в момент скрининга:
  сессия остаётся `RINGING`, а по `TelephonyManager` CALL_STATE `IDLE` (или таймауту рингера
  60 с) шлюз финализирует её `ENDED` (`durationMs=0`), очищает `incomingCall` и только тогда
  показывает «Пропущенный звонок»/стикер. Ответ пользователя (`OFFHOOK`) переводит сессию в
  `ACTIVE_USER`, `IDLE` — в `ENDED` с длительностью. Если оператор/устройство поддерживают
  `CallRedirectionService` и пользователь настроил VoIP-точку — возможна переадресация
  входящего SIM-звонка в Режим A (секретарь); это (план, опционально, помечать как
  unsupported-на-части-устройств).
- Списки скрининга (чёрный/белый, политика неизвестных номеров) редактируются в UI
  (LINK → Звонки → Режим B → «Списки и неизвестные номера») и сохраняются
  `ScreeningPolicyStore` (SharedPreferences) — читаются сервисом в `onScreenCall`.
- `READ_CALL_LOG`/`WRITE_CALL_LOG` (если пишем историю) — runtime; при отсутствии разрешения
  лог приложения (`call_sessions`) не пополняется системными звонками, но `onScreenCall`-решения
  работают. Не требовать разрешения сверх необходимого. Журнал приложения (`log_*`) и системный
  `CallLog` (`sys_*`) сливаются с дедупликацией (`CallLogDeduper`: тот же номер в окне 2 мин —
  одна запись, длительность подтягивается из системного журнала).

### 4.2. Assisted Dialer / суфлёр

- Если приложение назначено default dialer (`ROLE_DIALER`, `TelephonyRoleState.hasDialerRole`),
  можно реализовать `InCallService` (план, модуль `:core:telephony-sim`/`telecom`):
  собственный экран звонка (ответ/отклонение, mute, speaker, клавиатура), а во время
  звонка — **суфлёр**: `CallSession.goal`/подготовленный `CallDraft` и заранее сгенерированный
  скрипт (LLM/TTS в UI) отображаются текстом/подсказками пользователю, который говорит сам.
  Управление звонком (answer/decline/hangup/speaker) — через `InCallService`/`Call` APIs.
  Требования: `MANAGE_OWN_CALLS`? (для self-managed) — для default dialer roli нет; `InCallUI`
  должен обрабатывать все вызовы устройства — объёмная работа (v2, если браться; в v1 —
  достаточно быть совместимым с системным dialer: суфлёр как текст в приложении/на ESP32).
- Без роли dialer: «Assisted Dialer» = исходящий звонок через `Intent.ACTION_CALL` (или
  `ACTION_DIAL` без разрешения) + до/во время звонка пользователь видит скрипт в приложении
  и на ESP32 (`CALL_STATE`/`UI_STATE` + текст), может переключать громкую связь системными
  кнопками; приложение не вмешивается в аудио.
- Исходящий SIM-звонок из агента: `prepareCall(draft)` → подтверждение → `confirmCall(id)`
  (`draft.mode = SIM_SCREENING` из выбранного режима UI): проверить `CALL_PHONE` и номер; если
  `CALL_PHONE` есть — `ACTION_CALL`, иначе вернуть `AppResult.Error("Нет разрешения CALL_PHONE —
  используйте системный набор (ACTION_DIAL)")`. `CallState`: `IDLE→DIALING→ACTIVE_USER→ENDED`
  (аудио у пользователя; `OFFHOOK`/`IDLE` из CALL_STATE, таймаут DIALING 120 с).
  Транскрипт/секретарь в SIM-звонке недоступны — UI показывает скрипт цели. Для SIP-режима
  `confirmCall` бросает `NotImplementedError` (прод-заглушка движка Режима A), UI ловит и
  показывает ошибку в `message`.

## 5. Режим C — плагин

`CallMode.PLUGIN`. Экспериментальный, **v2** (docs/00 §6, docs/10): `PluginTelephonyBridge`
(план) — точка расширения для внешних телефоний-плагинов/железа (например USB/Bluetooth
GSM-шлюз, сторонний SIP-клиент с API, Auto/SDK другого устройства). Договор: реализует
`TelephonyGateway`-совместимый адаптер или подключается через явный интерфейс в
`:core:contracts` (новая правка контракта — только после согласования с первым агентом/mock/
тестами/docs). В v1: `CallMode.PLUGIN` может отображаться в истории (фикстура `log_4`), но
`prepareCall` в этом режиме возвращает `AppResult.Error("Режим «Плагин» не подключён")`.
Не обещать функций; критерии готовности и интеграции — в docs/10 (v2).

## 6. State machine звонка (единая для всех режимов)

```mermaid
stateDiagram-v2
    [*] --> IDLE
    IDLE --> DIALING: prepareCall(draft) + confirmTool / confirmCall(id) [SIP_VOIP]
    IDLE --> DIALING: confirmCall(id) → ACTION_CALL [SIM_SCREENING]
    DIALING --> ACTIVE_AGENT: 200 OK (SIP) → CallAgentDialog
    DIALING --> ACTIVE_USER: SIM-звонок соединился (dialer)
    DIALING --> ENDED: занято/отказ/таймаут/endCall
    IDLE --> RINGING: входящий SIP-звонок (SipCallEngine)
    IDLE --> RINGING: входящий SIM (PotsyCallScreeningService: разрешён)
    RINGING --> ACTIVE_AGENT: sip: busyAutoAnswerEnabled → автоответ (секретарь, isSecretary=true)
    RINGING --> ACTIVE_USER: answerCall / answerIncoming (пользователь)
    RINGING --> ENDED: declineCall / DECLINE / silent / таймаут рингера
    ACTIVE_AGENT --> ACTIVE_USER: intercept() — пользователь перехватил
    ACTIVE_USER --> ACTIVE_AGENT: вернуть звонок агенту (возврат в секретаря/агента) [план]
    ACTIVE_AGENT --> ACTIVE_AGENT: setHandsfree / смена audioRoute / barge-in
    ACTIVE_USER --> ACTIVE_USER: setHandsfree / speakerOn
    ACTIVE_AGENT --> ENDED: endCall / remote BYE / maxDurationSec (секретарь)
    ACTIVE_USER --> ENDED: endCall / remote BYE / сброс
    ENDED --> [*]: summary, стикеры, callLog, заметки Vault
```

Пояснения к переходам и инвариантам:
- `confirmCall(id)` без `prepareCall`/pending → `AppResult.Error("Нет подготовленного звонка:
  id")` (демо-контракт). `confirmCall` идемпотентно запрещает повторный ответ.
- В `ACTIVE_AGENT` всегда работает `CallAgentDialog` (исходящий: цель `CallSession.goal`;
  входящий секретарь: сценарий секретаря + `greetingTemplate`); в `ACTIVE_USER` агент не
  говорит (микрофон не инжектируется в линию), но транскрипт/саммари продолжаются (SIP).
- В SIM-режиме (`SIM_SCREENING`) состояния `ACTIVE_AGENT` для секретаря недостижимы без
  `CallRedirectionService` (план, опционально) — см. §2/§4.
- `CallSession.audioRoute`: `PHONE_MIC` (трубка), `PHONE_SPEAKER`, `BT_HEADSET`,
  `ESP32_HANDSFREE`; переключается `setHandsfree(true/false)` (ESP32/BT ↔ телефон) и системой
  (BT). При потере маршрута (BLE disconnect) — откат на `PHONE_SPEAKER`/`PHONE_MIC` с
  уведомлением, звонок не рвётся (план: зафиксировать и покрыть тестом).
- `screeningDecision` — последнее решение скрининга (вход или ручное действие); `CallAction`.
- Отмена/ошибки: `AppResult.Error` с русским текстом; события StateFlow не «залипают»
  (`activeCall=null`, `incomingCall=null` после `ENDED`/отклонения; `callTranscript`
  очищается при старте нового звонка).

## 7. Расписание звонков (`ScheduledCall`, `ScheduledCallWorker`) — реализовано (Режим B, v1)

Модель: `ScheduledCall(id, contactName, phoneNumber?, goal, scheduledAt, repeatRule?,
enabled=true, mode=SIP_VOIP, status="scheduled", maxDurationSec=120)`. `repeatRule` — строка
RRULE-подобная (подмножество: `FREQ=DAILY;INTERVAL=1`, `FREQ=WEEKLY;BYDAY=MO`; `null` — один
раз); парсер `RepeatRuleParser` + `ScheduleCalculator` и тесты — реализованы.

- Планирование: `scheduleCall(request)`: валидация (`scheduledAt` в будущем, `goal` непуст,
  номер или контакт), `id` генерируется («sch_<n>» при пустом), сохранение в `scheduled_calls`
  (Room, миграция 1→2 — сделано, docs/03), `WorkManager` unique work на ближайшее время;
  `cancelScheduledCall(id)` — удаление из БД + отмена unique work.
- Исполнение: `ScheduledCallWorker` (WorkManager, OneTimeWorkRequest + перепланирование
  следующего повтора). Worker проверяет `enabled`/время (`NOT_YET`/`DUE`/`MISSED`), обновляет
  `status` (`scheduled`/`notified`/`missed`) и показывает уведомление с действиями
  «Позвонить агентом» (SIP — receiver → `prepareCall`+`confirmCall`) или «Позвонить по SIM»
  (напрямую `PendingIntent.getActivity` с `ACTION_CALL` при `CALL_PHONE`, иначе `ACTION_DIAL`)
  и «Отменить». **Сам Worker звонок не инициирует** — фоновый набор без явного действия
  пользователя запрещён политикой; в отличие от ранней идеи §7 Alarms здесь не используются
  (только WorkManager, `SCHEDULE_EXACT_ALARM` не запрашивается). Статус `blocked_air_gap` и
  проверка Air-Gap в worker не реализованы (нужны вместе с SIP-движком Режима A).
- Окно срабатывания: WorkManager может сработать позже `scheduledAt` из-за Doze; в пределах
  окна +5 мин — `DUE`, позже — `MISSED` с уведомлением «Пропущен запланированный звонок:
  <contact> — <goal>» и «Позвонить сейчас» (ручное подтверждение).
- `schedules: StateFlow<List<ScheduledCall>>` — из БД (ORDER BY scheduledAt ASC), после
  изменений worker'а обновляется.

## 8. Этика, согласие и UX

- **Согласие на запись:** при включении записи звонков/секретаря — явный экран-подтверждение:
  «Запись разговоров может быть ограничена законом вашего региона. Вы уведомляете собеседника
  о записи/ассистенте». Настройка `recordCalls` (по умолчанию — выкл. для SIM/секретаря;
  для исходящего агента в SIP — при желании пользователя, помечать в UI). `CallSession.recorded`
  и `CallLogEntry.recorded` отражают факт; аудиофайлы — в приватном хранилище, с автоудалением
  (docs/05 §2.3) и кнопкой «удалить запись».
- **Раскрытие ИИ:** секретарь в первом предложении представляется ассистентом
  (`greetingTemplate`); исходящий агент — «Здравствуйте! Это голосовой ассистент Алексей… /
  по поручению Алексея…». Не выдавать агента за человека. Запрещено имитировать личность
  владельца/обман (фишинг/социотехника) — добавить в системный промпт и тесты.
- **Контроль пользователя:** перехват в любой момент (`intercept`), кнопка «Стоп» в
  уведомлении, лимит `maxDurationSec`, возможность отключить секретаря/запись/уведомления
  на ESP32; «Держу слово»/стикеры создаются только если включено `createStickers`.
- **Приватность:** транскрипты/саммари — локально в Room/Vault; на ESP32 — только
  необходимый минимум (имя/тема/статус, без сырого транскрипта, если пользователь не включил
  показ); в `network_log` — запись исходящих SIP/облачных запросов; Air-Gap блокирует
  облачные STT/TTS/LLM (тогда секретарь — только локальные GigaAM/Piper/LiteRT-LM).
- **UX-состояния UI:** `IDLE` (журнал/расписание/контакты), `RINGING` (карточка входящего с
  «Ответить»/«Отклонить»/«Секретарь», `screeningDecision.reason`), `DIALING`, `ACTIVE_*`
  (таймер, маршрут: «ESP32-S3 handsfree»/«Телефон»/«BT», список реплик `callTranscript`,
  кнопки «Перехватить»/«Handsfree»/«Завершить», для SIM — «Скрипт звонка»), `ENDED` (саммари,
  стикеры, «Перезвонить», заметка в Vault). Ошибки permissions/ролей — ненавязчивые баннеры
  со ссылкой в системные настройки.

## 9. Контракты с GigaAM / Piper / OpenAI

- **STT (GigaAM и облако):** вход — PCM 16 кГц моно 16-bit LE; для SIP — декодированный Opus
  RTP-поток (20 мс → PCM); для ESP32 uplink — Opus 60 мс 16 кГц (docs/08 §5). Поток:
  `SttProvider.startStreaming(settings, recordingId = callId)`; `Partial` — обновление
  «живой» строки в `callTranscript` (опционально, ≤ 2 Гц), `Final`/`Diarized` — запись в
  `call_transcript_segments`. `SttSettings.engine = GIGAAM_LOCAL` (CTC для потока, RNN-T для
  важных звонков/перетранскрибации), `cloudFallback`/`OPENAI_CLOUD` — только если профиль
  маршрутизации и Air-Gap допускают (docs/04 §2). Таймаут финализации сегмента: ≤ 1.2 с
  после `silencePauseMs` (цель; замерять).
- **TTS (Piper и облако):** `TtsProvider.synthesize(text, voice, speed)` — PCM 22.05 кГц
  (из модели голоса) → ресемплинг в 24 кГц для ESP32/Opus-сети или 48/16 кГц для SIP/телефона
  (по возможностям стека). Первый чанк — не позднее ~0.4–0.6 с после получения первого
  токена LLM/начала фразы (стриминг по фразам, docs/04 §6.2). Облачный TTS — только при
  разрешённом профиле. Голос секретаря/агента — выбранный в настройках Piper-голос
  (`ru_irina_medium` и др.).
- **LLM:** main-конфиг для `CallAgentDialog` (в Air-Gap — локальная LiteRT-LM; без модели —
  `AppResult.Error`/сообщение «Локальная модель не установлена» до начала звонка); background —
  для саммари после звонка. Function calling в звонке: не вызывать внешние инструменты без
  необходимости; разрешены `calendar_find_free_slots` (для брони) после подтверждения
  владельцем сценария (цель звонка задана пользователем) — либо заранее передать результат в
  системный промпт; `phone_prepare_call` из самого звонка запрещён (рекурсия).
- **Бюджет задержки (цель):** пауза между концом реплики собеседника и началом ответа
  агента ≤ 1.5–2.0 с на устройстве среднего класса (ASR finalize 0.3–0.6 + LLM TTFT 0.4–1.0
  + TTS first chunk 0.3–0.5); при превышении — короткая фраза-заполнитель («Секунду,
  уточняю…») по таймеру 1.2 с; измерять в тестах (лог TTFT/ASR/TTS, без ПДн).
- **Шум/эхо:** при звонке через ESP32/громкую связь — AEC на стороне устройства/стека
  (проверить прошивку и `AudioRoute`); при плохом качестве STT — fallback на RNN-T,
  предупреждение в UI; не отправлять аудио в облако для повышения качества без явного
  согласия пользователя.

## 10. Handsfree через ESP32-S3 и BT

- `AudioRoute.ESP32_HANDSFREE`: uplink — микрофон кубика (I2S 16 кГц) → Opus 16 кГц/60 мс
  по `AUDIO_UPLINK`; downlink — `AUDIO_DOWNLINK` Opus 24 кГц → ЦАП/динамик (docs/08 §5).
  `DefaultTelephonyGateway`/`CallAudioRouter` (план) подменяет источник/приёмник PCM в
  `CallAgentDialog`/`AudioPipelineService`: вместо `AudioRecord`/`AudioTrack` телефона —
  потоки `CompanionBleClient` (`AUDIO_UPLINK`/`AUDIO_DOWNLINK`, `PTT_STATE`, `CTRL`).
- Звонок на ESP32: `CALL_STATE` (`IDLE/RINGING/DIALING/ACTIVE/idle`), `UI_STATE.avatar` +
  `screen=call`, `CHAT_BUBBLE` — строка «Курьер Игорь: …» / «Звонок: Пряный», `STICKER_ALERT`
  для «Перезвонить»; кнопки: TALK (PTT/ответ на входящий звонок? — согласовать с docs/08 §3:
  TALK=BOOT, UP/DOWN=громкость; для входящего — UP «Ответить», DOWN «Отклонить», отображать
  на экране; в v1 приоритет — управление с телефона, на ESP32 — отображение + PTT).
- Переключение маршрута: UI (телефон) и/или кнопка на устройстве; `setHandsfree(enabled)` и
  `setAudioRoute(route: AudioRoute)` (метод есть в контракте и реализован в mock/prod:
  `AudioRouteController` переключает `PHONE_MIC`/`PHONE_SPEAKER`/`BT_HEADSET`/`ESP32_HANDSFREE`;
  реальное BLE-аудио — с движком Режима A, деградация при потере BLE — по следующему пункту).
- Деградация: нет `CompanionLinkState.LINKED`/BLE потерян → `setHandsfree(false)`-эквивалент
  (маршрут на телефон), уведомление, звонок продолжается; на ESP32 — экран `offline_error`.
- BT-гарнитура: системный `AudioManager`/`core-telecom` маршрут `BT_HEADSET`; `speakerOn`
  переключает громкую связь; без собственного аудиоконвейера (SIP-стек сам использует
  выбранное устройство).
- Задержка BLE-аудио: 60 мс фрейм + jitter-буфер 2–3 фрейма (120–180 мс); не копить больше
  200 мс (иначе разговор «неудобный»); при переполнении — дропать старые фреймы, логировать.

## 11. Уведомления и фоновые компоненты (частично реализовано)

- Каналы (`TelephonyNotificationManager`): `calls` (IMPORTANCE_HIGH — входящий звонок/запрос
  секретаря, full-screen intent только при `NotificationManager.canUseFullScreenIntent()` —
  API 34+ проверяется), `call_summary` (DEFAULT — итоги звонка/пропущенный), `scheduled_calls`
  (DEFAULT — напоминание/результат), `stickers` (DEFAULT). Действия — `PendingIntent` →
  `TelephonyActionReceiver` (`ACTION_ANSWER`/`ACTION_DECLINE`/`ACTION_STOP`/`ACTION_INTERCEPT`/
  `ACTION_HANDSFREE`/`ACTION_SCHEDULE_CALL`/`ACTION_SCHEDULE_CANCEL`); для Android 12+
  `PendingIntent.FLAG_IMMUTABLE`; «Перезвонить»/«Позвонить по SIM» — сразу
  `PendingIntent.getActivity` с `ACTION_CALL`/`ACTION_DIAL` (без BAL-риска `startActivity` из
  receiver). Билдеры — `ActiveCallNotificationBuilder`, публикация — `TelephonyNotificationManager`.
- `TelephonyActionReceiver` (BroadcastReceiver, exported=false): действия из уведомлений →
  `TelephonyGateway` (`answerCall`/`declineCall`/`intercept`/`endCall`); исходящие SIM-звонки —
  через activity-PendingIntent уведомления; для SIP-расписания — `prepareCall`+`confirmCall` с
  уведомлением об ошибке, пока движок Режима A — заглушка.
- `ScheduledCallWorker` (WorkManager) — реализовано; `ScheduledCallReceiver` (AlarmManager) —
  не реализован (WorkManager, точность ~15 мин).
- Кнопки ответа/отклонения/завершения SIM-звонка в UI меняют только модель приложения
  (`answerCall`/`declineCall`/`endCall`): разрешения `ANSWER_PHONE_CALLS` нет, сам звонок
  пользователь поднимает/сбрасывает в системном диалере, модель синхронизируется по CALL_STATE
  (`SimCallStateMachine`).
- `CallSummaryWorker` (план): после `ENDED` — транскрипт → `MeetingSummary` (LLM, background-
  конфиг) → `call_sessions.summary`, заметка Vault, стикеры; при Air-Gap — локальная модель
  или «саммари недоступно (локальная модель не установлена)» без потери транскрипта.
- `CallTranscriptRepository`/`CallDao`: доступ к `call_sessions`/`call_transcript_segments`
  (docs/03 §3.4); `callLog()` — проекция из `call_sessions` (`log_*`) + системный `CallLog`
  (`sys_*`, при `READ_CALL_LOG`), слияние с дедупликацией `CallLogDeduper`.
- Манифест `:feature:telephony` (факт): сервисы `PotsyCallScreeningService` (`BIND_SCREENING_SERVICE`,
  intent-filter `android.telecom.CallScreeningService`), `PotsyCallForegroundService`
  (`foregroundServiceType="microphone"`, только будущий Режим A; в Режиме B не стартует),
  receiver `TelephonyActionReceiver` (exported=false); разрешения: `READ_CALL_LOG`,
  `READ_CONTACTS`, `READ_PHONE_STATE`, `CALL_PHONE`, `READ_CALENDAR`, `POST_NOTIFICATIONS`,
  `USE_FULL_SCREEN_INTENT`, `RECORD_AUDIO`, `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_MICROPHONE`. Runtime-запрос из UI: всё кроме `USE_FULL_SCREEN_INTENT`,
  `FOREGROUND_SERVICE*` и `RECORD_AUDIO` (микрофон нужен только движку Режима A).
  `ANSWER_PHONE_CALLS`, `BLUETOOTH_*`, `SCHEDULE_EXACT_ALARM`, `MANAGE_OWN_CALLS`,
  `FOREGROUND_SERVICE_PHONE_CALL` не используются и не запрашиваются; `RoleManager` для
  `ROLE_CALL_SCREENING`/`ROLE_DIALER` — запрашивать в UI, отображать `roleState`.

## 12. Данные и маппинг

- `call_sessions` ↔ `CallSession` (docs/03 §3.4; поля совпадают: `partyName`, `partyNumber`,
  `partyContactId`, `direction`, `mode`, `state`, `startedAt`, `endedAt`, `goal`, `summary`,
  `handsfree`, `audioRoute`, `speakerOn`, `agentGreeting`, `isSecretary`, `durationMs`,
  `draftId`, `recorded`).
- `call_transcript_segments` ↔ `CallTranscriptEntry` (`speaker`, `role`, `text`, `startMs`,
  `endMs`, `timestamp`).
- `callLog()` — из `call_sessions` (`ENDED`) с `stickerIds` из таблицы стикеров (связь по
  `callId`/`draftId`; в v1 — пустой список или из `stickers` при наличии колонки) — при
  необходимости добавить связь миграцией (docs/03 §5.4).
- `scheduled_calls` (реализовано, миграция 1→2, docs/03): `id` PK, `contactName`, `phoneNumber`,
  `goal`, `scheduledAt`, `repeatRule`, `enabled`, `mode`, `status`, `maxDurationSec`,
  `createdAt`, `updatedAt`.
- `contacts` — системный `ContactsContract` (не дублировать в SQLite, кроме кэша при
  необходимости; `Contact` из `ContactsResolver`).
- `SecretarySettings` — DataStore/Settings (не секреты), дефолты как в `SecretarySettings`.
- SIP-аккаунт (план): `sipAccounts` в `SafeStorage` (JSON, шифрованно) + несекретные поля
  (домен/имя пользователя) в DataStore.

## 13. Тест-план (без реальных звонков и платных вызовов)

1. **State machine/шлюз (unit, фейковый SIP-транспорт и фейковые провайдеры):**
   `prepareCall`→`confirmCall`→`ACTIVE_AGENT`→`intercept`→`ACTIVE_USER`→`endCall`→`ENDED`
   (+`callLog`, `summary`), входящий `RINGING`→`answerCall`/`declineCall`, `simulateIncomingCall`
   с `busyAutoAnswerEnabled` true/false (решения `busy_auto_answer`/`default`), `setHandsfree`
   с/без `CompanionLinkState.LINKED` (откат маршрута), `setHandsfree` без `activeCall` →
   `AppResult.Error`, `cancelScheduledCall` несуществующего → `Error`, ошибки `confirmCall`.
2. **Sentinels/offline-тексты:** `prepareCall` в `PLUGIN` → `Error("Режим «Плагин» не
   подключён")`; без SIP-аккаунта → `Error`; Air-Gap → исходящий SIP/расписание блокируется.
3. **CallScreeningService (инструментальный или Robolectric):** `onScreenCall` с
   `Call.Details`-фикстурой: пропуск/отклонение/тишина → корректный `CallResponse`; запись
   `ScreeningDecision`; blacklist/contacts-правила; отсутствие роли — `roleState` false, сервис
   не вызывается системой (ручной сценарий).
4. **Секретарь (mock-LLM/TTS/STT):** сценарий incoming courier → `greetingTemplate` первым
   сегментом, ≤ `maxDurationSec`, финализация: `summary`, стикеры (CALL_DRAFT/CONTACT/TASK)
   при `createStickers`, уведомление компаньону при `notifyCompanion`, `recorded` по
   настройке/согласию; запрет «выдавать себя за владельца» — тест промпта/сценария.
5. **Исходящий агент:** «столик на 20:00»: скрипт → подтверждение → диалог по репликам
   фикстуры (`restaurantTranscript`) → бронь подтверждена → `summary` + стикеры + Vault-заметка;
   barge-in: VAD останавливает TTS; тайм-аут ответа → фраза-заполнитель.
6. **Расписание:** `scheduleCall` валидация/повтор; `ScheduledCallWorker` (TestWorkerBuilder/
   WorkManagerTestInitHelper) — наступает время → звонок → статусы `done`/`missed`/`failed`/
   `blocked_air_gap`; точность и окно; повтор `repeatRule`.
7. **Уведомления/действия:** `PendingIntent` действия вызывают нужные методы шлюза (unit/
   Robolectric); каналы созданы; full-screen флаг только для calls.
8. **BLE/ESP32 руками (с разрешения владельца):** handsfree аудио (задержка ≤ 200 мс буфер),
   `CALL_STATE`/`UI_STATE` на экране, кнопки; в отчёте — что проверено на плате и что нет.
9. **Гейты:** `assembleDemoDebug`/`assembleProdDebug`, `testDemoDebugUnitTest`,
   `:core:database:connectedDebugAndroidTest` (при миграциях). Реальные звонки/SIP-регистрация
   в CI не выполняются; для ручной проверки владельцем — инструкция в `docs/10`.

## 14. Чеклист второго агента по телефонии

- [x] `AndroidTelephonyGateway`/`ProductionTelephonyRepository` (Room + SharedPreferences;
      SIP-секреты/`SafeStorage` — с движком Режима A) с семантикой `MockTelephonyGateway` и
      состоянием по §6.
- [x] `PotsyCallScreeningService` + `TelephonyRoleState` через `RoleManager`, правила
      скрининга (списки/«Занят»/календарь, UI `ScreeningListsCard`), `ScreeningDecision`,
      жизненный цикл SIM-звонка по CALL_STATE (`SimCallStateMachine`).
- [ ] `SipCallEngine` (Режим A) + `CallAgentDialog` + аудио-конвейер (SIP↔Opus, 16/24 кГц),
      `Recorded`/согласие, лимиты длительности.
- [ ] Секретарь: автоответ/сценарий/саммари/стикеры/Vault → уведомления на телефон и ESP32
      (`STICKER_ALERT`/`CALL_STATE`/`UI_STATE`) — контроллер/стикеры готовы, голосовой
      сценарий ждёт Режим A.
- [~] Handsfree ESP32 ↔ телефон/BT, деградация при потере связи, `setHandsfree`/маршруты
      (`AudioRouteController`/`setAudioRoute` готовы; реальное BLE-аудио — с Режимом A).
- [x] `ScheduledCallWorker` + WorkManager, `repeatRule`, статусы, `scheduled_calls`
      (миграция БД, docs/03 §5.4); AlarmManager/`blocked_air_gap` — не реализованы.
- [x] Assisted Dialer (суфлёр) для SIM-исходящих, честные ошибки/ограничения в UI
      (`ACTION_CALL`/`ACTION_DIAL`, `confirmCall` SIM/SIP).
- [x] Манифест/разрешения/роли/уведомления/каналы; онбординг разрешений и ролей.
- [~] Тесты §13 (unit-тесты правил/маппинга/расписания/секретаря/FSM/дедупа — есть; Robolectric
      для сервиса и WorkManager-тесты — нет); обновить `docs/03`, `docs/09`, `docs/10`;
      зафиксировать выбранный SIP-стек и Telecom-интеграцию (ADR/док — с Режимом A).
