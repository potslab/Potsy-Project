# 05 — Аудио-пайплайн, Vault, гибридный RAG, промпты и стикеры

Статус: спецификация для второго (backend) агента. Контракты и модели — реальный код
(`android/core/contracts/.../VaultContracts.kt`, `android/core/model/.../Recording.kt`,
`Vault.kt`, `Sticker.kt`, `Digest.kt`); mock-реализации —
`core/mock/.../vault/MockVaultServices.kt`, `MockVaultRepository.kt`,
`core/mock/.../fixtures/VaultFixtures.kt`. Всё, что относится к production-реализации,
помечено **(план)**; на `51ca321` в `prod`-flavor `VaultRepository`/`RagEngine` — безопасные
заглушки из `:core:prod-support` (`ProdVaultRepository` — демо-заметки в памяти,
`ProdRagEngine` — пустой индекс/поиск; без `NotImplementedError`). Аудио-пайплайн prod
реализован в E4: `DefaultAudioPipelineService` (`AudioRecord` 16 кГц PCM16 mono → energy-VAD,
RMS/FFT-уровни ≤ 30 Гц, WAV `files/audio/`, `CaptureEvent.Started→Level*→Segment*→VaultSaved→Stopped`),
`PotsyAudioService` (foreground `microphone|connectedDevice` с уведомлением «Стоп»),
`ProdCaptureSessionStore` (Room `recording_sessions`/`transcript_segments` + `Transcripts/…`),
`ProdCaptureTranscriber`/`DefaultVoicePttController` (`SttProvider` → `AgentOrchestrator` →
`TtsProvider` → `AudioTrack`, PTT `LISTENING→THINKING→SPEAKING` в Core), `SessionSummaryGenerator`
(авто-саммари и стикеры §8.1–8.2, недоступность модели → «не расшифровано»).
`RECORD_AUDIO` запрашивается в runtime по действию пользователя: удержание PTT (кнопка дока
глобальна, поэтому лаунчер `RequestPermission()` один на приложение — в `SpatialShell`,
результат → `CoreAgentViewModel.onMicPermissionResult`; системный диалог отменяет жест
удержания, поэтому по выдаче права запись не стартует сама — показывается подсказка
«удерживайте кнопку микрофона» над доком, а старт происходит при следующем удержании) и кнопка
«Записать»/«Стоп» в Pulse (`PulseViewModel.onToggleCapture` →
`AudioPipelineService.startCapture(PHONE)`/`stopCapture`, лаунчер в `SpatialShell`); при отказе
запись не стартует и показывается пользовательский текст (`MicPermissionGate`, в prod —
`AndroidMicPermissionGate`, в demo — `MockMicPermissionGate`). Ограничения E4:
WAV вместо Opus, захват только с микрофона телефона (`BT`/`ESP32`-маршруты — проводки на будущее),
локальные GigaAM/Piper не подключены (голос требует облачных STT/TTS в AI Hub),
арбитража единственного владельца микрофона между PTT и захватом сессии пока нет
(PTT и ambient-запись не запускаются одновременно на устройстве).
Смежные документы: [03](03_DATABASE_AND_MIGRATIONS.md) (таблицы, FTS5,
эмбеддинги), [04](04_AI_PROVIDERS_AND_MODELS.md) (GigaAM/Piper/LLM), [06](06_AGENT_TOOLS_AND_MCP.md)
(инструменты агента), [07](07_TELEPHONY_SPEC.md) (звонки), [08](08_ESP32_S3_BLE_SPEC.md)
(аудио по BLE: Opus 16 кГц, 60 мс, 960 сэмплов), [09](09_SECURITY_PRIVACY_AND_TESTING.md)
(Air-Gap, секреты, бэкапы).

## 1. Контракт `AudioPipelineService`

```kotlin
interface AudioPipelineService {                    // core/contracts/.../VaultContracts.kt
    val state: StateFlow<AudioPipelineState>
    val recentLevels: StateFlow<AudioLevel>
    val events: Flow<CaptureEvent>
    fun startCapture(source: RecordingSource)       // PHONE | BT | ESP32
    fun stopCapture()
}
```

Модели (`core/model/.../Recording.kt`, `Ui.kt`):

- `AudioPipelineState(running, source: RecordingSource?, sessionId: String?, elapsedMs: Long,
  vadActive: Boolean, chunksCaptured: Int, route: AudioRoute)`.
- `AudioLevel(rms, low, mid, high)` — нормированные 0..1, обновление ≤ 30 Гц; публикуется в
  `AudioLevelBus` (`core/common/.../AudioLevelBus.kt`, `audioLevel: StateFlow<AudioLevel>`,
  `publish`, `simulate(scope, state, listener, intervalMs=33)`, `syntheticLevel(...)`).
- `CaptureEvent`: `Started(sessionId, source)`, `Level(level)`, `Segment(segment:
  TranscriptSegment)`, `VaultSaved(path)`, `Stopped(sessionId, durationMs)`, `Error(message)`.
- `RecordingSource`: `PHONE`, `BT`, `ESP32`; `AudioRoute`: `PHONE_MIC`, `PHONE_SPEAKER`,
  `BT_HEADSET`, `ESP32_HANDSFREE`; `SpeakerRole`: `USER`, `CONTACT`, `OTHER`;
  `SpeakerLabel(name, role)`; `RecordingSession(...)`; `TranscriptSegment(...)`;
  `MeetingSummary(title, summary, bullets, actionItems, generatedAt)`; `RecordingDetail`.

