# 02 — Дизайн-система Potsy (OLED + Micro-Neon, 2026)

Дизайн-система живёт в `android/core/designsystem` (пакет
`com.potslab.potsy.core.designsystem`). Экраны **не** используют hex-цвета и размеры напрямую —
только токены и компоненты этого модуля. База Material 3 используется только для
`MaterialTheme`/`Surface`/`Text`; визуальный язык — собственный.

## 1. Принципы

1. **True Depth на OLED**: почти чёрный фон (`VoidBlack`) экономит батарею и даёт глубину;
   поверхности — приподнятые полупрозрачные стеклянные слои с тонкой неоновой гранью.
2. **Дозированный неон**: цвет — только как смысловой акцент (состояние, действие, фокус),
   площадь свечения минимальна. Никаких заливок ярким цветом на большие площади.
3. **Живой центр — аватар**: главный герой интерфейса — 3D-облако частиц; остальной UI
   обслуживает его и диалог с агентом.
4. **Кинетика вместо статики**: переходы — морфинг, параллакс, shared-element, дыхание
   акцентов; при `Reduced Motion` — статичные мягкие состояния.
5. **Thumb-zone**: все основные действия — в нижней половине экрана (док, свайпы, PTT).

## 2. Токены (`theme/`)

### 2.1. Цвет (`PotsyColors.kt`, `@Immutable data class PotsyColors`)

| Токен | HEX | Назначение |
|---|---|---|
| `VoidBlack` | `#04050A` | основной OLED-фон |
| `ObsidianSurface` | `#0B0D16` | базовые поверхности |
| `GlassElevated` | `#111424` (alpha 0.58–0.72) | стеклянные карточки/док |
| `GlassStroke` | `#FFFFFF` alpha 0.08–0.14 | верхняя грань стекла |
| `NeonCyan` | `#36F5FF` | агент, ввод, фокус, чтение/поиск |
| `NeonViolet` | `#9D6BFF` | мышление LLM, память, граф Obsidian |
| `NeonPulseMagenta` | `#FF3F9E` | запись REC, важный триггер, звонок |
| `NeonMint` | `#2DFFB2` | подтверждено, локально/офлайн, ESP32 linked |
| `NeonAmber` | `#FFBC42` | ожидание подтверждения, облачный запрос |
| `TextPrimary` | `#F2F6FF` | основной текст |
| `TextSecondary` | `#9AA6C2` | вторичный текст |
| `TextMuted` | `#7682A0` | приглушённый текст; контраст ≥ 4.5:1 на `VoidBlack`/`ObsidianSurface`/`GlassElevated` (WCAG), допустим для подписей и таймкодов |
| `Danger` | `#FF5A6E` | ошибки/удаление |
| `GradientAgent` | Cyan→Violet | градиент агента/обводок |
| `GradientRec` | Magenta→Amber | запись/тревога |

Семантические акценты по `AvatarState`: IDLE — Cyan/Violet, LISTENING — Cyan/Mint,
THINKING — Violet, SPEAKING — Cyan/Mint, AMBIENT_REC — Magenta, CALL_ACTIVE — Magenta/Amber,
OFFLINE_ERROR — Muted/Danger.

### 2.2. Типографика (`PotsyTypography.kt`)
- Display/Heading — выразительный гротеск (Unbounded/Space Grotesk, если шрифты положены в
  `res/font`; иначе `FontFamily.SansSerif` с увеличенным tracking и weight). Кинетика: лёгкое
  «дыхание» `letterSpacing`/`fontWeight` при смене состояния (анимация 400–600 мс, отключается
  при Reduced Motion).
- Body — Inter/Sans, 14–16sp, lineHeight 1.35.
- Mono — JetBrains Mono / `FontFamily.Monospace` для таймкодов, трейсов инструментов, tok/s,
  BLE-метрик, hash.
- Стили: `displayLarge`, `headlineMedium`, `titleMedium`, `bodyLarge`, `bodyMedium`,
  `labelLarge`, `monoSmall`, `monoMicro`, `hudLabel`.

### 2.3. Размеры/формы (`PotsyDimens.kt`, `PotsyShapes.kt`)
- Spacing: `xs=4, sm=8, md=12, lg=16, xl=24, xxl=32`; радиусы: `sm=12, md=18, lg=24, pill=999`.
- Стеклянная карточка: радиус 24dp, padding 16dp, blur/refraction (Android 12+ RenderEffect
  или полупрозрачный градиент-фолбэк), градиентная обводка 1dp, мягкая тень-свечение.
  Фон (`GlassElevated`, alpha 0.58–0.72) заполняет всю площадь внутри обводки независимо от
  ширины контента: внутренняя поверхность не обрывается «швом» по ширине текста/кнопок
  (`GlassCard`/`NeonReactiveBorder` обязаны передавать min-констрейнты или `fillMaxWidth`).
