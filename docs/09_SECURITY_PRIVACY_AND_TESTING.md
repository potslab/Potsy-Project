# 09 — Безопасность, приватность, Air-Gap и тест-план

Статус: спецификация для второго (backend) агента + обязательные правила тестирования. Реальные
классы/тесты, указанные как «реальный код», уже есть в репозитории (актуальный срез — `51ca321`
для Android: K1 `25fdd87` + K2/K3 `5f32897` + K4 `92b14d1`/`74b509a` + E1 `cab3c1a`/`402d72d` +
E2 `51ca321`; `572d30e`/`878ca24` + `4a9112d` для прошивки); помеченное **(план)** — цель для
реализации.
Смежные документы: [01](01_ARCHITECTURE.md) (слои/DI), [03](03_DATABASE_AND_MIGRATIONS.md)
(SQLCipher/бэкапы/миграции), [04](04_AI_PROVIDERS_AND_MODELS.md) (секреты/провайдеры/Air-Gap
маршрутизация), [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) (Vault/аудио/права), [06](06_AGENT_TOOLS_AND_MCP.md)
(права инструментов/MCP), [07](07_TELEPHONY_SPEC.md) (права/роли телефонии, согласие),
[08](08_ESP32_S3_BLE_SPEC.md) (BLE-безопасность). Правила — `AGENTS.md` §6–§9 и
`docs/USER_ADDENDUM.md`.

**Жёсткое правило владельца:** в задачах разработки и тестирования **никогда не выполнять
реальных генераций** через провайдерские API (платные и бесплатные одинаково). Все проверки —
на моках, фикстурах, MockWebServer, локальных файлах; ручную проверку с реальными провайдерами
и платами выполняет владелец.

## 1. Модель угроз

### 1.1. Активы

1. Аудиозаписи, транскрипты, саммари разговоров/встреч; содержимое Vault (заметки, граф).
2. Секреты: API-ключи провайдеров, SIP-аккаунт, HF-токен, Bearer-токен локального MCP-сервера,
   заголовки MCP-серверов.
3. Локальные ИИ-модели (`.litertlm`, GigaAM, Piper) — целостность (SHA-256) и подлинность.
4. Конфига пользователя: история чата/трейсы инструментов, стикеры, обещания, календарь/
   контакты/журнал звонков (если доступны), настройки прав/маршрутизации.
5. Сам девайс/компаньон: BLE-связь, параметры pairing/bond, OTA-канал прошивки.

### 1.2. Нарушители и сценарии

| Нарушитель / сценарий | Пример | Меры |
|---|---|---|
| Посторонний с физическим доступом к разблокированному устройству | листает Vault/историю, меняет права инструментов | Lockscreen ОС; подтверждения для меняющих действий; SQLCipher (план) для БД; шифрование секретов в Keystore; явное отражение Air-Gap/профиля в UI |
| Утечка секрета через экспорт/бэкап/лог | API-ключ в `settings_backup`, в `HttpLoggingInterceptor`, в `config.json` | `ConfigExporter` без `apiKey` (`ExportedProvider`), `SecretRedactor`/`SecretPatterns`, `allowBackup=false` в манифесте, запрет логирования заголовков/тел, редакция ошибок |
| MITM/подмена сети | провайдер/прокси подменяет ответ/скачиваемую модель | TLS only для внешних HTTPS; запрет cleartext для внешних (только loopback/LAN по явному выбору); SHA-256 для всех загружаемых моделей; `network_log` |
| Вредоносный/взломанный MCP-сервер или веб-страница | prompt injection в `outputJson` → попытка вызвать инструмент/украсть данные | результаты инструментов — данные, не инструкции; права/подтверждения; MCP по умолчанию `ASK`; лимиты; TLS; токены в `SafeStorage` |
| Злоупотребление правами инструментов | агент без спроса звонит/создаёт события/пишет заметки | матрица `PermissionLevel` (docs/06 §3); инвариант «звонки всегда `ASK`»; журнал трейсов; настройка категорий пользователем |
| Утечка при облачных вызовах | отправка транскрипта/аудио в облако без ведома пользователя | Air-Gap; профиль маршрутизации; явный выбор облачного провайдера; `network_log` с host/path/purpose; предупреждение в UI; по умолчанию локальные движки |
| Подслушивание/подмена BLE | чтение чата/аудио, инъекция команд компаньону | LE Secure Connections only, passkey entry, bond в NVS, шифрование GATT, отказ незашифрованным, отсутствие audio без bond (docs/08; уже в прошивке) |
| Вредоносное приложение на устройстве | доступ к `filesDir`/`potsy.db` через root/бэкапы, чтение уведомлений | внутреннее хранилище (не shared), `allowBackup=false`, SQLCipher (план), не класть ПДн в уведомления/клипборд без нужды, явные `exported=false` у сервисов/ресиверов |
| Фишинг/социотехника через голосового агента | агент выдаёт себя за владельца, раскрывает контакты/заметки звонящему | правила промпта (docs/07 §8): раскрытие ИИ, запрет имитации владельца; секретарь не сообщает лишнее; лимиты `maxDurationSec`; уведомление владельца |
| Случайное удаление/порча данных | внешнее изменение Vault, миграция БД | конфликтные копии (docs/05 §6), `MigrationTestHelper` + экспорт схемы, бэкапы (docs/03 §7), WAL/транзакции |
| Загрузка вредоносной модели | подменённый файл `.litertlm`/`onnx` | SHA-256 из каталога/релиза, `.part` + проверка, отказ устанавливать при mismatch, SAF-импорт — только по явному действию пользователя |

