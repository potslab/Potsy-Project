# 04 — AI-провайдеры и модели: контракты и интеграционные гайды

Статус: спецификация для второго (backend) агента. Контракты и модели ниже — **реальный код**
(`android/core/contracts/src/main/kotlin/com/potslab/potsy/core/contracts/Providers.kt`,
`AiProviderConfig.kt`, `android/core/model/src/main/kotlin/com/potslab/potsy/core/model/Ai.kt`);
OpenAI-compatible адаптеры (`OpenAiLlmProvider`, `OpenAiEmbeddingProvider`, `OpenAiSttProvider`,
`OpenAiTtsProvider`, `OpenAiCompatibleClient`, `NetworkGate`, `RoomNetworkLogSink`) уже
реализованы в `:core:engine-openai` (E1, коммиты `cab3c1a`/`402d72d`, 62 unit-теста) и
подключены к `prod` через `add("prodImplementation", project(":core:engine-openai"))`. С E2
(коммит `51ca321`, модуль `:core:prod-support`) контракты `LlmProvider`/`EmbeddingProvider`/
`SttProvider`/`TtsProvider` в `app/src/prod/.../ProdBindingsModule.kt` биндятся на обёртки
`ProdLlmProvider`/`ProdEmbeddingProvider`/`ProdSttProvider`/`ProdTtsProvider` (файл
`ProdProviders.kt`): они берут конфиг из `ProdAiStore` (`AiProviderConfigStore` на DataStore
`potsy_prod_settings` + `SafeStorage` для ключей) и делегируют в `OpenAi*Provider`; при пустом
`baseUrl` возвращают явную ошибку «Провайдер не настроен»/пустой поток. Хранилище конфигов —
`ProdAiStore` (in-memory `InMemoryAiProviderConfigStore` из E1 в прод-графе не используется).
Всё, что относится к LiteRT/sherpa-движкам, помечено **(план)**;
имена оставшихся целевых классов — предложение, контракт важнее имени.
Смежные документы: [05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) (Vault/RAG/промпты),
[09](09_SECURITY_PRIVACY_AND_TESTING.md) (секреты, Air-Gap), [03](03_DATABASE_AND_MIGRATIONS.md)
(`model_configs`).

**Жёсткое правило разработки:** во время разработки и тестов не выполнять реальных генераций
через провайдерские API (платные и бесплатные одинаково) — проверка только на моках,
MockWebServer и локальных моделях. Реальные запросы пользователь запускает сам.

## 1. Слои и контракты

Четыре независимых слоя `ModelLayer`: `LLM`, `EMBEDDINGS`, `STT`, `TTS`. Профиль
маршрутизации `RoutingProfile`: `AIR_GAP` («Air-Gap Local»), `LOCAL_CLOUD` («Локально → облако»),
`CLOUD_LOCAL` («Облако → локально»), `HYBRID` («Гибридный»).

### 1.1. `LlmProvider` (`Providers.kt`)

```kotlin
interface LlmProvider {
    fun streamChat(
        messages: List<ChatMessage>,
        tools: List<ToolDefinition> = emptyList(),
        config: LlmProviderConfig,
    ): Flow<LlmStreamEvent>
    suspend fun testConnection(config: LlmProviderConfig): ProviderTestResult
    suspend fun listModels(config: LlmProviderConfig): List<String>
}
```

Модели потока (`core/model/.../Agent.kt`): `LlmStreamEvent.Token(text)`,
`LlmStreamEvent.ToolCallRequest(id, name, argumentsJson)`, `LlmStreamEvent.Done(fullText,
source: AgentSource, usageTokens)`, `LlmStreamEvent.Error(message)`.
`AgentSource`: `LOCAL` (LiteRT-LM/локальный эндпоинт), `CLOUD` (удалённый провайдер).
`ChatMessage(id, role, text, timestamp, source, turnId, isStreaming, toolCallId: String? = null,
toolCalls: List<ChatToolCall> = emptyList())`, `ChatToolCall(id, name, argumentsJson)`, `ChatRole`:
`USER`, `ASSISTANT`, `SYSTEM`, `TOOL`. `ToolDefinition(name, description, category: ToolCategory,
permission: PermissionLevel, parametersJsonSchema)` (JSON Schema строкой).
`LlmProviderConfig`: `providerId`, `providerName`, `baseUrl`, `apiKey`, `model`,
`systemPrompt`, `temperature` (0.4), `maxTokens` (1024), `headers`, `timeoutSec` (60),
`layer`, `localModelId`, `routingProfile`.
`ProviderTestResult(ok, latencyMs, message, modelsFound)`.

### 1.2. `EmbeddingProvider`

```kotlin
interface EmbeddingProvider {
    suspend fun embed(texts: List<String>): List<FloatArray>
    suspend fun dimension(): Int = 384
}
```
Mock: `MockEmbeddingProvider` (64-мерный детерминированный вектор). Production-локально:
ONNX/LiteRT-модель эмбеддингов (по умолчанию `dimension() = 384`; фактическую размерность
брать из модели и писать в `embeddings.dim`, см. docs/03 §3.5).

### 1.3. `SttProvider`

```kotlin
interface SttProvider {
    fun startStreaming(settings: SttSettings = SttSettings(), recordingId: String = "live"): Flow<SttEvent>
    fun transcribeFile(uri: String, settings: SttSettings = SttSettings()): Flow<SttEvent>
    suspend fun diarize(segments: List<TranscriptSegment>): List<TranscriptSegment> = segments
}
```
`SttEvent`: `Partial(text)`, `Final(text, startMs, endMs, confidence)`,
`Diarized(segment: TranscriptSegment)`, `Error(message)`.
`SttSettings`: `engine` (`GIGAAM_LOCAL` | `OPENAI_CLOUD`), `variantId` (`gigaam-v4-ctc-int8`),
`streaming` (true), `chunkMs` (1000), `vadEnabled` (true), `silencePauseMs` (800),
`diarization` (true), `myVoiceSampleRecorded` (false), `cloudFallback` (false).