- Touch target ≥ 48dp; safe area через `WindowInsets`.

## 3. `PotsyParticleAvatar` — 3D-облако частиц

Файлы: `avatar/PotsyParticleAvatar.kt`, `avatar/ParticleEngine.kt`, `avatar/AvatarShapes.kt`,
`avatar/AvatarShader.kt` (AGSL строка), `avatar/ParticleBudget.kt`.

```kotlin
@Composable
fun PotsyParticleAvatar(
    state: AvatarState,
    modifier: Modifier = Modifier,
    levels: Flow<AudioLevel>? = null,          // реальные/симулированные FFT-полосы
    simulateAudio: Boolean = false,             // встроенный Audio Reactivity Simulator
    particleCount: Int = ParticleBudget.auto(), // 1200..3500 адаптивно
    reducedMotion: Boolean = isSystemReducedMotion(),
    onInteract: (() -> Unit)? = null,
)
```

### 3.1. Математика форм (нормированные координаты −1..1, morph пружиной)
| Состояние | Форма | Формула/идея |
|---|---|---|
| `IDLE` | сфера / спираль Фибоначчи | `r=1`, `phi = i * goldenAngle`, `y = 1 - 2(i+0.5)/N`, медленное орбитальное вращение, редкие импульсы радиусом |
| `LISTENING` | воронка, втягивающаяся внутрь | `r = 1 - 0.55 * (1 - |y|)`, закрутка по спирали, реакция на low/mid/high: амплитуда тянет к центру и гонит волну по `y` |
| `THINKING` | икосаэдр/тор-узел Лиссажу | вершины икосаэдра + точки на рёбрах/поверхности; вращение по двум осям; «синаптические» дуги между случайными узлами |
| `SPEAKING` | гармонический резонансный шар | сферические гармоники `Y_l^m(theta,phi)` (l=2..4), пульсация от выходного аудиопотока TTS |
| `AMBIENT_REC` | компактное дышащее кольцо-гало | тор `majorR=0.78, minorR=0.12`, маджента-акцент, медленное дыхание |
| `CALL_ACTIVE` | двойное кольцо/ядро сигнала | два тора + центральное ядро, волновые фронты наружу от амплитуды |
| `OFFLINE_ERROR` | рассеянное дрейфующее облако | случайное облако с шумом, приглушённые цвета, деликатный возврат |

Кольцевые формы (`AMBIENT_REC`, `CALL_ACTIVE`) в проекции обязаны читаться как кольцо/двойное
кольцо: плоскость кольца обращена к камере (базовый наклон сцены ≥ ~55° вокруг X либо ось
кольца по Z). Взгляд вдоль оси тора вырождает кольцо в горизонтальную полосу (дефект J1 в
`CALL_ACTIVE`).

Между состояниями — интерполяция позиций целевых форм (критически задемпфированная пружина
или curl-noise морфинг, скорость 2.5–5 с⁻¹), чтобы переход читался как «перетекание».

### 3.2. Рендер
- Проекция 3D→2D: перспектива `scale = fov / (fov + z)`, вращение матрицами по осям X/Y
  (инерция от drag), depth-sorting по z (частицы рисуются в Canvas через
  `drawCircle`/`drawPoints`; при производительности — батчи `drawPoints`).
- Depth-of-field: дальние частицы меньше и прозрачнее; свечение — AGSL `RuntimeShader`
  (`RenderEffect.createRuntimeShaderEffect` на Android 13+, API 33) с радиальным glow + additive
  blend; фолбэк на Android 10–12 (API 26–32) — полупрозрачные большие круги/радиальные градиенты.
- Audio reactivity: `AudioLevel(rms, low, mid, high)` из `AudioLevelBus` или симулятора
  (плавный шум + синусоиды, обновление ≤ 30 Гц); влияет на радиус/скорость/цветовой сдвиг.
- Интерактивность: касание/drag — частицы слегка отталкиваются/поворачивают сцену по инерции;
  `onInteract` для haptic.
- Бюджет: авто-выбор количества частиц по RAM/уровню батареи и `Animator duration scale`
  (High 3000, Medium 1800, Low 1200); в фоне/при низком заряде — меньше; обновление
  `withFrameNanos`, цель 60–120 FPS. `Reduced Motion` — статичный кадр (частицы без
  постоянной анимации, только плавное изменение при смене состояния).