### 1.3. Принципы

- **Local-first по умолчанию:** транскрипты, эмбеддинги, Vault, настройки — локально; сеть
  только по явному выбору (облачные провайдеры, веб-поиск, MCP, загрузка моделей) или по
  разрешённому профилю маршрутизации.
- **Наименьшие привилегии:** каждое разрешение Android запрашивается в контексте действия;
  `exported=false` везде, где не требуется система; инструменты — по правам категорий.
- **Подтверждение меняющих/внешних действий:** звонки, создание событий/задач/контактов,
  запись/отправка на компаньон и т.п. (AGENTS.md §7).
- **Прозрачность:** Air-Gap и профиль маршрутизации видны в UI всегда; сетевой журнал;
  индикатор записи; раскрытие ИИ в звонках.
- **Ноль секретов в БД/логах/экспорте/отчётах.**

## 2. Air-Gap и сетевая политика (план, контракт)

Состояние: `PrivacySettings.airGap` (`model/Privacy.kt`), `AirGapState { OFF, ON }`,
`RoutingProfile.AIR_GAP` (`model/Ai.kt`), `PrivacySettings.localMcpServerEnabled/localMcpPort`.
Инвариант: **`airGap == true` ИЛИ `profile == AIR_GAP` ⇒ ни один исходящий сетевой запрос за
пределы loopback/локальной сети не выполняется**, включая загрузку моделей, облачные LLM/
STT/TTS/эмбеддинги, внешние MCP, веб-поиск, SIP/расписание звонков, HF-каталог, OTA.
Исключения — только loopback (`127.0.0.1`, `localhost`, `::1`) и, при явном включении
пользователем, локальная LAN-модель (LM Studio `http://192.168.x.x:1234/v1`) — если политика
разрешает LAN; **зафиксируйте решение**: рекомендуется Air-Gap = «никаких внешних сетей»;
LAN-адреса (RFC1918) считаются внешними, пока пользователь явно не пометил провайдера как
«локальный LAN» (поле/настройка). Для MVP: loopback — можно; LAN/интернет — блок.

Реализация (E1 — `:core:engine-openai`; интерфейсы `NetworkPolicy`, `NetworkLogSink`,
data class `NetworkCallRecord` — в `:core:contracts`):
- `NetworkGate` (OkHttp-клиенты вызывают `ensureAllowed` до `newCall`; интерфейс
  `NetworkPolicy.isAirGapEnabled()` учитывает `airGap == true` ИЛИ `routingProfile == AIR_GAP`):
  проверяет хост; loopback (`127.0.0.0/8`, `localhost`, `::1`) разрешён; LAN (RFC1918) и
  интернет блокируются, пока пользователь явно не разрешит LAN-хост (`lanAllowedFor`).
  Автоматические HTTP-редиректы в OkHttp-клиенте отключены (`followRedirects=false`,
  `followSslRedirects=false`); 3xx обрабатываются вручную: каждый хоп повторно проходит
  `ensureAllowed` (при запрете — блок и ноль запросов на целевой хост) и пишется в журнал;
  кросс-origin хоп не пересылает `Authorization` и кастомные заголовки, лимит — 5 редиректов.
  При запрете — ноль HTTP-запросов, запись `NetworkCallRecord(..., status = null,
  latencyMs = 0, blocked = true, purpose = "<операция>")` и `BlockedByAirGapException`
  → адаптеры транслируют в `LlmStreamEvent.Error`/`SttEvent.Error`/
  `ProviderTestResult(ok=false, message="Air-Gap: запрос заблокирован (<host>)")`/
  исключение потока TTS.