### 1.4. `TtsProvider`

```kotlin
interface TtsProvider {
    fun synthesize(text: String, voice: PiperVoice? = null, speed: Float = 1.0f): Flow<AudioChunk>
    suspend fun preview(voice: PiperVoice): AudioChunk
}
```
`AudioChunk(data: ByteArray, sampleRate: Int = 22050, sequence: Int, isLast: Boolean)` — PCM
(16-bit LE, mono; ресемплинг на плеер/ESP32-порту: ESP32 ждёт 24 кГц, см. docs/08 §5).
`TtsSettings`: `engine` (`PIPER_LOCAL` | `OPENAI_CLOUD`), `voiceId` (`ru_irina_medium`),
`speed` (1.0), `pauseMs` (150), `cloudFallback` (false).

### 1.5. `ModelCatalogRepository`

```kotlin
interface ModelCatalogRepository {
    fun openAiModels(baseUrl: String, apiKey: String): Flow<List<String>>
    fun liteRtCatalog(query: String = ""): Flow<List<LiteRtModelInfo>>
    fun downloadLiteRt(model: LiteRtModelInfo): Flow<ModelDownloadState>
    fun gigaAmCatalog(): Flow<List<GigaAmVariant>>
    fun downloadGigaAm(variant: GigaAmVariant): Flow<ModelDownloadState>
    fun piperCatalog(lang: String? = null, quality: String? = null): Flow<List<PiperVoice>>
    fun downloadPiper(voice: PiperVoice): Flow<ModelDownloadState>
    fun installedModels(): Flow<List<InstalledModel>>
    fun deleteModel(modelId: String): Flow<ModelDownloadState>
    fun downloadStates(): Flow<Map<String, ModelDownloadState>> = flowOf(emptyMap())
    fun pauseDownload(modelId: String) = Unit
}
```
`ModelDownloadState`: `Queued(modelId, name)`, `Downloading(modelId, name, progress,
downloadedMb, totalMb, bytesPerSec, etaSec)`, `Paused(modelId, name, progress)`,
`Installed(modelId, name, path)`, `Failed(modelId, message)`, `Deleted(modelId)`.
`InstalledModel(id, name, layer, sizeMb, path, installedAt, active)`.
UI (`AiHubRepository`) дополнительно умеет `importLocalModel(uri, layer)`, `resumeDownload`,
`runBenchmark`, `previewVoice`, `openAiModels(provider)`.

## 2. Профили маршрутизации и правила выбора провайдера

`RoutingPolicy` (`Ai.kt`): `profile: RoutingProfile = HYBRID`, `allowCloud: Boolean = true`,
`fallbackToCloud: Boolean = false`, `cloudProviderId: String? = "openai"`.
`PrivacySettings` (`Privacy.kt`): `airGap: Boolean = false`, `allowCloudFallback: Boolean = false`.
`AirGapState`: `OFF`, `ON`. Фикстура `SystemFixtures.routingPolicy`: `LOCAL_CLOUD`,
`allowCloud=true`, `fallbackToCloud=true`, `cloudProviderId="openai"`, `airGap=false`.
Согласованные seed-значения (R2-fix): `SystemFixtures.privacySettings.allowCloudFallback=true`,
`AiFixtures.mainLlmConfig.routingProfile=LOCAL_CLOUD`; в prod — `ProdSeed.privacy.allowCloudFallback=true`,
`ProdSeed.mainLlmConfig.routingProfile=LOCAL_CLOUD`.

Единственный источник профиля и резервного облака (решение R2-fix, P1-6/P1-7):
`SettingsRepository.routingPolicy` (`RoutingPolicy`). `AiHubRepository.routingProfile` и
`AiHubRepository.setRoutingProfile` работают через ту же политику (в demo — общий
`MockRoutingState` для `MockSettingsRepository`/`MockAiHubRepository`, в prod — `ProdAiStore`
зеркалит `settings.routingPolicy`), HUD читает `routingPolicy.profile`, а
`PrivacySettings.airGap`/`allowCloudFallback` — зеркала `profile == AIR_GAP` и
`routingPolicy.fallbackToCloud` (обновляются синхронно на каждом изменении). Тумблер
«Резервное облако» в «Системе» привязан к `routingPolicy.fallbackToCloud`.

Матрица маршрутизации (реализовать в `RoutingResolver` / оркестраторе, **(план)**):

| Профиль | LLM | Embeddings | STT | TTS | Внешние вызовы (MCP/web) |
|---|---|---|---|---|---|
| `AIR_GAP` | только локально (LiteRT-LM; если модели нет — `LlmStreamEvent.Error` «Air-Gap: локальная модель не установлена») | локально | GigaAM | Piper | запрещены (OFF), `network_log.blockedByAirGap=true` |
| `LOCAL_CLOUD` | локально; при недоступности/нехватке RAM и `allowCloud && fallbackToCloud` → облако (`cloudProviderId`) | локально | GigaAM → cloud при `cloudFallback` | Piper → cloud при `cloudFallback` | разрешены по `PermissionLevel` |
| `CLOUD_LOCAL` | облако; при `!allowCloud` или ошибке сети → локально | локально (или cloud, если выбрана cloud-модель) | cloud → локально | cloud → локально | разрешены |
| `HYBRID` | основная LLM — по состоянию связи/нагрузки; фоновый саммаризатор — фоновая LLM `backgroundLlmConfig` | локально | локально | локально | разрешены |

Инварианты:
- `airGap == true` ИЛИ `profile == AIR_GAP` ⇒ любые http(s)-запросы вне loopback/локального
  LAN блокируются перехватчиком (docs/09 §2), в UI горит маркер Air-Gap. Исключение — загрузка
  моделей? **Нет:** в Air-Gap загрузка моделей тоже запрещена (сначала выключите Air-Gap).