Mock `MockAudioPipelineService` (как эталон поведения): `startCapture` создаёт
`sessionId = "rec_live_<n>"`, маппит источник→маршрут (`PHONE→PHONE_MIC`, `BT→BT_HEADSET`,
`ESP32→ESP32_HANDSFREE`), 40 тиков по 50 мс публикуют `AudioLevelBus.syntheticLevel(...)`,
`CaptureEvent.Level`, на тиках 8 и 22 — два `CaptureEvent.Segment`, в конце —
`CaptureEvent.VaultSaved("Transcripts/live-<id>.md")` и `CaptureEvent.Stopped`. Реальный
сервис сохраняет ту же последовательность событий (плюс `Error`).

## 2. `ForegroundService` — захват аудио (план)

Класс-предложение: `PotsyAudioService : Service` (модуль `:core:audio` или
`:feature:...`-независимый engine-модуль), Hilt `@AndroidEntryPoint`, делегирует
`AudioPipelineService`. Имя класса не является контрактом — контракт `AudioPipelineService`.

### 2.1. Манифест и разрешения

- `android:foregroundServiceType="microphone|connectedDevice"` (Android 14+ требует явный
  тип; для захвата с микрофона — `microphone`, для работы с BLE-компаньоном/PTT —
  `connectedDevice`; при необходимости оба типа в одном объявлении).
- Разрешения: `RECORD_AUDIO` (runtime), `FOREGROUND_SERVICE`,
  `FOREGROUND_SERVICE_MICROPHONE`, `FOREGROUND_SERVICE_CONNECTED_DEVICE`,
  `BLUETOOTH_CONNECT`/`BLUETOOTH_SCAN` (API 31+), `POST_NOTIFICATIONS` (API 33+), для BT —
  `MODIFY_AUDIO_SETTINGS`. Точный разбор прав — [09](09_SECURITY_PRIVACY_AND_TESTING.md) §4.
- Ограничение Android 14+: `microphone`-тип нельзя стартовать из фона без while-in-use
  разрешения; старт — только из видимой Activity/по явному действию пользователя (кнопка
  REC/Ambient capture/PTT). `connectedDevice` — при активной связи с компаньоном.
- `startForeground(id, notification)` в течение 5 с после `startForegroundService`; канал
  уведомления «Запись/Агент» (низкая важность, постоянное уведомление с кнопкой «Стоп» и
  статусом VAD/сессии); `stopSelf()`/`stopForeground(STOP_FOREGROUND_REMOVE)` по
  `stopCapture`. В `onDestroy` — освободить `AudioRecord`/кодек/`WakeLock` (если использовался
  короткий partial wake lock — снимать).
- Старт захвата в UI: кнопка «Записать»/«Стоп» в Pulse; перед стартом запрашивается
  `RECORD_AUDIO` (`rememberLauncherForActivityResult(RequestPermission())` в `SpatialShell`),
  результат идёт в `PulseViewModel.onMicPermissionResult`; ошибки захвата (`CaptureEvent.Error`)
  показываются пользовательским текстом.

### 2.2. Маршруты и источники

| `RecordingSource` | Источник PCM | `AudioRoute` | Замечания |
|---|---|---|---|
| `PHONE` | `AudioRecord` (`MediaRecorder.AudioSource.VOICE_RECOGNITION` для фонового захвата; `VOICE_COMMUNICATION` для PTT/звонка) | `PHONE_MIC` / `PHONE_SPEAKER` | 16 кГц моно 16-bit LE; эхоподавление/AGC — по возможности системные (`AcousticEchoCanceler`/`NoiseSuppressor`, если доступны) |
| `BT` | `AudioRecord` с `BluetoothSco`/`AudioManager`-маршрутом (`startBluetoothSco`/`setCommunicationDevice` API 31+) | `BT_HEADSET` | тот же формат; при потере SCO — `CaptureEvent.Error` и остановка/переключение на `PHONE_MIC` |
| `ESP32` | `AUDIO_UPLINK` от GATT-сервера (`CompanionBleClient`, docs/08 §5): сырые Opus-пакеты 16 кГц/60 мс → декодировать в PCM 16 кГц | `ESP32_HANDSFREE` | PTT/звонок — приоритет над ambient; микрофон — один владелец в момент времени (docs/08 §5) |

Внутренний формат пайплайна: PCM 16 кГц, моно, 16-bit LE. Все преобразования (ресемплинг с
24/48 кГц, декод Opus) — до VAD/STT.

Примечание E4: один владелец микрофона в момент времени (PTT приоритетнее ambient-записи,
docs/08 §5) — в коде пока не арбитрируется: `DefaultVoicePttController` и
`DefaultAudioPipelineService` независимо открывают `AudioRecord`, поэтому на устройстве
нельзя одновременно держать захват сессии и PTT (закрыть в следующем шаге).

### 2.3. Opus ring buffer (план)

- Вход: PCM-фреймы 16 кГц (например 20 мс = 320 сэмплов) → VAD → буфер речи.
- Кодирование: Opus (libopus, CELT/VOICE), 16 кГц моно, кадр **60 мс = 960 сэмплов**
  (единый формат с BLE, docs/08 §5), битрейт 24–32 кбит/с VBR, complexity 5, `OPUS_APPLICATION_VOIP`,
  packet loss 10% (в прошивке: VBR 28 kbps, complexity 5, VOICE, 10% loss — согласовать
  параметры, чтобы декодер на обеих сторонах совпадал).