## 4. `NeonReactiveBorder`
`components/NeonReactiveBorder.kt`: обводка 1–1.5dp с градиентом Cyan→Violet, вращающимся
вокруг элемента (или следующим за точкой касания/свайпа), мягкое внешнее свечение; настройки
`colors`, `shape`, `active: Boolean`, `pointer: Offset?`. Применяется к фокусному полю ввода,
активной карточке, стикеру, кнопке PTT, узлу трейса, выбранной настройке. Для
`Reduced Motion` — статичный градиент.

## 5. Компоненты (список и ответственность)
| Компонент | Файл | Назначение |
|---|---|---|
| `PotsyTheme` | `theme/PotsyTheme.kt` | провайдер цветов/типографики/размеров, `LocalPotsyColors`, `LocalReducedMotion` |
| `PotsyBackground` | `components/PotsyBackground.kt` | фон VoidBlack + мягкие неоновые пятна/сетка, параллакс от пространства |
| `GlassCard` | `components/GlassCard.kt` | стеклянная карточка с градиентной гранью и blur/фолбэком |
| `NeonReactiveBorder` | `components/NeonReactiveBorder.kt` | реактивная неоновая обводка |
| `PotsyParticleAvatar` | `avatar/PotsyParticleAvatar.kt` | 3D-аватар (раздел 3) |
| `MorphingCommandDock` | `components/MorphingCommandDock.kt` | парящая капсула внизу: центральная PTT + раскрытие в полукруг/каскад из 5 пространств (Pulse, Core, Stickers, Vault, Link) |
| `SpatialDeck` | `components/SpatialDeck.kt` | горизонтальный свайп между пространствами: параллакс, наклон (`cameraDistance`, `rotationY`, `scale`), морфинг фона, перелёт аватара (hero → mini-орбита в шапке) |
| `NeonTabRow` | `components/NeonTabRow.kt` | вкладки с неоновым бегунком (Саммари/Транскрипт/Стикеры, секции AI Hub) |
| `HudStatusBar` | `components/HudStatusBar.kt` | верхний HUD: ESP32 статус/батарея, REC, LOCAL/HYBRID/CLOUD, кнопка настроек |
| `AudioWaveform` | `components/AudioWaveform.kt` | waveform-плеер/мини-спектр с перемоткой и подсветкой спикера |
| `SignalRing` | `components/SignalRing.kt` | кольцо статуса связи/записи/звонка |
| `AudioReactiveSimulator` | `components/AudioReactiveSimulator.kt` | демо-панель/переключатель симуляции речи для аватара (`IDLE→LISTENING→THINKING→SPEAKING`) |
| `PotsyHaptics` | `components/PotsyHaptics.kt` | тактильная отдача: смена состояния аватара, подтверждение стикера, свайп пространства, удержание PTT (`HapticFeedbackType`/`VibrationEffect`) |
| `MarkdownLite` | `components/MarkdownLite.kt` | облегчённый рендер Markdown: заголовки, списки, чекбоксы, код, `[[wikilinks]]` (кликабельные), frontmatter-блок |
| `PotsyControls` | `components/PotsyControls.kt` | набор атомарных контролов HUD-стиля: `PotsyButton`, `PotsyChip`, `PotsyBadge`, `PotsyToggle`, `PotsySwitchRow`, `PotsyTextField`, `PotsySliderRow`, `PotsyProgress`, `PotsyOptionRow`, `PotsySectionHeader`, `PotsyDivider`, `PotsyMetaLine`, `PotsyPanel`, `PotsyWrapRow` |
| `PotsyGlyphs` | `components/PotsyGlyphs.kt` | собственный набор глифов (`enum PotsyGlyph`, рисуются на Canvas, без сторонних icon-библиотек) для пространств `PotsySpace` и кнопок |

## 6. Навигация и переходы

- **Spatial Deck**: 5 пространств: `PULSE → CORE → STICKERS → VAULT → LINK` (свайп влево/вправо,
  `HorizontalPager` с кастомной трансформацией: `pageOffset` → `rotationY = ±8° * offset`,
  `scale = 1 - 0.06 * |offset|`, параллакс фона 0.3, затухание неона на краях). Стартовое
  пространство — `CORE` (аватар в центре). У `CORE` аватар большой (hero, верхняя половина);
  на остальных пространствах — мини-версия в шапке (`MiniParticleAvatar`) с shared-element
  перелётом через `AnimatedContent`/`SharedTransitionLayout`.