- **Все** HTTP-клиенты приложения должны создаваться через фабрику с этим шлюзом (сейчас —
  `OpenAiCompatibleClient`; будущие HF-загрузчик, MCP-клиент, веб-поиск, SIP-индикатор сети —
  через `NetworkGate`). Локальный MCP-сервер (loopback) и `sherpa-onnx`/LiteRT — не сетевые.
- Сетевой журнал: `network_log` (`NetworkLogEntity`, DAO `observeRecent(limit=100)`),
  поля `id, timestamp, host, method, path, provider, bytesOut, bytesIn, blockedByAirGap,
  purpose` (docs/03 §3.6; фикстура `SystemFixtures.networkLog` — 4 записи, включая
  заблокированную `nl_3`). Писать **после** ответа/блокировки/сбоя; хосты/пути без
  query-секретов (редакция `SecretRedactor` + отрезание query/fragment); `status` и
  `latencyMs` есть в `NetworkCallRecord`, в Room-схему не добавляются (версия БД не меняется).
  Реализация — `RoomNetworkLogSink` (Room `network_log` DAO). Лимит ~1000 записей (ротация) —
  в E2.
- `SettingsRepository.setAirGap(enabled)` / `updatePrivacy(...)`: при включении — отменить
  активные облачные потоки (закрыть SSE/стримы), запретить новые; UI: индикатор/баннер
  «Air-Gap: только локально», `SystemFixtures.routingPolicy` для демо.
- Проверка доступа: `PrivacySettings.airGap` в `MockLlmProvider.testConnection` уже даёт
  `ProviderTestResult(ok=false, message="Air-Gap: облачный провайдер недоступен")` — сохранить
  семантику в production-обёртке `RoutingLlmProvider`/адаптерах.
- Разрешение загрузки моделей: в Air-Gap `ModelCatalogRepository.download*` → `Failed(modelId,
  "Air-Gap: загрузка моделей отключена")`; каталоги — из локального списка/установленных.
- Тесты: с `airGap=true` ни один адаптер не делает сетевой вызов (MockWebServer `requestCount
  == 0`), в `network_log` — `blockedByAirGap=true`; loopback MCP работает; при `airGap=false`
  — работают.

## 3. Секреты и криптография (реальный код + план)

Реальные классы (`android/core/security`):
- `CryptoManager` — интерфейс: `isAvailable()`, `encrypt(plaintext): String`,
  `decrypt(ciphertext): String`, `encryptBytes(byte[])/decryptBytes(byte[])`.
- `KeystoreCryptoManager(keyAlias = "potsy_secret_storage_key")` — AES-256-GCM через
  Android Keystore: `KeyGenParameterSpec` (`AES`, `GCM`, `NoPadding`, 256 бит,
  `setRandomizedEncryptionRequired(true)`), ключ не покидает TEE/StrongBox; формат
  `encrypt` — Base64(NO_WRAP) от `12-байт IV || ciphertext+tag` (128-бит tag); `decrypt`
  требует длину > 12. TEE/StrongBox недоступность — `isAvailable()` через `runCatching`.
- `SafeStorage` — `observe(key): Flow<String?>`, `get(key)`, `put(key, value)`, `remove(key)`;
  `DataStoreSafeStorage(context, crypto)` — DataStore preferences `potsy_secure`, значения
  шифруются `crypto.encrypt` перед записью и расшифровываются при чтении (`decryptOrNull` —
  повреждённое значение → `null`, не падать).
- `SecretRedactor(extraPatterns)` — `redact(text)`, `redactMap(values)`,
  `redactProvider(OpenAiProvider)` (копия с `apiKey=""` и отредактированными заголовками);
  `SecretRedactor.Default`; шаблоны — `core/common/.../common/SecretPatterns.kt` (`REPLACEMENT =
  "[REDACTED]"`, `redact`, `redactMap`); покрыто `SecurityTest` (2 теста: редакция
  key/header/query/custom-паттерна и экспорт конфига без `apiKey`).
- `ConfigExporter` — `export(providers, routingPolicy, privacy, exportedAt): String` (DTO
  `ExportedProvider` без поля `apiKey`, `baseUrl` и итоговый JSON прогоняются через
  `redactor.redact`), `parse(text): ExportedConfig` (JSON `prettyPrint`, `encodeDefaults`,
  `explicitNulls=false`), `EXPORT_VERSION = 1`. Импорт создаёт провайдеров с пустым `apiKey`;
  значения `[REDACTED]` в `headers` не сохранять как секреты (пользователь вводит заново).