- **Кольцевой буфер** (in-memory, `ArrayDeque<ByteArray>`/фиксированный массив): храним
  последние N секунд Opus-пакетов (например 30 с для фонового ambient; для PTT достаточно
  длительности удержания + 2 с). При `startCapture` буфер очищается; при `stopCapture` —
  дожидаемся последнего пакета, закрываем Opus-энкодер (`OPUS_GET_FINAL_RANGE`/flush), затем
  пишем файл.
- Файлы: `files/audio/<sessionId>.opus` (путь хранить в `recording_sessions`/файловой
  метадатике — в v1 колонки `audioPath` нет; при необходимости добавить миграцией, docs/03
  §5.4, или использовать `vaultPath`-соседнюю папку `Audio/`). Opus-поток — Ogg/Opus-контейнер
  (проще для плеера) или сырые пакеты с индексом длительностей; для `transcribeFile` —
  читаемый контейнер.
- Ротация/лимиты: ограничение длительности сессии (например 2 ч) и размера файла; при
  переполнении — закрыть сессию и открыть новую (склейка по паузе, §3).
- Автоудаление: `AudioCleanupWorker` (план) удаляет аудио старше
  `PrivacySettings.autoDeleteAudioDays` (30) — транскрипты/заметки в Vault остаются.

### 2.4. Уровни для аватара и BLE

- Из PCM считается `AudioLevel`: `rms` (нормированный RMS), `low/mid/high` — энергия трёх
  FFT-полос (например 60–250 Гц, 250–2000 Гц, 2000–6000 Гц) после окна Ханна; нормировка
  0..1, сглаживание (EMA), публикация в `AudioLevelBus` не чаще 30 Гц (`withFrameNanos` у
  аватара, docs/02 §3.2).
- Для TTS-ответа (`SPEAKING`) уровни считаются из исходящего PCM TTS-потока (тот же
  анализатор), для `LISTENING` — из входного.
- На ESP32 — `UI_STATE.avatar` (idle/listening/thinking/speaking/ambient_rec/call_active/
  offline_error) через `CompanionBleClient.sendUiState(preview)`.

## 3. VAD и склейка сессий

- VAD: `VadSettings(threshold=0.5, minSpeechMs=250, silencePauseMs=800, mergeGapMs=400,
  sensitivity=0.5)` (фикстура: 0.52 / 250 / 800 / 400 / 0.6). Энергетический VAD (RMS/SNR с
  адаптивным шумом) или WebRTC/Silero VAD — если модель добавлена; порог и чувствительность
  из настроек. `AudioPipelineState.vadActive` отражает состояние VAD.
- Речь короче `minSpeechMs` отбрасывается как шум. Тишина ≥ `silencePauseMs` закрывает
  текущий сегмент и запускает распознавание (CTC/RNN-T). Пауза меньше `mergeGapMs` —
  сегменты склеиваются в один (тот же `TranscriptSegment` / склейка текста).
- **Склейка сессий:** если после `silencePauseMs` звук возобновился в пределах «окна
  продолжения» (например ≤ 2×`silencePauseMs` или ≤ 5 с — зафиксировать константой), это та же
  запись: новый сегмент добавляется в `RecordingSession`, `durationMs` растёт. Дольше — новая
  сессия (`CaptureEvent.Stopped` → `Started` с новым `sessionId`), запись в Vault отдельным
  файлом. Mock-эталон: сессия = один `startCapture..stopCapture`; события
  `Started → Level* → Segment* → VaultSaved → Stopped`.
- Каждому сегменту — `id` (`<sessionId>_seg_<n>`), `recordingId = sessionId`, `startMs/endMs`
  от начала сессии (монотонные, не пересекающиеся), `confidence` из STT.
- Сессия `PTT` (короткая, из кнопки/дока/ESP32): `Started` → запись → `Stopped`, затем
  `SttProvider.startStreaming`/`transcribeFile` → `AgentOrchestrator.send(text)`.

## 4. Диаризация по маршруту и «Мой голос»

Правила (совпадают с `docs/11` §4.1 и `USER_ADDENDUM`):

1. **Разделённые каналы** (звонок SIP, handsfree ESP32, запись с раздельными uplink/downlink):
   сторона пользователя (микрофон телефона/ESP32 uplink) → `SpeakerRole.USER`, имя — «Вы» или
   имя владельца из профиля; сторона собеседника/агента (downlink/SIP remote) → `CONTACT`
   (собеседник) или `OTHER` (агент/секретарь: «Агент», «Секретарь»). См.
   `SystemFixtures.restaurantTranscript`: `Агент`/`OTHER`, `Администратор`/`CONTACT`.
2. **Один канал** (ambient с телефона, BT-запись): speaker embedding (`sherpa-onnx`
   speaker-embedding/ECAPA модель, §04 п. 5.4) + онлайн-кластеризация (косинус, порог ~0.65–0.75)
   → `Спикер 1..N` с ролями `OTHER`/`CONTACT`/`USER`. Сравнение с эталоном «Мой голос»
   (записанный образец, `SttSettings.myVoiceSampleRecorded`) даёт `USER` при близости ≥ порога.