- `allowCloud == false` ⇒ облачные провайдеры недоступны независимо от профиля.
- Fallback на облако допустим только если одновременно `policy.allowCloud`,
  `policy.fallbackToCloud`, `!privacy.airGap`, `privacy.allowCloudFallback`; поскольку
  `privacy.allowCloudFallback` — зеркало `policy.fallbackToCloud` (R2-fix, см. выше), итоговое
  решение определяется полями `RoutingPolicy` (docs и тесты `RoutingSyncTest`/`RoutingPolicySyncTest`).
  Mock-провайдер `MockLlmProvider.testConnection` уже моделирует
  отказ: `AIR_GAP` + непустой `baseUrl` → `ProviderTestResult(ok=false, message="Air-Gap:
  облачный провайдер недоступен")`, а `streamChat` при `AIR_GAP`/пустом `baseUrl` даёт
  `AgentSource.LOCAL`, при удалённом `baseUrl` — `AgentSource.CLOUD`.
- Две конфигурации LLM в `AiHubRepository`: `mainLlmConfig` (агент, фикстура —
  `qwen3-1.7b`, LiteRT-LM, temperature 0.4) и `backgroundLlmConfig` (саммаризатор/стикеры,
  фикстура — `gemma3-1b`, temperature 0.2, maxTokens 512, профиль `AIR_GAP`).

## 3. OpenAI-compatible адаптер — реализован в `:core:engine-openai`

Статус: E1 — модуль `android/core/engine-openai` (прод-зависимость `prodImplementation`),
сетевой клиент OkHttp 4.12 (`okhttp`, `okhttp-sse`, тесты — `mockwebserver`) через
`android/gradle/libs.versions.toml`. Зависит от `:core:contracts`, `:core:model`,
`:core:common`, `:core:security`, `:core:database` (+ Hilt, coroutines, kotlinx-serialization).
Фактические классы: `OpenAiCompatibleClient` (нормализация `baseUrl`, `Authorization: Bearer`
из конфига/`SafeStorage`, кастомные `headers`, `timeoutSec`, отмена корутины закрывает
соединение; авто-редиректы OkHttp отключены — 3xx обрабатываются вручную с проверкой
`NetworkGate` и записью в журнал на каждый хоп, кросс-origin хоп не пересылает секретные
заголовки, лимит 5 переходов), `OpenAiLlmProvider : LlmProvider`,
`OpenAiEmbeddingProvider : EmbeddingProvider`,
`OpenAiSttProvider : SttProvider`, `OpenAiTtsProvider : TtsProvider`, `NetworkGate` +
`NetworkPolicy`/`NetworkLogSink` (интерфейсы в `:core:contracts`), `RoomNetworkLogSink`
(Room `network_log`), `InMemoryAiProviderConfigStore` (`AiProviderConfigStore` — in-memory до E2),
Hilt-модуль `EngineOpenAiModule`. Контракты `LlmProvider`/`EmbeddingProvider`/`SttProvider`/
`TtsProvider` в `ProdBindingsModule` переключаются на движок в E2. Air-Gap и `network_log` —
docs/09 §2. Авторизация: `Authorization: Bearer <apiKey>`, ключ берётся из `SafeStorage` по
`provider.<id>.apiKey` (fallback `<layer>.<id>.apiKey`, `llm.<id>.apiKey`), если
`LlmProviderConfig.apiKey` пуст (поле — переходный контейнер из UI; в лог/БД не пишется).
Кастомные `headers` из `OpenAiProvider.headers`/`LlmProviderConfig.headers` добавляются ко
всем запросам; `timeoutSec` — на connect/read/write. Тексты ошибок прогоняются
`SecretRedactor` и очищаются от точного значения ключа.

### 3.1. `GET {baseUrl}/models` → `/v1/models`

Ответ `{"data":[{"id":"gpt-4o-mini",...}], ...}` → список `id` в порядке ответа.
`LlmProvider.listModels(config)` и `ModelCatalogRepository.openAiModels(baseUrl, apiKey)`.
`testConnection`: запрос `GET /models`, `ProviderTestResult(ok=true, latencyMs=измеренное,
message="Соединение установлено: <providerName> (<baseUrl>)", modelsFound=<count>)`; при ошибке
— `ok=false`, текст ошибки без ключа (прошёл через `SecretRedactor`).

### 3.2. `POST {baseUrl}/chat/completions` — SSE + tool calling

Тело: `{"model": config.model, "messages": [...], "stream": true, "temperature":
config.temperature, "max_tokens": config.maxTokens, "tools": [...]}` (tools — только если
`tools.isNotEmpty()`).

- `messages`: `SYSTEM`/`USER`/`ASSISTANT` → `role: "system"|"user"|"assistant"`, `content: text`.
  `ChatRole.TOOL` → сообщение `{"role":"tool","tool_call_id":..., "content": resultJson}`;
  для `tool_calls` ассистента перед ним — `{"role":"assistant","content":null,"tool_calls":[
  {"id":..., "type":"function","function":{"name":...,"arguments": "<json string>"}}]}`.
  С E3 модель `ChatMessage` несёт `toolCallId`/`toolCalls` (`ChatToolCall(id, name,
  argumentsJson)`): для `ChatRole.TOOL` отправляется `tool_call_id = toolCallId ?: turnId ?: id`;
  `toolCalls` ассистента перед ним сериализуются в `tool_calls` (id, type=function, function.name,
  function.arguments). Старые записи без этих полей работают через дефолты.
- `tools`: `[{"type":"function","function":{"name":def.name,"description":def.description,
  "parameters": parseJson(def.parametersJsonSchema)}}]`.