Ключи `SafeStorage` (соглашение, использовать единообразно):
| Ключ | Что хранит |
|---|---|
| `llm.<providerId>.apiKey`, `embeddings.<providerId>.apiKey`, `stt.<providerId>.apiKey`, `tts.<providerId>.apiKey` (или общий `provider.<id>.apiKey` — выбрать одно и зафиксировать) | API-ключи OpenAI-compatible провайдеров; `LlmProviderConfig.apiKey`/`OpenAiProvider.apiKey` — только переходный контейнер из UI, в БД (`model_configs` — без ключей) и логи не пишется |
| `hf.token` | Hugging Face токен (опционально) |
| `mcp.<serverId>.<headerName>` | секретные заголовки MCP-серверов (Authorization и т.п.) |
| `mcp.local.token` | Bearer-токен локального MCP-сервера (генерируется, ротация) |
| `sip.<accountId>` (JSON) | SIP-аккаунт (логин/пароль/домен/прокси) для Режима A |
| `db.passphrase` / ключ SQLCipher | см. §4.1 (план; с учётом требований к хранению passphrase на Android) |

Правила:
1. Секреты — только в `SafeStorage` (шифрование Keystore) или системном хранилище; **никогда**
   в `model_configs`, `mcp_servers.headersJson` (там — имена/плейсхолдеры), `network_log`,
   `mcp_servers.toolsJson`, файлах Vault, аналитике, экспорте конфига, git.
2. Логи: `AppLogger` не логирует значения секретов; сообщения об ошибках сети/парсинга
   прогоняются `SecretRedactor.redact(...)`; отключить `HttpLoggingInterceptor` в release
   (или `Level.BASIC` без заголовков/тел; тела — только в debug и после редакции).
3. UI: поля ключей — `PasswordVisualTransformation`, без копирования в буфер по умолчанию,
   без отображения полного значения; маска `sk-…XXXX`.
4. Ротация: смена ключа — просто перезапись записи в `SafeStorage`; при удалении провайдера —
   `remove` ключа.
5. Проверка: `git grep` на паттерны ключей в репозитории (как в ревью 25fdd87: «no secret
   patterns»); unit-тесты `SecurityTest` + новые тесты на редакцию логов/экспорта.

## 4. Данные на устройстве

### 4.1. База данных (SQLCipher — план)

- Сейчас: Room + `BundledSQLiteDriver` (`androidx.sqlite:sqlite-bundled`), БД
  `potsy.db` (`PotsyDatabase`, версия 2 — docs/03), `allowBackup="false"` в манифесте;
  FTS5 создаётся `Fts5Callback` (включая на устройстве — проверено на `potsy_test` API 34, 5/5
  инструментальных тестов).
- Цель (v1, docs/00 §6): SQLCipher (например `net.zetetic:sqlcipher-android` + `androidx.sqlite:
  sqlite`; поддержка FTS5 в сборке SQLCipher и `BundledSQLiteDriver`-совместимость — проверить
  в tech-исследовании; альтернатива — `SupportOpenHelperFactory` с `room-runtime`).
  Требования: passphrase генерируется случайно (256 бит) и хранится в Keystore-обёртке/
  `SafeStorage` (или через Keystore-ключ шифровать ключ БД); миграция существующей открытой БД
  на шифрованную (пересоздание/`sqlcipher_export` или бэкап→новая БД→удаление старой, в
  транзакции с проверкой целостности), `MigrationTestHelper` не ломается (тесты миграций — на
  зашифрованной БД тоже), `wal`/FTS5 работают. До внедрения — не писать ПДн в логи/экспорт,
  полагаться на песочницу приложения и шифрование диска ОС (FBE).
- `PrivacySettings.encryptDatabase` (default `true`) — отражает настройку; при `false` —
  предупреждение в UI.

### 4.2. Аудио и модели

- Аудиофайлы: `files/audio/…` (внутреннее хранилище), Opus; автоудаление через
  `PrivacySettings.autoDeleteAudioDays` (30) — `AudioCleanupWorker` (план); удалять и
  `.part`-файлы загрузок.
- Модели: `files/models/{litert,gigaam,piper}/…`, целостность SHA-256 (§1.2), `ModelCatalogRepository.
  deleteModel` удаляет файлы и записи `model_configs`.
- Vault: SAF-папка пользователя (Obsidian) — данные вне песочницы, доступ по разрешению
  дерева URI; приложение не копирует Vault целиком в БД, кроме индекса/кэша (`vault_nodes`,
  `vault_edges`, `embeddings`). Не писать секреты в заметки; `Audio/` — только метаданные.

### 4.3. Экспорт, бэкап, шаринг

- Экспорт конфигурации — только `ConfigExporter` (без ключей); экспорт Vault/транскриптов —
  через SAF с явным действием пользователя; уведомлять, что транскрипты могут содержать ПДн.