3. **Ручная правка:** `PulseRepository.renameSpeaker(recordingId, from, to)` →
   `TranscriptDao.renameSpeaker`, обновление `recording_sessions.speakersJson`, переиндексация
   FTS (`FtsIndex.indexTranscriptSegment`/`rebuild`) и заметки в Vault (переписать имена в MD
   или регенерировать заметку из БД — выбрать одно, зафиксировать); привязка к контакту —
   через `CONTACT`/`StickerRepository` (стикер типа `CONTACT`).
4. Mock `MockSttProvider.diarize` показывает контракт: чётные сегменты без изменений,
   нечётные → `SpeakerLabel("Спикер 2", CONTACT)`.

## 5. Структура Vault (Obsidian-совместимая)

Vault — папка пользователя, подключаемая через SAF (`ACTION_OPEN_DOCUMENT_TREE`), состояние
хранится в `VaultRepository.connectTree(uri): AppResult<VaultFolder>`. Модель:
`VaultNode(path, name, isFolder, title, updatedAt, wordCount, tags, children)`,
`VaultFolder(path, name, children)`, `VaultDocument(path, title, content, frontmatter:
Map<String,String>, links: List<String>, updatedAt, tags)`, `VaultEdge(sourcePath, targetPath,
weight)`.

Папки (совпадают с `VaultFixtures`: 20 документов в 7 папках → в `MockVaultRepository`
дерево; в комментарии `VaultFixtures.kt` указано «19» — фактический список `documents`
содержит 20 файлов: Daily 2, Transcripts 4, Meetings 4, Ideas 3, Promises 2, Tasks 3, Audio 2):

| Папка | Назначение | Именование | Frontmatter (обязательные + расширенные) |
|---|---|---|---|
| `Daily/` | «Итоги дня» | `Daily/YYYY-MM-DD.md` (фикстуры: `Daily/2026-12-21.md`, `Daily/2026-12-20.md`) | `title`, `tags: daily, итоги`, `updated`; расширенно: `recording_minutes`, `conversations`, `streak_days`, `phrase` |
| `Transcripts/` | транскрипты записей/звонков | `Transcripts/YYYY-MM-DD-<slug>.md` (фикстуры: `2026-12-21-restaurant.md`, `2026-12-21-planning.md`, `2026-12-20-investor.md`, `2026-12-20-courier.md`) | `title`, `tags: transcript, <тема>` (в фикстурах: `звонки`, `работа`, `инвестор`, `курьер`), `updated`, `source: PHONE|BT|ESP32`, `duration_min`; расширенно: `recording_id`, `speakers`, `started` |
| `Meetings/` | саммари встреч | `Meetings/YYYY-MM-DD-<slug>.md` (`2026-12-21-restaurant.md`, `2026-12-21-planning.md`, `2026-12-20-investor.md`, `2026-12-19-team.md`) | `title`, `tags: встреча, <тема>` (в фикстурах также `type: meeting`, `date`), `updated` |
| `Ideas/` | идеи/заметки (`NOTE_IDEA`) | `Ideas/<Заголовок>.md` (примеры: `Баннер Potsy.md`, `Второй мозг.md`, `Голосовой секретарь.md`) | `title`, `tags: идеи, <тема>` (в фикстурах `status: exploring`), `updated` |
| `Promises/` | «Держу слово» (`PROMISE`) | `Promises/<Текст>.md` (`Забронировать переговорку.md`, `Отправить макет Илье.md`) | `title`, `tags: обещание, <тема>`, `updated`, `due`, `contact`, `status: open` (в фикстурах; соответствие `fulfilled: true|false` — план для production-писателя) |
| `Tasks/` | задачи (`TASK`) | `Tasks/<Текст>.md` (`Купить молоко.md`, `Подготовить демо.md`, `Позвонить в Пряный.md`) | `title`, `tags: задача, <тема>`, `updated`, `due`, `priority`, `status: open` (в фикстурах; `done: true|false` — план) |
| `Audio/` | аудио-метаданные/стенограммы (`Audio/2026-12-20-investor.md`, `Audio/2026-12-21-planning.md`) | `Audio/<...>.md` | `title`, `tags: audio`, `updated`, `duration_min`, `source`; реальные аудиофайлы — в `files/audio/` приложения (не в Obsidian-папке, если пользователь не выбрал иное) |

- **YAML frontmatter:** блок между `---` и `---` в начале файла, простые `key: value`
  (без вложенных структур — `VaultDocument.frontmatter: Map<String,String>`). Парсер/сериализатор
  — `MockVaultRepository.Companion.parseDocument(path, content, updatedAt)` в
  `MockVaultRepository.kt` (эталон: разбирает frontmatter `key: value`, title из frontmatter или H1,
  `tags` через запятую, ссылки `[[...]]` по regex `\[\[([^\]|#]+)(?:[#|][^\]]*)?\]\]`,
  `wordCount`). Тело: `# <title>`, абзацы, `[[wikilinks]]`, чекбоксы `- [ ]`/`- [x]`.
- `vault_nodes`/`vault_edges` в Room — **кэш/индекс** содержимого Vault для поиска/графа
  (docs/03 §3.5); источник истины — файлы в SAF-папке. `linksJson` — исходящие ссылки,
  `vault_edges` — рёбра графа (`sourcePath` = заметка, `targetPath` = путь цели; резолв
  `[[Имя]]` по title/имени файла; фикстура `VaultFixtures` строит граф из 20 документов;
  рёбра = `explicitEdges` (15 явных) ∪ рёбра из `[[wikilinks]]` (`edges`), дедуп по
  `(sourcePath, targetPath)`).