- Поток SSE: строки `data: {...}` до `data: [DONE]`. В `choices[0].delta`:
  - `content` непустой → `LlmStreamEvent.Token(text)`;
  - `tool_calls` c `index` → накапливать `id`, `function.name`, `function.arguments` по
    индексам; по завершении (`finish_reason == "tool_calls"` или накопленный аргумент —
    валидный JSON) эмитить `LlmStreamEvent.ToolCallRequest(id, name, argumentsJson)` (id из
    ответа; если пуст — сгенерировать `call_<n>`);
  - `finish_reason == "stop"` → по окончании потока `LlmStreamEvent.Done(fullText,
    AgentSource.CLOUD, usageTokens)` (usage из `usage.total_tokens`, если пришёл).
- Ошибки: HTTP не 2xx (тело прочитать, ключи отредактировать), таймаут, разрыв потока,
  невалидный JSON → `LlmStreamEvent.Error(message)` и завершение flow; частичный текст не
  терять (оркестратор сохраняет то, что пришло).
- Отмена: отмена коллектора `Flow` должна закрывать соединение (`call.cancel()`).
- `reasoning_content`/неизвестные поля — игнорировать. Реализация E1: не-stream ответ
  (`application/json` вместо `text/event-stream`) разбирается как `choices[0].message` и
  отдаётся `Token` + `Done`; пустой `id` tool call получает `call_<index+1>`.

Спецификация OpenAI Chat Completions: `https://platform.openai.com/docs/api-reference/chat`;
совместимость с OpenRouter/LM Studio проверяется через их `/v1` (fixtures `AiFixtures.providers`:
`openai` → `https://api.openai.com/v1`, `openrouter` → `https://openrouter.ai/api/v1` с
заголовком `HTTP-Referer: https://potsy.local`, `lmstudio` → `http://192.168.1.10:1234/v1`).

### 3.3. `POST {baseUrl}/embeddings` → `/v1/embeddings`

Тело `{"model": embeddingModel, "input": ["text1", "text2"]}`; ответ
`data[i].embedding: number[]` → `FloatArray` (порядок по `index`). `EmbeddingProvider.embed`
возвращает векторы в порядке входа. Проверять `len(vector) == dimension()`, иначе
`IllegalArgumentException` с размерностями.
Координация с БД: `embeddings.model = <id модели>`, `dim = <длина>`; при смене модели —
`EmbeddingDao.clear()` и переиндексация (docs/03 §3.5, docs/05 §6).

### 3.4. `POST {baseUrl}/audio/transcriptions`

`multipart/form-data`: `file` (имя `audio.opus`/`audio.wav`, mime `audio/opus`/`audio/wav`),
`model` (имя модели STT провайдера), опционально `language` (например `ru`), `response_format`
(`json`/`verbose_json` для таймкодов). Ответ `{"text": "...", "segments":[{"start":..,
"end":..,"text":..}]}` → `SttEvent.Final` на сегмент (startMs/endMs = start/end×1000,
confidence из `avg_logprob` если есть, иначе 0.9) и итоговый `SttEvent.Diarized` (если
`settings.diarization`, роль по маршруту/спикеру — docs/05, docs/07) → закрытие flow.
Используется при `SttSettings.engine == OPENAI_CLOUD` или `cloudFallback` в разрешённом профиле.
Реализация E1: `startStreaming` читает PCM 16 кГц mono 16-bit LE из `PcmAudioSource`
(`ChannelPcmAudioSource` для проводки), копит по `chunkMs`/VAD-паузе, отправляет WAV-чанки
multipart и не шлёт чистую тишину при `vadEnabled`; ошибки → `SttEvent.Error`.

### 3.5. `POST {baseUrl}/audio/speech`

Тело JSON: `{"model": <tts-model>, "input": text, "voice": voiceId, "response_format":
"pcm" | "opus" | "mp3", "speed": speed}`. Для потока предпочтителен `pcm` (24 кГц/16 кГц моно,
16-bit LE) или `opus` с декодированием; ответ — бинарный поток, резать на `AudioChunk` по
~4 КБ с `sequence` и `isLast=true` на последнем; `sampleRate` фактический из заголовка
(для `pcm` — 24000, если не согласовано иное). Ошибки → `Flow` с `AppResult`/исключением,
которое перехватывает `TtsProvider`-обёртка и отдаёт `Error`-событие оркестратору.
Реализация E1 (`OpenAiTtsProvider`): форматы `pcm`/`wav`/`mp3` (`wav` — sample rate из
заголовка, 16-bit LE; `mp3` — `MediaExtractor`/`MediaCodec` только на Android, JVM-тесты
только `pcm`/`wav`); `preview(voice)` склеивает чанки в один `AudioChunk(isLast=true)`.

## 4. LiteRT-LM (on-device) — (план)

Зависимость: `com.google.ai.edge.litertlm:litertlm-android` (точную версию закрепить в
`libs.versions.toml`; на момент написания в каталоге её нет). Целевой модуль:
`:core:engine-litert`. Классы-предложения: `LiteRtLlmProvider : LlmProvider`,
`LiteRtModelManager` (файлы, RAM, выгрузка), `LiteRtBenchmark`.

### 4.1. Модели и каталог Hugging Face

Каталог: репозитории `litert-community/<...>`, файлы `*.litertlm` (см.
`LiteRtModelInfo`: `id`, `name`, `paramsLabel`, `sizeMb`, `ramRequiredMb`, `quantization`,
`supportsTools`, `hfRepo`, `fileName`, `sha256`, `backendLabel = "Auto: NPU → GPU → CPU"`).
Фикстуры `AiFixtures.liteRtCatalog` (значения `sha256` в фикстурах — **тестовые заглушки**,
для реальной загрузки брать SHA-256 из метаданных HF/коммита):