- **Morphing Command Dock**: нижняя парящая капсула (blur + неоновая грань): кнопка PTT по
  центру (удержание — запись, тап — голосовой режим), по бокам — иконки текущего пространства
  и раскрытия. Тап/свайп вверх/долгое нажатие раскрывает веер из 5 пунктов с подписями и
  неоновыми контурами; выбор — haptic + морфинг фона. Все действия в thumb-zone.
- **Overlay-экраны** (детали записи, активный звонок, предпросмотр звонка, граф Vault,
  AI Hub) открываются Container Morph: стеклянная поверхность раскрывается из карточки,
  край светится, аватар сжимается в мини-орбиту.
- Возврат — системный back/свайп от края, анимация обратная.
- Никакого стандартного `NavigationBar`/`BottomNavigation`.

## 7. Доступность и адаптация
- `Reduced Motion` (настройка системы `Settings.Global.ANIMATOR_DURATION_SCALE == 0` или
  переключатель в приложении): аватар статичен, обводки статичны, переходы — fade 150 мс.
- Контраст текста ≥ 4.5:1 на `ObsidianSurface`; неон не используется для длинного текста.
- Все иконки/кнопки имеют `contentDescription`; поддержка `fontScale` до 1.3 без обрезки
  критичных элементов; минимальная зона нажатия 48dp.
- Адаптация к размерам: компактные телефоны (360dp) и большие (412–430dp); ландшафт — стек
  без потери доступа к доку; на планшетах — максимум 720dp ширины контента.
- Энергосбережение: снижение частиц при `PowerSaveMode`/заряде < 20%, пауза анимаций в фоне
  (`Lifecycle.State`), blur только на Android 12+.

## 8. Визуальные требования к экранам (кратко)
- **Core**: hero-аватар, баблы чата (стекло, источник `LOCAL • LiteRT` мятный / `CLOUD • OpenAI`
  янтарный), сворачиваемый трейс инструментов (моно-шрифт, импульсы, время, JSON), карточки
  артефактов и предпросмотра звонка, чипы контекста, переключатель профиля маршрутизации.
- **Pulse**: HUD, карусель виджетов (Итоги дня, Новые стикеры, Держу слово, Фраза дня), лента
  стикеров со свайпами, хронологическая лента записей с мини-спектром/тегами/источником.
- **Stickers**: наклонённые стеклянные карточки, цвет по типу, confidence, фильтры, архив.
- **Vault**: дерево, MD-просмотр/редактор, граф (узлы-частицы, неоновые рёбра), поиск с
  подсветкой сниппетов.
- **AI Hub**: карточки слоёв (LLM/Embeddings/STT/TTS), прогресс-бары, тест-кнопки, каталоги.
- **Companion**: превью экрана устройства (часы/аватар/баблы/батарея/буфер/версия), карта
  кнопок, OTA.
- **Telephony**: режимы A/B/C, предпросмотр звонка (кому, номер, цель, разрешённые данные,
  лимит времени, выбор TTS/STT), активный звонок (аватар CALL_ACTIVE,
  живой транскрипт с ролями), «Занят», журнал, расписание, секретарь-уведомления.
- **Settings**: матрица разрешений (сегментированные переключатели уровней), MCP-серверы,
  приватность/Air-Gap, батарея.

### 8.1. Инварианты экранов (проверяются на дизайн-ревью)

- Никаких служебных/отладочных строк в UI: `NotImplementedError`, «в prod», имена сборок и
  движков, внутренние подсказки вроде «PTT в доке: запись → thinking → speaking». Вместо них —
  пользовательские формулировки и нейтральный статус временной недоступности.
- Прокручиваемый контент не заезжает под HUD/статус-бар без скрима: под HUD — градиентная
  подложка или плотное стекло; контент клипуется по верхнему `WindowInsets`.
- Размеры и отступы в `feature/*` и `:app` — только токены `PotsyDimens`/`PotsyShapes` (raw `.dp`
  в экранах запрещён так же, как hex-цвета).
- Системные иконки статус-бара/навигации светлые (`SystemBarStyle.dark`) независимо от
  системной темы: приложение всегда тёмное.
- Основные CTA (подтвердить звонок, принять стикер, отправить) — в нижней половине экрана
  (thumb-zone); в оверлеях — нижняя панель/шторка, а не середина экрана.
- Читаемый текст на `ObsidianSurface`/`GlassElevated` — контраст ≥ 4.5:1 (§7). `TextMuted`
  поднят до `#7682A0`, поэтому годится и для подписей; для ключевых состояний по-прежнему
  использовать `TextSecondary`/семантические акценты.