- Бэкап БД (план, docs/03 §7): шифрованный архив (AES-GCM через `CryptoManager` или
  SQLCipher-файл) с паролем пользователя/ключом; восстановление — с проверкой целостности и
  миграциями; `adb backup`/`allowBackup` — запрещены.
- Локальный MCP-сервер: read-only инструменты (docs/06 §6), Bearer-токен, только loopback,
  выключен по умолчанию при сомнениях? — в `PrivacySettings.localMcpServerEnabled = true` по
  умолчанию в фикстуре, но реальный сервер слушает только `127.0.0.1` с токеном; в
  документации предупредить пользователя о рисках локального доступа.

## 5. Разрешения Android и доступ к функциям

Запрашивать в контексте действия (не «пачкой» при первом запуске), с объяснением зачем;
отказ обрабатывать мягко (фича недоступна, понятная плашка/инструкция в настройках).

| Разрешение | Зачем | Когда просить / примечание |
|---|---|---|
| `RECORD_AUDIO` | захват микрофона (заметки, PTT, звонки, «Мой голос») | при старте записи/PTT/звонка (runtime-диалог по действию пользователя: PTT на глобальной кнопке дока из любого пространства и «Записать» в Pulse; лаунчер один на приложение — `SpatialShell`; отказ → запись не стартует, пользовательский текст над доком/в Core; выдача после отменённого жеста → подсказка «удерживайте кнопку микрофона», запись не стартует сама); без него `AudioPipelineService` не стартует |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE` | длительный захват/связь с ESP32 | объявить в манифесте; `startForeground` с типом; старт только по действию пользователя |
| `POST_NOTIFICATIONS` (API 33+) | уведомления о записи/звонках/стикерах | при первом запуске сервиса/настройке; отказ не ломает запись (уведомление не видно — учитывать ограничения foreground) |
| `BLUETOOTH_SCAN`, `BLUETOOTH_CONNECT` (API 31+) | BLE-компаньон (GATT server/central, реклама/скан/соединение), `neverForLocation` для scan | при открытии Potsy Link/связывании; до API 31 — `BLUETOOTH`/`BLUETOOTH_ADMIN`/`ACCESS_FINE_LOCATION` |
| `CALENDAR` (`READ_CALENDAR`, `WRITE_CALENDAR`) | чтение слотов/создание событий (инструменты/стикеры) | при первом вызове calendar-инструмента/принятии `CALENDAR_EVENT` |
| `READ_CONTACTS`/`WRITE_CONTACTS` | поиск/создание контактов, имена в звонках | при `contacts_search`/принятии `CONTACT`/скрининге |
| `READ_CALL_LOG` (опц.) | журнал/имена в звонках | при открытии журнала; не обязателен |
| `ANSWER_PHONE_CALLS`, `CALL_PHONE` | поднять/отклонить/исходящий SIM-звонок (Режим B), `READ_PHONE_STATE` для состояния | при запросе роли/действии; при отсутствии — `ACTION_DIAL` с участием пользователя. В текущем манифесте объявлен только `CALL_PHONE`; `ANSWER_PHONE_CALLS` не используется (ответ/сброс SIM-звонка — в системном диалере, docs/07 §11) |
| `ROLE_CALL_SCREENING`, `ROLE_DIALER` (специальные доступы, не runtime) | `PotsyCallScreeningService`; dialer/суфлёр | онбординг Settings → Телефония, показывать `TelephonyRoleState` |
| `MANAGE_OWN_CALLS`, `FOREGROUND_SERVICE_PHONE_CALL` | self-managed `ConnectionService`/звонок в фоне (план, Режим A) | объявить в манифесте; проверить политику Play |
| `SCHEDULE_EXACT_ALARM` (опц., API 31+) / `USE_EXACT_ALARM` | точное время запланированного звонка | запрашивать только если реально нужен `AlarmManager`; иначе WorkManager (~15 мин) |
| `USE_FULL_SCREEN_INTENT` (опц.) | экран входящего звонка | проверить политику Play; иначе heads-up |
| `MODIFY_AUDIO_SETTINGS` | аудио-маршрут (BT/громкая связь) | при звонке/настройке аудио |
| `INTERNET`, `ACCESS_NETWORK_STATE` | сетевые провайдеры/модели/MCP (по политике) | обычные; блокируются Air-Gap-перехватчиком |
| `RECEIVE_BOOT_COMPLETED` (опц.) | перепланировать расписание после перезагрузки | если используется AlarmManager |

`exported=false` для всех BroadcastReceiver/Service, кроме `MainActivity` и
`PotsyCallScreeningService` (требует `BIND_SCREENING_SERVICE`) и системных intent-filter
(`ACTION_DIAL`-обработчик — только если объявляется). Разрешения на запись/чтение внешнего
хранилища не нужны (SAF). `allowBackup=false`, `usesCleartextTraffic=false` (или
network security config с исключением для loopback/LAN по выбору), `dataExtractionRules` —
исключить БД/файлы/Vault из авто-бэкапа.

## 6. Конфиденциальность по умолчанию (сводка)

- Источники данных: аудио/транскрипты/Vault/эмбеддинги — локально; синхронизация Vault — на
  стороне пользователя (Obsidian Sync/iCloud/Nextcloud), приложение не отправляет Vault в сеть.
- Облако — только при явном выборе облачного провайдера и разрешающем профиле; Air-Gap — полный
  запрет внешних запросов (включая загрузку моделей); маршрут виден в UI (`activeProfile()`).
- Телеметрия/аналитика: `PrivacySettings.shareDiagnostics = false` по умолчанию; в v1
  никакой аналитики/крашей в сеть без явного opt-in (не реализовывать отправку в v1).
- «Быстрый замок»/пауза записи: пользователь всегда видит, идёт ли запись/захват
  (уведомление foreground, `AudioPipelineState.running/source`, индикатор на ESP32 `UI_STATE`).
- Удаление данных: «Удалить все данные» (план: очистка БД/`files/audio`/моделей/Vault-индекса и
  `SafeStorage`), автоудаление аудио по `autoDeleteAudioDays`, удаление заметок/записей/стикеров.
- Дети/чувствительные ПДн: приложение не предназначено для скрытой записи; уведомлять
  собеседников (docs/07 §8).

## 7. Тест-план

### 7.1. Текущее состояние (факт на диске, коммит `51ca321`)

- Unit-тесты: **276** `@Test` в 16 модулях (`git grep -c @Test` на HEAD; XML-результаты
  `testDemoDebugUnitTest`: 276 tests / 0 fail / 0 err / 0 skip): `:core:engine-openai` 62,
  `:feature:telephony` 47, `:core:mock` 42, `:core:designsystem` 42, `:core:prod-support` 18,
  `:core:model` 12, `:core:database` 10 (`DatabaseTest` 7 + `JdbcFts5Test` 3), `:core:common` 6,
  `:core:security` 2 (`SecurityTest`), feature-модули: `ai-hub` 5, `companion` 4, `core-agent` 8,
  `pulse` 5, `settings` 4, `stickers` 4, `vault` 5. (На `74b509a` было 258; E2 добавил 18.)
- Инструментальные (`:core:database:connectedDebugAndroidTest`, AVD `pots_test` API 34): **5/5**
  — `FtsIndexInstrumentedTest` (3: FTS5 на устройстве, маппинг колонок, поиск vault/transcripts),
  `Migration1To2Test` (2: `MigrationTestHelper` 1→2 — FTS5 и `scheduled_calls`, схема валидируется
  через Room `runMigrationsAndValidate`; D-1 закрыт в R2 — DDL `pinned` и индекс удалены из
  `MIGRATION_1_2`, `schemas/.../2.json` без `pinned`).
- Сборки на `51ca321` (артефакты в `android/app/build/outputs/apk/`): `assembleDemoDebug`
  (`demo/debug/app-demo-debug.apk`, 20 252 585 Б) и `assembleProdDebug`
  (`prod/debug/app-prod-debug.apk`, 20 966 482 Б); `./gradlew --offline assembleProdDebug
  testDemoDebugUnitTest` — `BUILD SUCCESSFUL` (задачи up-to-date после сборки E2).
- Прошивка (проверено на хосте 2026-12-22): host-тесты — `ctest` **7/7** (`hg_potsy_tests` 27/27,
  `hg_core_tests` 836, `hg_copots_tests` 68), `pio run -e xiaozhi-cube-154`/`-e zhengchen-154`
  SUCCESS (юнит-бины 941 744 / 945 344 Б); merged-образы в `release/firmware/` (1 072 816 /
  1 076 416 Б), `SHA256SUMS.firmware` проверяется `sha256sum -c` (OK).
- Манифест `:app` на `51ca321`: `INTERNET` + `usesCleartextTraffic="true"` (обосновано в
  комментарии: локальные OpenAI-compatible серверы; внешний `http://` отклоняется в `ProdAiStore`);
  `allowBackup="false"` сохранён.

