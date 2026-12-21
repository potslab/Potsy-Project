# AGENTS.md — правила работы в Potsy-Project

Этот файл — контракт для всех агентов (Archi, Kodi, Tesla, Joni, Linus, Pifiya и др.), которые
меняют репозиторий. Прочитай `docs/01_ARCHITECTURE.md` и `docs/11_IMPLEMENTATION_PLAN.md` до
любых правок.

## Карта репозитория

- `android/` — нативное Android-приложение. Модули: `:app`, `:core:model`, `:core:common`,
  `:core:contracts`, `:core:designsystem`, `:core:security`, `:core:database`, `:core:mock`,
  `:feature:pulse`, `:feature:core-agent`, `:feature:stickers`, `:feature:vault`,
  `:feature:ai-hub`, `:feature:companion`, `:feature:telephony`, `:feature:settings`.
- `firmware/` — ESP32-S3 прошивка (ESP-IDF + PlatformIO) для `xiaozhi-cube-154` (кубик) и
  `zhengchen-154`. База — форк CoPots/HerPots; см. `firmware/NOTICE.md` и `firmware/LICENSE`.
- `docs/` — спецификации. Код и документация обязаны совпадать: имена классов, путей, UUID,
  таблиц и эндпоинтов.
- `scripts/` — сборка и публикация.

## Обязательные правила

1. **UI зависит только от `:core:contracts` и `:core:model`.** Никаких импортов SDK
   (`sherpa-onnx`, `litertlm`, Ktor, SIP, BLE-стеков) в feature-модулях и `:app`.
   `demo` flavor биндит `:core:mock`; `prod` — production-реализации (заглушки кидают
   `NotImplementedError` с ссылкой на контракт, пока движок не подключён).
2. **Цвета и размеры — только из токенов `:core:designsystem`.** Захардкоженные hex/размеры
   в экранах запрещены.
3. **Никаких пустых экранов «TODO / Coming soon».** Каждый экран работает на богатых
   фикстурах через `StateFlow`.
4. **Навигация — Spatial Deck + Morphing Command Dock**, не стандартный Material BottomNavigation.
5. **Новые зависимости** — только через `android/gradle/libs.versions.toml` (version catalog).
6. **Секреты** не коммитятся: API-ключи только в `:core:security` (Android Keystore / шифрованный
   стор). В логах и экспорте конфигов ключи вырезаются.
7. **Права и приватность**: любое исходящее облачное действие проходит через профиль
   маршрутизации и режим Air-Gap; звонки и изменяющие действия требуют подтверждения.
8. **Firmware**: сохранять атрибуцию GPL/MIT, не удалять `NOTICE.md`/`LICENSE`. Не менять
   распиновку плат без записи в `docs/08_ESP32_S3_BLE_SPEC.md`.
9. **Прошивка не запускает ничего на хосте от имени пользователя** без явной команды владельца
   (в т.ч. не прошивать платы, если они подключены, без разрешения).

## Команды проверки (гейты)

Android:

```bash
cd android
./gradlew assembleDemoDebug
./gradlew testDemoDebugUnitTest
```

Успех: `BUILD SUCCESSFUL`, APK существует в
`android/app/build/outputs/apk/demo/debug/app-demo-debug.apk`.

Прошивка (не требует платы):

```bash
cd firmware/sdk/firmware/esp32
pio run -e xiaozhi-cube-154
pio run -e zhengchen-154
```

Успех: обе сборки `SUCCESS`; в отчёте — RAM/Flash и пути `firmware.bin`.

Хост-тесты ядра прошивки:

```bash
cd firmware/sdk/firmware
cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Release
cmake --build build/host -j8
./build/host/hg_core_tests
```

## Среда сборки (хост al)

- JDK 17 (`/usr/lib/jvm/default`), Gradle wrapper 9.3.1 (кэширован), AGP 9.1.1,
  Kotlin 2.2.10, Compose BOM, Hilt + KSP, Room 2.8.x, compileSdk 36, minSdk 26.
- Android SDK: `/home/al/Android/Sdk` (`platforms/android-36`, `build-tools/36.0.0`).
  `android/local.properties`: `sdk.dir=/home/al/Android/Sdk` (не коммитится).
- PlatformIO Core: `/home/al/.local/bin/pio`; платформа `platformio/espressif32@8.0.0`
  закреплена в `platformio.ini`; `managed_components` подтягиваются component manager'ом.
- Эмулятор: AVD `pots_test` и др., `/dev/kvm` доступен — можно проверять UI скриншотами.
- GitHub: `gh` залогинен под `potslab`; репозиторий `potslab/Potsy-Project`.

## Железо (кратко; полно — `docs/08_ESP32_S3_BLE_SPEC.md`)

| | Кубик `xiaozhi-cube-154` | Zhengchen `zhengchen-154` |
|---|---|---|
| Порт прошивки | `/dev/ttyACM0` (native USB-JTAG), автосброс | `/dev/ttyUSB0` (CH340), только ручной BOOT+RST, `--before no_reset` |
| Кнопки | BOOT=GPIO0, VOL+=GPIO40, VOL−=GPIO39 | BOOT=GPIO0, VOL+=GPIO10, VOL−=GPIO39 |
| Экран | ST7789 240×240, MOSI=10 SCLK=9 CS=14 DC=8 RST=18 BL=13 | SDA=41 SCL=42 DC=40 CS=21 RST=45 BL=20 (swap_xy, mirror_y, gap_x=80) |
| Аудио | I2S mic WS=4 SCK=5 DIN=6; spk BCLK=15 LRCK=16 DOUT=7 | то же по коду boards (проверять в firmware) |
| Питание | latch GPIO21, charge GPIO38, batt ADC GPIO17 | latch GPIO2, charge GPIO9, batt ADC GPIO8 |
| BLE | NimBLE, LE SC only | NimBLE включается в этой поставке |

Прошивка zhengchen шьётся merged-образом с `0x0` (таблица разделов может отличаться от кубика).
Не использовать `--before default_reset` на zhengchen — не сработает.

## Kanban

Доска проекта: **`potsy`** (`hermes kanban --board potsy list`). Задачи создаёт Archi;
исполнители — `kodi` (Android-код), `tesla` (прошивка), `pifiya` (исследования/документация),
`linus` (независимое ревью). Каждая задача — один проверяемый результат; в отчёте: статус,
артефакты/коммиты, вывод гейтов, открытые вопросы.