- `SearchMode` (`Vault.kt`): `HYBRID` («Гибридный»), `FULL_TEXT` («Полнотекстовый»),
  `VECTOR` («Векторный»), `TITLE` («По заголовку»). `VaultRepository.search(query, mode):
  List<RagHit>`; `RagHit(path, title, snippet, score, source="fts", lineNumber, timecodeMs)`.
- Mock `MockVaultRepository`: In-memory 20 документов (`VaultFixtures.documents`); `create/rename/delete` поддерживают
  `_documents`/`_edges`; `search` — лексический суррогат (вес 0.4 + совпадения в title/path/
  content, `source="hybrid:fts+vector"` для `HYBRID`). Для production — реальный FTS5+вектор
  (§6), `source` = `"fts"`/`"vector"`/`"hybrid"`.

## 6. Синхронизация Vault и разрешение конфликтов (план)

Production `VaultRepository` (модуль `:core:vault` или `:core:engine-vault`):

- **Источник истины — файлы** в SAF-дереве (`DocumentFile`/`DocumentsContract`). Полный
  обход дерева при `connectTree` и по изменению (`ContentObserver`/периодический
  `VaultIndexWorker` или `FileObserver` не работает на SAF — использовать
  `ContentResolver.registerContentObserver` на URI дерева/документов).
- **Чтение:** `DocumentsContract`/`ContentResolver.openInputStream`, парсинг frontmatter,
  ссылок, тегов; запись в `vault_nodes` (upsert по `path`) и `vault_edges`
  (удалить старые исходящие рёбра `sourcePath` → вставить новые); `FtsIndex.indexVaultNode`.
- **Запись приложения** (`write/create/rename/delete`): сначала запись в SAF (временный
  файл/`.tmp` → `renameTo`/замена контента через `openOutputStream(uri, "wt")`; при SAF
  без atomic rename — писать в temp и затем копировать, проверять длину), затем обновление
  `vault_nodes`/FTS/`embeddings`, инвалидация кэша.
- **Определение внешних изменений:** сравнивать `updatedAt` (из `DocumentsContract`:
  `COLUMN_LAST_MODIFIED`) и/или хэш содержимого с сохранённой базой (`vault_nodes.updatedAt`
  + опционально `contentHash` в `vault_meta` — миграция, docs/03 §5.4). Для нового/изменённого
  файла — перечитать, переиндексировать; для удалённого — удалить из БД/FTS/эмбеддингов.
- **Конфликт (файл изменён и извне, и приложением с одной базовой версии):**
  - если приложение не меняло файл после чтения — просто принять внешнюю версию;
  - если меняло — **не перезаписывать молча**: сохранить обе версии: текущую внешнюю
    переименовать в `<name>.conflict-YYYYMMDD-HHMMSS.md` (в той же папке) и записать версию
    приложения в основной файл, либо наоборот (приоритет — внешней правке пользователя в
    Obsidian: основной файл получит внешнюю версию, версия приложения — в conflict-копию).
    В `vault_nodes` индексировать обе; в UI — плашка «обнаружен конфликт, выберите версию»
    (контракт UI — на стороне первого агента).
  - для одного и того же файла в разных устройствах без sync-сервера конфликт разрешается
    только при подключённой синхронизации ОС (Obsidian Sync/iCloud/Nextcloud и т.п.) —
    приложение не реализует собственный sync-протокол в v1.
- **Очередь записи:** один writer (mutex) на Vault, все операции — на `Dispatchers.IO`,
  `AppResult.Error` с понятной причиной (нет прав на URI, файл удалён, нет места).
- **Переиндексация:** `RagEngine.indexVault(): Int` — полный обход: `vault_nodes` +
  `FtsIndex.rebuild()` + эмбеддинги для новых/изменённых документов (по хэшу/`updatedAt`),
  прогресс в `IndexStatus(indexing, indexedNotes, totalNotes, embeddings, lastIndexedAt,
  progress, message)`. Триггеры: `connectTree`, `VaultIndexWorker` (WorkManager, периодически
  при зарядке/сети не требуется — только локально), кнопка «Переиндексировать» в UI, изменение
  модели эмбеддингов (`EmbeddingDao.clear()` → полная переиндексация).

## 7. Гибридный RAG: BM25 (FTS5) + vector + RRF

Контракт `RagEngine` (`VaultContracts.kt`): `indexStatus: StateFlow<IndexStatus>`,
`indexVault(): Int`, `hybridSearch(query: String, k: Int = 5): List<RagHit>`.
`EmbeddingProvider.embed(texts): List<FloatArray>`, `dimension()` (по умолчанию 384).
`PrivacySettings`/`RoutingProfile` — см. docs/04 §2 (при AIR_GAP эмбеддинги только локальные).

Пайплайн поиска (план, эталон алгоритма — зафиксирован здесь):

1. **Кандидаты BM25:** `FtsIndex.searchVault(query, limit = 50)` (и при желании
   `searchTranscripts` — для агентского инструмента `search_transcripts`). `FtsHit.score =
   bm25()` отрицательный; релевантность `bm25Rel = -score` (больше = лучше).