| id | name | params | sizeMb | ramRequiredMb | quant | tools | hfRepo | fileName |
|---|---|---|---|---|---|---|---|---|
| `qwen3-1.7b` | Qwen3 1.7B | 1.7B | 1100 | 2400 | int4 | да | `litert-community/Qwen3-1.7B` | `Qwen3-1.7B-int4.litertlm` |
| `qwen3-4b` | Qwen3 4B | 4B | 2500 | 4600 | int4 | да | `litert-community/Qwen3-4B` | `Qwen3-4B-int4.litertlm` |
| `gemma3-1b` | Gemma-3 1B | 1B | 760 | 1800 | int4 | да | `litert-community/Gemma-3-1B-it` | `Gemma-3-1B-it-int4.litertlm` |
| `phi4-mini` | Phi-4-mini | 3.8B | 2200 | 4200 | int4 | да | `litert-community/Phi-4-mini-instruct` | `Phi-4-mini-int4.litertlm` |

`HfModelInfo` (`id`, `repoId`, `fileName`, `sizeMb`, `ramRequiredMb`, `quantization`,
`supportsTools`, `downloads`, `sha256`) — для UI-браузера HF.

Каталог (`liteRtCatalog(query)`) — живой запрос к HF API (поиск по `litert-community` и
`.litertlm`, фильтр `query` по имени/репозиторию/параметрам) с кэшированием; **при Air-Gap
или без сети — только локальный список/установленные модели** (запрос в сеть запрещён).
Опционально HF Token (приватные/лимитированные) — в `SafeStorage` (`hf.token`), не в URL.

### 4.2. Загрузка файла

URL: `https://huggingface.co/{hfRepo}/resolve/main/{fileName}`. Требования:

- HTTP `Range` для докачки (`Range: bytes=<offset>-`) и ответ `206 Partial Content`;
  `Accept-Ranges`/`Content-Range` проверять; без Range — скачивать с нуля.
- Временный файл `*.part`, докачка по смещению; прогресс в `ModelDownloadState.Downloading`
  (монотонно, `bytesPerSec` — скользящее окно, `etaSec`), `pauseDownload(modelId)` →
  `Paused` (соединение закрыть, прогресс сохранить в метаданных), продолжение — с `offset`.
- После завершения: **SHA-256** файла сравнить с ожидаемым (`LiteRtModelInfo.sha256`/HF
  metadata). Несовпадение → удалить `.part`/файл, `ModelDownloadState.Failed(modelId,
  "sha256 mismatch: expected …, got …")`; никогда не устанавливать непроверенную модель.
- Атомарное переименование `.part` → целевой путь; запись `InstalledModel` в
  `installedModels()`/`model_configs`; `path` — как в моке:
  `files/models/litert/<fileName>` (mock использует
  `/data/user/0/com.potslab.potsy.demo/files/models/litert/...`; в prod — `context.filesDir`).
- Удаление (`deleteModel`) — удалить файл(ы), вычистить из `installedModels`/`model_configs`,
  выгрузить из памяти если активна.
- Дисковый гейт: перед стартом проверить свободное место ≥ `sizeMb`×1.1, иначе
  `Failed(modelId, "недостаточно места")`.

### 4.3. Локальный импорт через SAF

`AiHubRepository.importLocalModel(uri: String, layer: ModelLayer)` (SAF
`ACTION_OPEN_DOCUMENT`, MIME `*/*`): скопировать выбранный файл в
`files/models/<layer>/<name>` потоково (не в heap), проверить расширение `.litertlm` (LLM)
и размер/заголовок формата, для STT/TTS — распаковать/проверить обязательные файлы (§5, §6),
зарегистрировать `InstalledModel` (при необходимости сверить sha256, если пользователь указал).
Если URI — каталог (tree) для Piper/GigaAM — скопировать все файлы папки.

### 4.4. Бэкенд и RAM

- `backendLabel`: `Auto: NPU → GPU → CPU` — при создании движка пытаться NPU, при
  неудаче GPU, затем CPU; выбранный бэкенд сохранять и показывать (в `BenchmarkResult.backend`,
  `LlmProviderConfig`/`model_configs.configJson`).
- RAM-гейт: перед загрузкой `runtimeAvailableMemory`/`ActivityManager.MemoryInfo.availMem`
  (и `totalMem`) сравнить с `ramRequiredMb` (+ запас ~256 МБ на KV-cache/накладные); недостаток
  → понятная ошибка «недостаточно RAM: нужно X МБ, свободно Y МБ», без OOM-краша. На
  `onTrimMemory(TRIM_MEMORY_*)/lowMemory` — выгрузить модель.
- Автовыгрузка по простою (например 5–10 минут без запросов; настраиваемо) — освободить
  нативные ресурсы; повторная загрузка по требованию.
- Контекстное окно: ограничивать историю `messages` по `maxTokens`/окну модели; при
  переполнении — суммаризация/обрезка старых сообщений (в оркестраторе, docs/06).
- Tool calling: если `supportsTools == true`, передавать определения инструментов в формате,
  который поддерживает LiteRT-LM (function calling); ответ парсить в те же
  `LlmStreamEvent.ToolCallRequest`. Если `supportsTools == false` — инструменты не предлагать
  (оркестратор деградирует до ответа без вызовов).
- `testConnection(config)`: для локальной модели — проверить наличие файла, загрузить
  (или проверить, что загружена), сформировать короткий ответ на «ping» (без сети);
  `ok=true`, `latencyMs` — TTFT; `modelsFound` = 1/0. **Не** делать сетевых запросов.
- `BenchmarkResult(modelId, ttftMs, tokensPerSecond, ramMb, backend, timestamp)` — мини-бенчмарк
  на фиксированном промпте (например «Ответь одним предложением о локальных моделях»,
  `maxTokens` 32): TTFT = время до первого токена, tok/s = токены/время после первого,
  `ramMb` — RSS процесса до/после (или PSS). Не запускать автоматически при каждом старте
  (дорого по батарее) — только по кнопке.

## 5. GigaAM-v4 через `sherpa-onnx` — (план)

Зависимость: `sherpa-onnx` (Android AAR/`sherpa-onnx` Kotlin API; версия — в
`libs.versions.toml`). Целевой модуль `:core:engine-sherpa`, класс `SherpaSttProvider :
SttProvider`, менеджер моделей GigaAM, `SpeakerEmbeddingEngine` («Мой голос»).

