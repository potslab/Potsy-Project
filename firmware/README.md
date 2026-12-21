# Potsy — прошивка устройства (Potsy Link v1)

Прошивка ESP32-S3 кубика Potsy: экраны Idle/Agent/Stickers/Call/Menu, кнопочная
модель TALK/UP/DOWN, PTT-аудио (Opus 16 кГц) и BLE-протокол **Potsy Link** к
телефону с приложением Pots. Полная спецификация —
`docs/08_ESP32_S3_BLE_SPEC.md` (корень репозитория).

`firmware/` — форк CoPots/HerPots (ESP-IDF + PlatformIO); атрибуция и лицензия
сохранены (`NOTICE.md`, `LICENSE`). `managed_components/` в репозиторий не входит:
его восстанавливает менеджер компонентов.

## Платы

| Плата | env | Особенности |
|---|---|---|
| `xiaozhi-cube-154` | `xiaozhi-cube-154` | 1.54" ST7789 240×240, native USB-JTAG `/dev/ttyACM0`, автосброс |
| `zhengchen-154` | `zhengchen-154` | 1.54" ST7789 240×240, CH340 `/dev/ttyUSB0`, **только ручной BOOT+RST**, `--before no_reset` |

Обе платы: ESP32-S3-N16R8 (16 МБ flash, 8 МБ OPI PSRAM), I2S-микрофон и
I2S-усилитель, кнопки BOOT/VOL+/VOL−, latch питания, NimBLE (LE Secure
Connections only).

## Экраны (240×240)

- **Idle** (стартовый) — время/дата (из `TIME_SYNC`/`UI_STATE` или uptime),
  маскот Потсик по `avatar`, статус-бар BLE (`LINKED`/`OFFLINE`) + батарея.
- **Agent** — баблы чата (`user`/`agent`, источник `LOCAL`/`CLOUD`), статус
  инструментов, спектр записи при PTT.
- **Stickers** — цветная карточка по типу (`CALL_DRAFT`, `TASK`, …), confidence,
  подсказки `TALK=OK • 2x=NO`.
- **Call** — входящий/активный/завершён, caller + summary, длительность, живой
  транскрипт.
- **Menu** — яркость (1–5), звук (0–5), язык EN/RU, «О прошивке», «Забыть
  телефон»/«Привязать телефон», «Сброс настроек». Всё в NVS.

Без телефона работает офлайн-демо: бейдж `OFFLINE`, навигация/меню/часы/демо-баблы
доступны, PTT-удержание показывает «Нет связи с телефоном».

## Кнопки

`TALK` = GPIO0 (BOOT), `UP` = GPIO40 (кубик) / GPIO10 (zheng), `DOWN` = GPIO39.
Жесты: CLICK (< 400 мс), DOUBLE (< 350 мс между), LONG (≥ 1200 мс), HOLD
(PTT: старт через 150 мс, стоп по отпусканию).

| Экран | TALK | UP | DOWN |
|---|---|---|---|
| Idle | hold — PTT; click — Agent; double — цикл экранов | предыдущий экран | следующий экран; long — громкость |
| Agent | hold — PTT; double — Idle | вверх по сообщениям | вниз по сообщениям |
| Stickers | click — принять; double — отклонить; long — Menu | предыдущий стикер | следующий стикер |
| Call (входящий) | click — ответить; long — отклонить | — | — |
| Call (активный) | hold — говорить; double — завершить; click — перехват | спикер вкл/выкл | mute |
| Menu | click — выбрать | вверх | вниз; long — назад/выход |

При связанном телефоне локальные нажатия дублируются в `CTRL_EVENTS.BUTTON`.

## BLE Potsy Link v1

Роль устройства — GATT client (central), телефон — GATT server и рекламирует
сервис `7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01`; имя в рекламе телефона — `Potsy`.
Устройство ищет bonded-телефон постоянно (backoff 4 с → 60 с), без bond — окно
привязки 120 с (меню «Привязать телефон»).

| Характеристика | UUID | Формат |
|---|---|---|
| `AUDIO_UPLINK` | `…5e02` | сырой Opus-пакет (16 кГц, 60 мс), устройство → телефон |
| `AUDIO_DOWNLINK` | `…5e03` | сырой Opus-пакет (24 кГц выход), телефон → устройство |
| `CTRL_EVENTS` | `…5e04` | `[len u16le][opcode][args]`, лимит 512 Б |
| `UI_STATE` | `…5e05` | JSON-фрейм, лимит 2048 Б |
| `CHAT_STREAM` | `…5e06` | JSON-фрейм |
| `STICKER_ALERT` | `…5e07` | JSON-фрейм |
| `OTA_CTRL` | `…5e08` | JSON-фрейм (`info`, `info_result`, `reboot`; `begin`→`ota_not_supported`) |

- Фрейминг CTRL/JSON: `[len:u16le][payload]`, notify режется по `MTU-3`; MTU
  запрашивается 247. Аудио не фреймируется.
- CTRL-опкоды: `01 PING`, `02 PONG`, `10 BUTTON`, `11 TIME_SYNC`, `20 CALL_STATE`,
  `21 CALL_ACTION`, `30 PAIR_HELLO`, `31 PAIR_ACCEPT`, `32 PAIR_REJECT`,
  `40 PTT_STATE`, `7F ACK`.