2. **Кандидаты vector:** `vec = embeddingProvider.embed(listOf(query)).first()`;
   загрузить эмбеддинги `ownerType="vault"` (и `"transcript"`, если ищем и по ним), модель =
   текущая; косинусная близость `similarity = dot(a,b)/(|a||b|)`; top-50 по убыванию.
   При смене модели/размерности — записи с другим `model`/`dim` игнорировать (и
   переиндексировать). Точный перебор в памяти; для Vault до ~5–10 тыс. чанков приемлемо.
3. **Слияние RRF (Reciprocal Rank Fusion):** для каждого документа (ключ — `path` для vault;
   для transcript — `recordingId`/`segmentId`):
   `rrf(d) = Σ_i w_i / (K + rank_i(d))`, `K = 60` (стандарт RRF), ранги 1-based в каждом
   списке; `w_fts` и `w_vec` по умолчанию 1.0 (настраиваемо); документ, найденный только
   одним списком, получает вклад только от него. Итог — top-`k` по `rrf`.
   `RagHit.score` — нормализованный `rrf` (например `rrf / maxRrf` ∈ (0..1] или сырой `rrf`
   — зафиксируйте одно; UI показывает confidence, поэтому нормализуйте к 0..1).
   `RagHit.source` = `"fts"` (только BM25), `"vector"` (только вектор), `"hybrid"` (оба).
4. **Сниппет:** из FTS-хита `snippet` (уже с `[...]` маркерами); для vector-only — вырезать
   окно вокруг первого вхождения токена запроса или первые ~200 символов; `lineNumber` —
   номер строки в MD (посчитать по позиции), `timecodeMs` — для транскриптов
   (`transcript_segments.startMs`, если есть).
5. **Режимы `SearchMode`:**
   - `FULL_TEXT` — только п.1 (FTS5 `searchVault`; если по всем документам — добавить
     transcripts);
   - `VECTOR` — только п.2;
   - `TITLE` — `vault_nodes` фильтр по `title` (LIKE/нормализованный contains), сортировка по
     `updatedAt`;
   - `HYBRID` — п.1+2+3 (по умолчанию `VaultRepository.search` и `RagEngine.hybridSearch`).
6. **Чанкинг для эмбеддингов:** один `embeddings` на документ (`ownerId = path`, `model`,
   `dim`) для заметок до ~1500 символов; длинные — по абзацам/заголовкам с ключом
   `ownerId = "path#chunkN"` (договориться с `EmbeddingDao.getByOwner`; в v1 допустимо
   один вектор на документ — зафиксируйте и покройте тестом). Текст для эмбеддинга: title +
   frontmatter-теги + content (первые N символов).
7. **Производительность:** индексация — батчами (например 16 текстов на `embed`), пауза между
   батчами не нужна (локально CPU/GPU), отменяемость (`CancellationException` → аккуратно
   завершить, `IndexStatus.indexing=false`). Поиск — ≤ 200 мс на типичном Vault (цель; замерить
   в инструментальном тесте).
8. **Кэш:** матрица эмбеддингов в памяти (по `model`), инвалидация по изменению
   `embeddings.updatedAt`/`count`; при нехватке памяти — читать из БД порциями.

## 8. Системные промпты и строгие JSON-схемы (спецификация, план)

Ниже — **спецификация** промптов и схем (в коде их пока нет; mock-саммари/стикеры — фикстуры).
Целевое место — модуль `:core:prompts` (или ресурсы `:core:engine-*`): системные строки +
JSON-схемы, версионируются и покрываются тестами на валидацию примеров. Фоновые задачи идут
через `backgroundLlmConfig` (LiteRT-LM `gemma3-1b`, temperature 0.2, maxTokens 512, профиль
`AIR_GAP` по фикстуре) с fallback по политике маршрутизации; в Air-Gap — только локальная
модель, при её отсутствии — задача пропускается с логом, а не падает.

Общие правила для всех промптов:
- Язык ответа — язык входа (по умолчанию русский); **никаких выдуманных фактов, чисел, имён
  и обещаний**, которых нет во входном тексте; если данных нет — пустой массив/`null` и
  `confidence` низкий.