### 5.1. Варианты (`AiFixtures.gigaAmCatalog`)

| id | name | kind | sizeMb | назначение |
|---|---|---|---|---|
| `gigaam-v4-ctc-int8` | GigaAM-v4 CTC E2E (int8) | `CTC` | 210 | быстрый фон, потоково, минимум энергии |
| `gigaam-v4-rntt-int8` | GigaAM-v4 RNN-T E2E (int8) | `RNN_T` | 350 | повышенная точность, перетранскрибация важных встреч/звонков |
| `gigaam-multilingual-v2` | GigaAM Multilingual v2 | `MULTILINGUAL` | 480 | опционально, смешанные RU/EN+5 языков |

Файлы модели: ONNX int8 (`model.int8.onnx` или комплект `encoder/decoder/joiner` для RNN-T
по фактическому релизу GigaAM в `sherpa-onnx`), `tokens.txt`, при необходимости
`bpe.model`/конфиг. Путь как в моке: `files/models/gigaam/<variantId>/...`. URL и SHA-256
брать из официального релиза (`k2-fsa/sherpa-onnx` release assets / GigaAM-репозитории),
не хардкодить в коде — класть в каталог-фикстуру/конфиг с проверкой SHA-256 при загрузке
(механизм тот же, что в §4.2).

### 5.2. Распознавание (CTC E2E / RNN-T E2E / Multilingual)

- **Потоковый режим** (`startStreaming(settings, recordingId)`): PCM 16 кГц моно 16-bit LE
  (совпадает с форматом захвата/PTT, docs/05, docs/08 §5). Для CTC/Multilingual — сегментация
  по VAD (см. ниже) и распознавание сегментов; для RNN-T — потоковое декодирование с
  эмиссией `SttEvent.Partial` по мере роста гипотезы. После паузы ≥ `SttSettings.silencePauseMs`
  (800 мс) сегмент закрывается: `SttEvent.Final(text, startMs, endMs, confidence)` и
  `SttEvent.Diarized(TranscriptSegment(id="live_<recordingId>_<n>", recordingId, speaker,
  role, text, startMs, endMs, confidence))`.
- `variantId` выбирает модель: `RNN_T` для `transcribeFile` важных записей/кнопки
  «Перетранскрибировать (RNN-T)» в UI встречи, `CTC` — фон; `MULTILINGUAL` — если установлена
  и выбрана в настройках. RNN-T может быть медленнее — ограничивать параллелизм (1 декодер).
- **`transcribeFile(uri, settings)`**: декодировать файл (Opus/WAV/M4A через `MediaExtractor`/
  `MediaCodec` или `sherpa-onnx`-утилиты) в PCM 16 кГц моно, подать чанками, эмитить
  `Partial`/`Final`/`Diarized`, `Error` при повреждённом файле.
- Ресемплинг 48 кГц/44.1 кГц → 16 кГц и обратно — в аудио-утилите (не в STT-движке);
  качество: линейный/полифазный ресемплер, без клиппинга.
- Ошибки: файл модели отсутствует/повреждён → `SttEvent.Error("модель GigaAM не установлена:
  <id>")`; модель не загрузилась по RAM → `Error("недостаточно RAM ...")`. `Error` не роняет
  поток — flow завершается после ошибки.

### 5.3. VAD

Настройки `VadSettings`: `threshold` (0.5), `minSpeechMs` (250), `silencePauseMs` (800),
`mergeGapMs` (400), `sensitivity` (0.5). Fixture: `threshold=0.52, minSpeechMs=250,
silencePauseMs=800, mergeGapMs=400, sensitivity=0.6`. Реализация: энергетический VAD по
RMS/SNR (или WebRTC VAD / Silero VAD if bundled) в `AudioPipelineService` до STT; параметры
из `VadSettings` и `SttSettings.vadEnabled/silencePauseMs`. Логика склейки сессий —
[docs/05](05_AUDIO_VAULT_RAG_AND_STICKERS.md) §3.

### 5.4. Диаризация и speaker embedding «Мой голос»

- **По маршруту (основной сигнал):** для звонков и записей с BT/ESP32 роль говорящего
  определяется каналом: пользователь (микрофон телефона/ESP32 uplink) vs собеседник/агент
  (downlink/SIP-канал) — см. docs/05 §4, docs/07 §6. Для `RecordingSource.ESP32`/`BT` —
  `SpeakerRole.USER` для реплик пользователя и `SpeakerRole.CONTACT` для второго канала, если
  каналы разделены; иначе — embedding-кластеризация ниже.
- **Speaker embedding:** извлечение вектора голоса (ECAPA-TDNN/`sherpa-onnx` speaker
  embedding-модель или onnx-модель из sherpa-onnx) для каждого сегмента; кластеризация
  (косинус + порог, онлайн-обновление центроидов; 1–4 кластера) → устойчивые метки
  `Спикер 1..N`. Хранение: `speaker_profiles` (план, миграция БД, docs/03 §5.4) или
  `embeddings` с `ownerType="speaker"`.
- **«Мой голос»:** запись образца в настройках (`SttSettings.myVoiceSampleRecorded`;
  `AiHubRepository` — план `recordVoiceSample()`), 5–15 с речи владельца → embedding-эталон
  в `speaker_profiles` (шифровано/в приложении). При диаризации сегмент с косинусной близостью
  к эталону ≥ порога (например 0.75, калибруется) получает `SpeakerLabel("Вы"/имя владельца,
  SpeakerRole.USER)`; остальные — `CONTACT`/`OTHER`. Ручное переименование в UI
  (`PulseRepository.renameSpeaker(recordingId, from, to)` → `TranscriptDao.renameSpeaker`).
- `SttProvider.diarize(segments): List<TranscriptSegment>` — пост-обработка: назначить
  `SpeakerLabel` сегментам, у которых он ещё `OTHER`/пустой; вызывается пайплайном после
  распознавания (mock уже меняет каждого второго на `Спикер 2`/`CONTACT`).