### 7.2. Команды гейтов (обязательно прогонять перед сдачей задачи)

```bash
# Android (JDK 17, Android SDK в android/local.properties)
cd /home/al/code/potsy/android
./gradlew assembleDemoDebug
./gradlew assembleProdDebug
./gradlew testDemoDebugUnitTest
# инструментальные (нужен запущенный AVD/устройство; AVD pots_test API 34)
./gradlew :core:database:connectedDebugAndroidTest
# при новых androidTest в других модулях:
./gradlew connectedDemoDebugAndroidTest   # или :модуль:connectedDebugAndroidTest

# Прошивка: host-ядро и обе сборки (без прошивания плат!)
cd /home/al/code/potsy/firmware/sdk/firmware
cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Release
cmake --build build/host -j8
ctest --test-dir build/host --output-on-failure
./build/host/hg_core_tests
cd esp32
pio run -e xiaozhi-cube-154
pio run -e zhengchen-154
```
Успех: `BUILD SUCCESSFUL`, APK существует по пути выше; `ctest` 100%; обе сборки `SUCCESS`
(в отчёте — RAM/Flash и путь `firmware.bin`). Прошивка плат без разрешения владельца
**запрещена** (AGENTS.md §9).

### 7.3. Новые тесты, которые обязан добавить второй агент