- Выход — **строго один JSON-объект** без Markdown-обёрток и комментариев (в промпте явно:
  «Ответ — только валидный JSON по схеме, без ``` и пояснений»).
- Схемы — JSON Schema (draft 2020-12); при валидации `Json { ignoreUnknownKeys = false }`
  (или `strict`-парсер) с одним повтором «исправь JSON» при ошибке; после 2 неудач —
  отказ задачи и запись в лог, без создания мусорных стикеров.
- Вход: транскрипт с ролями/таймкодами и (для заметок) контекст Vault/дата/часовой пояс.

### 8.1. Саммари записи / встречи (`MeetingSummary`)

Промпт (system):
```text
Ты — Potsy, локальный ассистент. Составь саммари стенограммы встречи на языке диалога.
Опирайся только на текст стенограммы. Не придумывай факты, имена, суммы и даты.
Верни строго JSON по схеме:
{"title": string, "summary": string, "bullets": string[1..7], "action_items": string[0..7]}
- title: короткий заголовок (до 80 символов).
- summary: 2–5 предложений о сути.
- bullets: ключевые тезисы, по одному в строке.
- action_items: только явные договорённости/поручения из текста; иначе [].
```
JSON Schema (`MeetingSummary` в модели — `bullets`, `actionItems`, `generatedAt`):
```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "type": "object",
  "additionalProperties": false,
  "required": ["title", "summary", "bullets", "action_items"],
  "properties": {
    "title": { "type": "string", "minLength": 1, "maxLength": 120 },
    "summary": { "type": "string", "minLength": 1, "maxLength": 2000 },
    "bullets": { "type": "array", "maxItems": 7, "items": { "type": "string", "maxLength": 300 } },
    "action_items": { "type": "array", "maxItems": 7, "items": { "type": "string", "maxLength": 300 } }
  }
}
```
Маппинг: `title` → `RecordingSession.title`/`MeetingSummary.title`, `summary` → `summary`,
`bullets` → `bullets`, `action_items` → `actionItems`, `generatedAt = now`. Результат — в
заметку `Meetings/…` или `Transcripts/…` (frontmatter + тело), `recording_sessions.summary`.

### 8.2. Стикеры действий (`Sticker` / `StickerType`)

Промпт (system):
```text
Ты — Potsy. По стенограмме найди предложения действий для пользователя.
Типы: TASK (задача/напоминание), CALENDAR_EVENT (событие с датой/временем),
NOTE_IDEA (идея/заметка), CONTACT (новый контакт или человек с именем/телефоном),
PROMISE (обещание пользователя «я сделаю…»), CALL_DRAFT (нужно позвонить: кому и зачем),
QUOTE (сильная цитата/фраза дня).
Не выдумывай: каждое поле должно опираться на текст. confidence — 0..1 (ниже 0.5 — не предлагай).
Верни строго JSON по схеме, без Markdown.
```
Схема:
```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "type": "object",
  "additionalProperties": false,
  "required": ["stickers"],
  "properties": {
    "stickers": {
      "type": "array", "maxItems": 12,
      "items": {
        "type": "object", "additionalProperties": false,
        "required": ["type", "title", "subtitle", "confidence"],
        "properties": {
          "type": { "enum": ["TASK", "CALENDAR_EVENT", "NOTE_IDEA", "CONTACT", "PROMISE", "CALL_DRAFT", "QUOTE"] },
          "title": { "type": "string", "minLength": 1, "maxLength": 120 },
          "subtitle": { "type": "string", "maxLength": 200 },
          "confidence": { "type": "number", "minimum": 0, "maximum": 1 },
          "source_quote": { "type": "string", "maxLength": 300 },
          "task": { "type": "object", "properties": { "due_at": { "type": ["integer","null"], "description": "epoch ms" }, "priority": { "enum": ["low","normal","high"] } }, "additionalProperties": false },
          "calendar_event": { "type": "object", "required": ["start_at"], "properties": { "start_at": { "type": "integer" }, "end_at": { "type": ["integer","null"] }, "location": { "type": ["string","null"] }, "notes": { "type": ["string","null"] } }, "additionalProperties": false },
          "promise": { "type": "object", "properties": { "due_at": { "type": ["integer","null"] }, "contact": { "type": ["string","null"] } }, "additionalProperties": false },
          "call_draft": { "type": "object", "required": ["contact_name", "goal"], "properties": { "contact_name": { "type": "string" }, "phone_number": { "type": ["string","null"] }, "goal": { "type": "string" }, "scheduled_at": { "type": ["integer","null"] } }, "additionalProperties": false },
          "quote": { "type": "object", "required": ["text"], "properties": { "text": { "type": "string" }, "author": { "type": ["string","null"] }, "context": { "type": ["string","null"] } }, "additionalProperties": false },
          "contact_name": { "type": ["string","null"] },
          "contact_phone": { "type": ["string","null"] },
          "note_path": { "type": ["string","null"] }
        }
      }
    }
  }
}
```
Правила маппинга model ↔ `StickerEntity` (`core/model/.../Sticker.kt` ↔ `StickerEntities.kt`):
`type` → `StickerType`, `title/subtitle/confidence`, `sourceQuote` → `sourceQuote`,
`status = PENDING`, `recordingId`, `createdAt/updatedAt = now`, `draft` (`StickerDraft(title,
subtitle, details: Map<String,String>)`) → колонка `draftDetailsJson = "{}"`;
`task: TaskItem(id, title, dueAt, priority, done)` ↔ колонки `taskTitle/taskDueAt/taskPriority/
taskDone`; `calendarEvent: CalendarEventDraft(id, title, startAt, endAt, location, notes)` ↔
`calendarTitle/calendarStartAt/calendarEndAt/calendarLocation/calendarNotes`;
`promise: PromiseItem(id, text, dueAt, contact, fulfilled)` ↔ `promiseText/promiseDueAt/
promiseContact/promiseFulfilled`; `callDraft: CallDraft(id, contactName, phoneNumber, goal,
scheduledAt, mode = SIP_VOIP)` ↔ `callContactName/callPhoneNumber/callGoal/callScheduledAt`
(колонки для `CallDraft.mode` в `stickers` нет — см. D-3 в `reviews/DOCS_ALIGNMENT.md`);
`quote: QuoteCard(id, text, author, context)` ↔ `quoteText/quoteAuthor/quoteContext`;
`contactName/contactPhone`, `notePath` — одноимённые колонки. Даты/время — epoch ms; если в
тексте только «завтра» — резолвить относительно `startedAt` записи и часового пояса, иначе
`null` (не угадывать).
Стикеры не применяются автоматически: предложение → `STICKER_ALERT` на ESP32 (если
`CompanionLinkState.LINKED`) и карточка в UI; принятие (`StickerRepository.accept(id)`):
`TASK` → `Tasks/<title>.md` (+ `tasks`), `CALENDAR_EVENT` → `CalendarContract` (через
`DeviceTools`/Calendar-провайдер с разрешением), `NOTE_IDEA` → `Ideas/<title>.md` или
дополнение существующей заметки, `CONTACT` → `ContactsContract`/связка со спикером,
`PROMISE` → `Promises/<text>.md` + строка в `promises`, `CALL_DRAFT` →
`TelephonyGateway.prepareCall(draft)` + подтверждение, `QUOTE` → дайджест/заметка.

### 8.3. «Итоги дня» (`DailyDigest`)

Промпт (system):
```text
Ты — Potsy. Составь итоги дня по списку записей/встреч и стикеров за дату.
Не добавляй факты, которых нет во входных данных. Верни строго JSON по схеме.
```
Схема:
```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "type": "object",
  "additionalProperties": false,
  "required": ["key_points", "focus_tomorrow", "phrase_of_day"],
  "properties": {
    "key_points": {
      "type": "array", "minItems": 1, "maxItems": 6,
      "items": { "type": "object", "additionalProperties": false, "required": ["text"], "properties": {
        "text": { "type": "string", "maxLength": 300 },
        "ref": { "type": ["string","null"], "description": "recordingId или путь заметки" }
      } }
    },
    "focus_tomorrow": { "type": "string", "maxLength": 400 },
    "phrase_of_day": {
      "type": "object", "additionalProperties": false, "required": ["text"],
      "properties": { "text": { "type": "string", "maxLength": 300 }, "author": { "type": ["string","null"] }, "context": { "type": ["string","null"] } }
    },
    "promises": {
      "type": "array", "maxItems": 10,
      "items": { "type": "object", "additionalProperties": false, "required": ["text"], "properties": {
        "text": { "type": "string" }, "due_at": { "type": ["integer","null"] }, "contact": { "type": ["string","null"] }, "fulfilled": { "type": "boolean" }
      } }
    }
  }
}
```
Маппинг в `daily_digests` (`DailyDigestEntity`): `keyPointsJson` ← `key_points` (id
генерируется `dp_<date>_<n>`, `rating=0`), `focusTomorrow`, `promisesJson` ← `promises`,
`phraseJson` ← `phrase_of_day` (`QuoteCard`), `recordingMinutes/conversations/streakDays/
newStickersCount/recordingsCount` — считаются **кодом** по БД, не моделью (числа не
галлюцинируются). Файл `Daily/YYYY-MM-DD.md` (frontmatter `title/tags/updated`) + запись в
`daily_digests`. Дайджест дня не пересчитывается чаще раза в сутки автоматически (кнопка
«Обновить» — можно).

### 8.4. Обещания («Держу слово»)

Отдельный компактный вызов (или часть 8.2): из реплик пользователя (`SpeakerRole.USER`)
извлечь обещания «я … сделаю» с адресатом и сроком. Схема:
```json
{
  "$schema": "https://json-schema.org/draft/2020-12/schema",
  "type": "object", "additionalProperties": false, "required": ["promises"],
  "properties": { "promises": { "type": "array", "maxItems": 10, "items": {
    "type": "object", "additionalProperties": false, "required": ["text", "confidence"],
    "properties": { "text": { "type": "string", "maxLength": 200 }, "contact": { "type": ["string","null"] },
      "due_at": { "type": ["integer","null"] }, "confidence": { "type": "number", "minimum": 0, "maximum": 1 },
      "source_quote": { "type": "string", "maxLength": 300 } } } } }
}
```
Порог: `confidence ≥ 0.6`; запись в `promises` (через `PROMISE`-стикер) + `Promises/*.md`;
выполнение — чекбокс в UI («Держу слово») → `PromiseDao.setFulfilled(id, true)` +
обновление заметки.

### 8.5. Прочие генерации (план, кратко)

- **Заголовок записи/заметки:** 3–6 слов, без точки; JSON `{"title": string}`.
- **Теги:** 2–5 тегов из текста; JSON `{"tags": string[]}`; нормализация lowercase, без `#`.
- **Перетранскрибация (RNN-T)** — не LLM-задача, см. docs/04 §5.

## 9. Чеклист второго агента по этому документу

- [ ] `AudioPipelineService`: реальный `ForegroundService` (`microphone|connectedDevice`),
      старт из UI/по действию, уведомление, остановка, освобождение ресурсов; события
      `CaptureEvent` в том же порядке, что mock.
- [ ] Opus-буфер (60 мс фреймы, 16 кГц), файл сессии, автоудаление по
      `PrivacySettings.autoDeleteAudioDays`.
- [ ] VAD + склейка сессий по `VadSettings`/`SttSettings`; `AudioLevelBus` ≤ 30 Гц.
- [ ] `VaultRepository` на SAF: 7 папок, frontmatter, `[[wikilinks]]`/`vault_edges`,
      синхронизация внешних изменений и конфликтные копии, `FtsIndex` и `embeddings` в актуальном
      состоянии.
- [ ] `RagEngine`: BM25 (FTS5) + vector + RRF (K=60), режимы `SearchMode`, `IndexStatus` с
      прогрессом, переиндексация.
- [ ] Промпты 8.1–8.4 с валидацией JSON-схем и правилом «числа считает код»; тесты на
      фикстурах (валидные/невалидные ответы, повтор, отказ).
- [ ] Стикеры: сохранение предложений, `STICKER_ALERT` на компаньон, accept/decline/archive,
      переходы в Vault/календарь/контакты/телефонию.