## 6. Piper TTS через `sherpa-onnx` — (план)

Целевой модуль `:core:engine-sherpa`, класс `SherpaTtsProvider : TtsProvider`. Голоса —
`AiFixtures.piperCatalog` (5 шт., фильтр `piperCatalog(lang, quality)`):

| id | name | lang | quality | sizeMb | sampleRate |
|---|---|---|---|---|---|
| `ru_irina_medium` | Ирина | ru | medium | 63 | 22050 |
| `ru_dmitri_medium` | Дмитрий | ru | medium | 60 | 22050 |
| `ru_denis_high` | Денис | ru | high | 108 | 22050 |
| `en_amy_medium` | Amy | en | medium | 63 | 22050 |
| `en_lessac_high` | Lessac | en | high | 109 | 22050 |

### 6.1. Состав голоса

Каталог Piper (`rhasspy/piper-voices` / зеркало `sherpa-onnx` TTS-моделей): `ru_RU-*/en_US-*`
с файлами `model.onnx` (или `*.onnx`), `tokens.txt`, `espeak-ng-data/` (при фонемизации через
espeak-ng), опционально `*.onnx.json` (sample_rate, phoneme_type и др.). Каталог в приложении
строить по индексу голосов (например `voices.json` в assets, со ссылками на файлы и sha256),
фильтровать по `lang`/`quality`; превью — `TtsProvider.preview(voice)` (короткая фраза
«Привет! Я Potsy…», `AudioChunk(isLast=true)`), воспроизведение через `AudioTrack`/
`MediaPlayer`. Путь установки: `files/models/piper/<voiceId>/` (как в моке).

### 6.2. Синтез

- `synthesize(text, voice, speed)` — `OfflineTts` (sherpa-onnx): `model.onnx`, `tokens.txt`,
  `dataDir` (espeak-ng-data), `numThreads` (2–4), `speed = speed`; `sampleRate` из модели.
  Разбивать длинный текст на фразы (≤ 200–300 символов) по знакам препинания, вставлять
  паузы (`TtsSettings.pauseMs`, по умолчанию 150 мс), синтезировать последовательно,
  отдавать PCM 16-bit LE чанками ~2048–4096 сэмплов с нарастающим `sequence`, `isLast=true`
  на последнем; потоково (первый чанк — по готовности первой фразы, не ждать весь текст).
- **Мультиспикер:** если модель `model.onnx` поддерживает `speaker_id` (config
  `num_speakers > 1`) — параметр `speakerId` (по умолчанию 0) в настройках голоса; для
  диалоговых сценариев (секретарь/агент) — разные `speaker_id`/голоса на роль.
- Удаление голоса — удалить папку, вычистить `InstalledModel`/`model_configs`.
- `TtsSettings.engine == OPENAI_CLOUD` или `cloudFallback` → `OpenAiTtsProvider` (§3.5).
- Опционально системный `android.speech.tts.TextToSpeech` — fallback, если Piper-голос не
  установлен (не обязателен).

## 7. Файлы моделей, реестр и состояния

- Каталог: `context.filesDir/models/{litert,gigaam,piper}/...` (в mock-путях —
  `/data/user/0/com.potslab.potsy.demo/files/models/...`).
- Реестр установленных: `ModelCatalogRepository.installedModels()`; персистентность — таблица
  `model_configs` (`id`, `layer`, `name`, `modelId`, `providerId`, `baseUrl`, `installed`,
  `active`, `sizeMb`, `configJson`, `updatedAt`, docs/03 §3.6). В `model_configs` **нет**
  apiKey: секреты — только `SafeStorage` (docs/09 §3).
- Одна активная модель на слой (`active=true`) для main-LLM/STT/TTS/embeddings; фоновая LLM
  может быть отдельной (`backgroundLlmConfig`).
- Прогресс/пауза/удаление: `downloadStates(): Flow<Map<String, ModelDownloadState>>` (реальное
  состояние, не только локальный flow конкретной загрузки); `pauseDownload(modelId)`.
- Дисковый кэш: при удалении модели чистить и `*.part`.

## 8. Экспорт и импорт конфигурации провайдеров (без ключей)

Реализовано в `android/core/security/.../ConfigExporter.kt` и `SecretRedactor.kt`:

```kotlin
@Serializable data class ExportedProvider(id, name, baseUrl, headers, timeoutSec, enabled)  // apiKey отсутствует
@Serializable data class ExportedConfig(version = 1, exportedAt, routingPolicy: RoutingPolicy,
                                        providers: List<ExportedProvider>, privacy: PrivacySettings?)
class ConfigExporter(redactor: SecretRedactor = SecretRedactor.Default) {
    fun export(providers, routingPolicy, privacy, exportedAt): String
    fun parse(text: String): ExportedConfig
}
```

- `export(...)`: провайдеры прогоняются через `SecretRedactor.redactProvider` (копия с
  `apiKey=""` и отредактированными заголовками), `baseUrl` — через `redact(...)` (ключи в
  query/baseUrl не утекают), итоговый JSON — ещё раз через `redact(...)`;
  `ExportedConfig.version = EXPORT_VERSION = 1`.
- `parse(text)`: тот же `Json { prettyPrint=true, encodeDefaults=true, explicitNulls=false }`
  (строгий к неизвестным ключам — как в `ConfigExporter`); импорт создаёт `OpenAiProvider` с **пустым**
  `apiKey` — пользователь вводит ключи заново (в `SafeStorage`). Конфликт `id` — обновить
  запись/спросить; `headers` из импорта применить только после redact-проверки (значения
  `[REDACTED]` не записывать).