**Unit / Robolectric (JVM, без сети):**
- Адаптеры OpenAI-compatible на MockWebServer: SSE (текст/tool call/обрыв/таймаут/401/429/500),
  `/models`, `/embeddings`, multipart `/audio/transcriptions`, бинарный `/audio/speech`,
  редакция ошибок; отмена flow закрывает запрос.
- Air-Gap: `airGap=true` → `MockWebServer.requestCount == 0`, `network_log.blockedByAirGap`;
  loopback MCP разрешён; `RoutingLlmProvider` fallback по политике/`allowCloudFallback`.
- Загрузка моделей: Range/206/докачка, SHA-256 mismatch → `Failed` + удаление файла, пауза/
  resume, удаление, недостаток места; SAF-импорт (Robolectric или фейковый ContentResolver).
- БД/RAG: миграция при новых таблицах (`MigrationTestHelper`), агрегация
  `RecordingDao.observeTotals()` на нескольких записях, FTS-синхронизация при удалении/пере-
  индексации, `RagEngine` (RRF: документ только в BM25/только в vector/в обоих; `K=60`;
  смена модели → переиндексация), Vault frontmatter/ссылки/конфликтные копии (с фейковым SAF).
- Оркестратор: ReAct-цикл, `ASK`/`OFF`/`AUTO_READ`/`AUTO`, подтверждения, `CallPreview`,
  `StickerProposal`, лимиты шагов/таймаут, отмена, ошибки LLM.
- Секреты: `KeystoreCryptoManager` (инструментально/Robolectric с эмуляцией не всегда доступен —
  как минимум: round-trip шифрования через `CryptoManager`-фейк/реальный Keystore в
  инструментальном тесте), `SafeStorage` (put/get/remove/observe, повреждённое значение → null),
  `SecretRedactor`/`ConfigExporter` расширенно (MCP/SIP-ключи, логи).
- Телефония (фейковый SIP-транспорт): state machine §6 docs/07, `CallScreeningService`
  `onScreenCall` (Robolectric), секретарь, расписание (`WorkManagerTestInitHelper`).
- MCP: клиент на MockWebServer (initialize/сессия/tools/list/tools/call/SSE), локальный сервер
  (loopback, токен 401, лимиты).
- Контракт-чек: `SystemFixtures.toolDefinitions`/`defaultPermissions` совпадают с таблицей в
  docs/06.

**UI / Compose (androidTest, AVD `pots_test`):**
- Смоук каждой из 5 пространств (`SpatialShell`/`PotsySpace`: PULSE, CORE, STICKERS, VAULT,
  LINK): нет пустых экранов; контент из фикстур (demo-flavor, `MockContractsModule`).
- Ключевые сценарии: запись (старт/стоп, событие в ленте), поиск по Vault, принятие стикера,
  чат с агентом (дельты/трейсы/артефакт/подтверждение звонка), AI Hub (каталог/загрузка
  прогресс), настройки (Air-Gap тумблер, права категорий, MCP CRUD).
- Тесты меток/доступности: `contentDescription` у иконок, размеры касания ≥ 48dp, контраст
  токенов (docs/02); `testTag` для элементов, чтобы тесты не зависели от текста.
- Скриншоты — как артефакты ревью (через `emulator`/`adb exec-out screencap` или Compose
  capture; прикладывать к отчёту, если меняется UI).