- Привязка: LE Secure Connections + **passkey entry** (6-значный код с экрана;
  Just Works/legacy запрещены: `CONFIG_BT_NIMBLE_SM_SC_ONLY=1`,
  `CONFIG_BT_NIMBLE_SM_LEGACY` снят, плюс рантайм-гейт в `ENC_CHANGE`), bond в
  NVS (`CONFIG_BT_NIMBLE_NVS_PERSIST=y`), затем прикладное подтверждение
  `PAIR_HELLO` → `PAIR_ACCEPT`.
- PTT: hold TALK → `PTT_STATE START` → Opus-пакет каждые 60 мс в
  `AUDIO_UPLINK` → отпускание → `PTT_STATE STOP`. Входящий `AUDIO_DOWNLINK`
  декодируется в динамик (включая звонок).

Реализация: `sdk/firmware/core/src/potsy_link.cpp` (протокол без платформы),
`sdk/firmware/core/src/potsy_app.cpp` (экраны/кнопки/логика),
`sdk/firmware/esp32/main/port_potsy_ble.cpp` (NimBLE-порт),
`sdk/firmware/esp32/main/potsy_main.inc` (точка входа прошивки Potsy).

## Сборка

Нужен PlatformIO Core; ESP-IDF платформа закреплена в `platformio.ini`.

```bash
cd firmware/sdk/firmware/esp32
pio run -e xiaozhi-cube-154
pio run -e zhengchen-154
```

Обе сборки должны закончиться `SUCCESS`; `.pio/build/<env>/firmware.bin` не
превышает слот `ota_0` (`0x1f0000`, 2 031 616 Б) — это проверяет post-скрипт
`tools/pio_checks.py`/`tools/check_size.py`.

## Merged-образы

Merged = bootloader `@0x0` + таблица разделов `@0x8000` + приложение `@0x20000`
(таблица `partitions.csv`). Образы и контрольные суммы кладутся в
`release/firmware/`:

```bash
cd firmware/sdk/firmware/esp32
python3 tools/make_merged.py xiaozhi-cube-154   # -> release/firmware/potsy-xiaozhi-cube-154-merged.bin
python3 tools/make_merged.py zhengchen-154      # -> release/firmware/potsy-zhengchen-154-merged.bin
# обновляет release/firmware/SHA256SUMS.firmware (sha256sum -c SHA256SUMS.firmware)
```

## Прошивка плат

**Кубик** (`xiaozhi-cube-154`), native USB-JTAG `/dev/ttyACM0`, автосброс:

```bash
esptool --chip esp32s3 -p /dev/ttyACM0 -b 460800 write_flash 0x0 \
  release/firmware/potsy-xiaozhi-cube-154-merged.bin
```

**Zhengchen** (`zhengchen-154`), CH340 `/dev/ttyUSB0`: владелец вручную зажимает
BOOT, жмёт RST, отпускает BOOT; автосброса нет, `--before no_reset`, merged
пишется **с `0x0`** (чужая таблица разделов на плате ломает запись только
приложения):

```bash
esptool --chip esp32s3 --port /dev/ttyUSB0 --baud 460800 \
  --before no_reset --after no_reset \
  write_flash -z --flash-mode dio --flash-size 16MB --flash-freq 80m 0x0 \
  release/firmware/potsy-zhengchen-154-merged.bin
```

Физические платы не прошиваются агентами без явного разрешения владельца.

## Тесты

Хост-тесты ядра (без платы), обычный CMake:

```bash
cd firmware/sdk/firmware
cmake -S . -B build/host -DCMAKE_BUILD_TYPE=Release
cmake --build build/host -j8
ctest --test-dir build/host --output-on-failure
```

`hg_potsy_tests` (`tests/test_potsy_link.cpp`) — фрейминг `[len u16le]` и MTU,
все CTRL-опкоды и отказы парсеров, JSON-схемы `UI_STATE`/`CHAT_STREAM`/
`STICKER_ALERT`/`OTA_CTRL`, deviceId и код привязки, жесты (click/double/long/hold),
кнопочная таблица всех экранов, офлайн-демо и PTT-подсказка, привязка
(HELLO/ACCEPT/REJECT/bond), чат/стикер/звонок/OTA, меню и NVS, рендер всех
экранов 240×240. Те же Potsy Link-кейсы входят в `hg_core_tests`.

Счёт берите из вывода (`[ ok ]` против `[FAIL]`), а не из хвоста лога.

## Документация

| Файл | О чём |
|---|---|
| `docs/08_ESP32_S3_BLE_SPEC.md` (корень репо) | Potsy Link v1: экраны, кнопки, BLE-протокол, сборка/приёмка |
| `docs/copots/wire-contract.md` | контракт прошлой итерации CoPhone (CoPots) |
| `docs/copots/ble-acceptance.md` | стендовая приёмка на кубике (ловушки BOOT+RST) |
| `docs/copots-decisions.md` | журнал решений CoPots D1–D7 |

## Ограничения v1

- OTA по BLE — только `info`/`reboot` (`begin` → `ota_not_supported`); полный OTA
  обновлением через USB/merged.
- Подтверждение на реальной плате (экран, кнопки, звук, BLE) — только при
  подключённом устройстве и с разрешения владельца.

## Лицензия

GPL-3.0-or-later. Прошивочная основа — форк CoPots/HerPots и
[hermes-gadget-sdk](https://github.com/Adolanium/hermes-gadget-sdk) (MIT),
персонаж Потсик перенесён из PotsCharm (GPL-3.0), что совместимо с GPL.
Атрибуция и происхождение файлов: `NOTICE.md` и `LICENSE` (не удалять).