- Формат (пример):
```json
{
  "version": 1,
  "exportedAt": 1766314800000,
  "routingPolicy": { "profile": "HYBRID", "allowCloud": true, "fallbackToCloud": false, "cloudProviderId": "openai" },
  "providers": [
    { "id": "lmstudio", "name": "LM Studio (локально)", "baseUrl": "http://192.168.1.10:1234/v1",
      "headers": {}, "timeoutSec": 30, "enabled": true }
  ],
  "privacy": {
    "airGap": false, "encryptDatabase": true, "autoDeleteAudioDays": 30,
    "shareDiagnostics": false, "allowCloudFallback": false,
    "batteryOptimizationExempt": false, "localMcpServerEnabled": true, "localMcpPort": 8765
  }
}
```
(В реальном DTO поле `privacy` — `PrivacySettings` целиком; JSON-ключи — ровно имена полей
`PrivacySettings`, `explicitNulls=false` опускает `null`; `privacy` может быть `null`.)
- Экспорт в файл — через SAF (`ACTION_CREATE_DOCUMENT`, `application/json`),
  импорт — `ACTION_OPEN_DOCUMENT`; размер файла ограничить (например 256 КБ), ошибки
  парсинга показывать пользователю.
- Тест `SecurityTest` (2 теста) уже проверяет экспорт/redaction; расширить round-trip
  тестом (`export → parse → export`, ключей нет).

## 9. Тест-план по AI-провайдерам (без платных вызовов)

Факт на HEAD: в `:core:engine-openai/src/test` 8 файлов (7 тестовых классов + `TestSupport`),
62 `@Test` (`OpenAiCompatibleClientTest`, `OpenAiLlmProviderTest`, `OpenAiEmbeddingProviderTest`,
`OpenAiSttProviderTest`, `OpenAiTtsProviderTest`, `OpenAiRedirectTest`, `NetworkGateTest`) —
MockWebServer/фейковые адаптеры, без реальных вызовов провайдеров.
Ниже — общий тест-план (часть выполнена E1, остальное — по мере подключения движков).

1. **Контрактные тесты адаптеров на MockWebServer** (план): SSE-чанки (обычный ответ, tool
   call по частям, `[DONE]`, обрыв, 401/429/500, таймаут), `/v1/models`, `/v1/embeddings`,
   multipart `/v1/audio/transcriptions`, бинарный `/v1/audio/speech`; проверка заголовков
   (`Authorization`, кастомные), ретраев нет/есть, отмены flow.
2. **Air-Gap**: при `airGap=true`/`AIR_GAP` ни один адаптер не делает сетевой вызов; в
   `network_log` — запись с `blockedByAirGap=true` (docs/09 §2).
3. **Файлы моделей**: загрузка с `Range` (206) и докачкой, проверка SHA-256 (успех/провал),
   пауза/продолжение, удаление, недостаток места; SAF-импорт.
4. **Локальные движки**: `LiteRtLlmProvider` — на реальной `.litertlm` модели небольшого
   размера (или инструментальная проверка наличия/загрузки) без сети; `SherpaSttProvider` —
   на коротком WAV/Opus (фикстура в `androidTest/assets`) проверить непустой текст;
   `SherpaTtsProvider` — превью даёт непустой PCM с `sampleRate` голоса.
5. **Конфиги**: `ConfigExporter` round-trip, ключи не появляются в экспорте даже если
   переданы в `apiKey`/`headers`/`baseUrl`.
6. **Бенчмарк**: `BenchmarkResult` заполняется; при отсутствии модели — понятная ошибка.
7. Гейты: `./gradlew :core:engine-...:testDebugUnitTest` (или общий `testDemoDebugUnitTest`),
   `assembleProdDebug`. API-ключи/токены в тестах — фиктивные строки в `SafeStorage`/моках.

## 10. Список целевых классов (план) и соответствие контрактам

| Контракт | Prod-биндинг на HEAD | Реализация/цель | Модуль |
|---|---|---|---|
| `LlmProvider` | `ProdLlmProvider` → `OpenAiLlmProvider` (E1) + `ProdAiStore` (E2) | `LiteRtLlmProvider` (+`RoutingLlmProvider`) — план | `:core:engine-openai` ✅, `:core:engine-litert` (план) |
| `EmbeddingProvider` | `ProdEmbeddingProvider` → `OpenAiEmbeddingProvider` (E1) | `LocalOnnxEmbeddingProvider` — план | `:core:engine-openai` ✅, `:core:engine-litert`/`onnx` (план) |
| `SttProvider` | `ProdSttProvider` → `OpenAiSttProvider` (E1) | `SherpaSttProvider` (GigaAM) — план | `:core:engine-openai` ✅, `:core:engine-sherpa` (план) |
| `TtsProvider` | `ProdTtsProvider` → `OpenAiTtsProvider` (E1) | `SherpaTtsProvider` (Piper) — план | `:core:engine-openai` ✅, `:core:engine-sherpa` (план) |
| `ModelCatalogRepository` | `ProdModelCatalogRepository` (`/v1/models` через `LlmProvider`; остальное — seed из `ProdSeed`) | `DefaultModelCatalogRepository` (+`HfClient`, `ModelDownloader`, `ModelRegistry`) — план | `:core:models` (план) |
| — (сеть) | — | `NetworkGate` + `RoomNetworkLogSink` (`NetworkLogSink`, ротация `network_log` до 1000 записей) + `BlockedByAirGapException` — реализовано (E1/E2) | `:core:engine-openai` ✅ |

На `51ca321` `OpenAi*Provider` предоставляются `EngineOpenAiModule`, обёрнуты
`Prod*Provider` из `:core:prod-support` и связаны с контрактами в `ProdBindingsModule`;
конфиги — `ProdAiStore` (DataStore + `SafeStorage`). Реальные вызовы провайдеров в
разработке/тестах не выполняются (правило владельца). В `demo` продолжает работать
`MockContractsModule`. Требования к публичным именам: пока контракт реализует интерфейс из
`:core:contracts`, имя класса может быть любым; если меняются контракты — сначала правка
`:core:contracts` + `:core:mock` + тесты + docs.