**FPS аватара (цель 60–120 FPS, docs/02 §3):**
- Инструментальный/макро-замер: развернуть PULSE (полный `PotsyParticleAvatar`, `particleCount`
  по `ParticleBudget.auto()`), собрать кадры через `FrameMetrics`/`JankStats` (или
  `Macrobenchmark` `FrameTimingMetric`) на `pots_test`/эталоне: p50/p90/p99 frame time,
  jank count, за 10 с в каждом из 7 состояний (`IDLE, LISTENING, THINKING, SPEAKING, AMBIENT_REC,
  CALL_ACTIVE, ERROR`). Критерий приёмки: p90 ≤ 16.7 мс (60 FPS) на целевом эмуляторе/устройстве
  среднего класса для Medium-бюджета; деградация `ParticleBudget` при PowerSave/<20% заряда
  (проверить, что частиц меньше; Reduced Motion — статичный кадр); старт нового состояния
  аватара ≤ 1 кадра растрового обновления (плавность — визуальная проверка скриншотами/видео).
  Результаты — числами в отчёте (устройство/AVD, API, p50/p90/p99, fps).
- Если UI-экран ещё не реализован на момент вашей задачи — заведите замер как инструментальный
  тест на компонент аватара (Compose test rule + `withFrameNanos` счётчик кадров) или
  зафиксируйте, что замер блокируется UI-задачей (и сообщите в отчёте).

**BLE host/integration (инструментальные с фейковым BLE или реальной платой — только с
разрешения владельца):**
- `CompanionBleClient` (GATT server): реклама с сервис UUID `7f3a1c20-…-5e01`/именем `Potsy`,
  MTU 247, 7 характеристик (6 с CCCD), фрейминг `BleFrameCodec` (`[len u16le]` для JSON),
  MAX_PAYLOAD/чанкование, PTT_STATE, `AUDIO_UPLINK`/`AUDIO_DOWNLINK` (Opus 60 мс/16 кГц uplink,
  24 кГц downlink), `UI_STATE`/`CHAT_STREAM`/`STICKER_ALERT`/`CALL_STATE`/`OTA_CTRL`; pairing
  SC passkey (DISPLAY_ONLY/PASSKEY_ENTRY), отказ NUMCMP/OOB; переподключение с backoff 4–60 с;
  bond требуется для аудио/команд.
- Host-тесты прошивки (`ctest`, `hg_potsy_tests`) покрывают протокол/жесты/экраны/парсинг
  кадров — при изменениях прошивки прогонять обязательно; на железе (прошивка, дисплей/кнопки/
  звук, реальный BLE с телефоном) — только с разрешения владельца, результаты отдельно
  помечать `not_verified_on_hardware`.
- `CameraX`/`Location` и т.п. не используются — не запрашивать.

**Миграции БД:**
- Каждое изменение схемы: экспорт JSON (`Room` `exportSchema = true`, `schemas/`), новая
  `Migration` в `PotsyMigrations.kt`, тест `MigrationTestHelper` (`<N>To<N+1>Test`, в
  `androidTest` с assets-схемами), прогон на реальной БД с данными (фикстура) и `FTS5`
  (пересоздание/миграция экспортированных таблиц — docs/03 §4–§5). `MIGRATION_1_2` уже есть и
  покрыта `Migration1To2Test`; не переписывать существующие миграции, только добавлять новые.

### 7.4. Ручные проверки (выполняет владелец или агент с разрешения)

- Реальные генерации провайдеров, реальные звонки/SIP, загрузка больших моделей HF, прошивка
  плат и BLE на железе — **не в CI/не агентом** (запрет платных вызовов и AGENTS.md §9);
  инструкция — в `docs/10`.
- Перед релизом: чистая установка demo/prod, онбординг разрешений/ролей, Air-Gap тумблер
  (сеть реально не идёт — проверить по `network_log`/пикету), экспорт конфига без ключей,
  восстановление бэкапа.

## 8. Чеклист второго агента по безопасности и тестам

- [ ] `NetworkGate` + `network_log` + Air-Gap/профиль во всех клиентах; тесты §7.3.
- [ ] Все секреты — через `SafeStorage` (новые ключи — по таблице §3); `SecretRedactor` на
      ошибках/логах; `HttpLoggingInterceptor` выключен/редактирован.
- [ ] `ConfigExporter` round-trip + импорт без ключей; MCP/SIP-секреты не попадают в БД/экспорт.
- [ ] `ModelDownloader`: Range + SHA-256 + `.part`, `Failed` без установки, удаление; SAF-импорт.
- [ ] SQLCipher (v1) + миграция + тесты; `allowBackup=false`/`dataExtractionRules`; аудит
      манифеста (`exported`, permissions) по §5.
- [ ] Тесты §7.3 добавлены и зелёные; отчёт с числами (кол-во тестов, вывод гейтов, FPS-замер,
      что не проверено и почему); обновлены `docs/03`, `docs/10` при изменениях схемы/бэклога.
