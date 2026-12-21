# 08 — ESP32-S3 прошивка Potsy и BLE-протокол «Potsy Link»

Статус: authoritative для `firmware/` и `:core:model` (`PotsyGatt`). Источник железа —
локальная вики (`entities/esp32-s3-devices.md`), база прошивки — форк
[CoPots](https://github.com/potslab/CoPots) (GPL-3.0-or-later).

## 1. Аппаратура

Обе платы — ESP32-S3-N16R8 (16 МБ flash qio, 8 МБ OPI PSRAM), экран 1.54" ST7789 240×240 SPI,
I2S-микрофон и I2S-усилитель/динамик, без тач-контроллера.

| Параметр | Кубик `xiaozhi-cube-154` (Nologo Xingzhi Cube 1.54 TFT Wi-Fi) | Zhengchen `zhengchen-154` |
|---|---|---|
| USB/прошивка | native USB-JTAG `/dev/ttyACM0`, автосброс (`--before default-reset`) | CH340 `/dev/ttyUSB0`, **только ручной BOOT+RST**, `--before no_reset` |
| Дисплей | ST7789V 240×240, SPI3 mode 3 80 МГц, MOSI=10, SCLK=9, CS=14, DC=8, RST=18, BL=13 (PWM active high) | SDA=41, SCL=42, DC=40, CS=21, RST=45, BL=20; `swap_xy=T, mirror_x=F, mirror_y=T, gap_x=80, gap_y=0` |
| Кнопки | BOOT/TALK=GPIO0, VOL+=GPIO40, VOL−=GPIO39 | BOOT/TALK=GPIO0, VOL+/UP=GPIO10, VOL−=GPIO39 |
| Аудио | mic I2S WS=4, SCK=5, DIN=6; spk BCLK=15, LRCK=16, DOUT=7; 16 кГц вход / 24 кГц выход | см. `boards/zhengchen-154` в коде (та же схема) |
| Питание | latch power GPIO21 (HIGH держит), charge-detect GPIO38, batt ADC GPIO17 (сырой 1970..2430 → 0..100%) | latch GPIO2, charge GPIO9, batt ADC GPIO8 (ratio 2) |
| BLE | NimBLE, LE Secure Connections only | NimBLE включается в этой прошивке (в базе CoPots был выключен) |
| Прочее | native USB serial | UART-консоль CH340 |

Память: две app-партиции по 0x1f0000 (2 031 616 Б) — `partitions.csv`: bootloader `0x0`,
partitions `0x8000`, `otadata 0xf000`, app `ota_0 0x20000`, `ota_1 0x210000`, NVS `0x9000`,
coredump `0x12000`. **merged.bin пишется с `0x0`** (кубик — автосбросом, zhengchen — вручную
в BOOT-режиме). Для zhengchen merged-образ обязателен: чужая таблица разделов на плате ломает
запись только приложения.

## 2. База и структура прошивки

`firmware/` — форк CoPots (ветка-основа зафиксирована в `firmware/NOTICE.md`).
- `firmware/sdk/firmware/core/` — платформо-независимое ядро (UI/canvas, app-логика, протокол,
  тесты host).
- `firmware/sdk/firmware/esp32/` — ESP-IDF проект, порты (display, audio, buttons, BLE,
  power), `boards/<env>/` конфиги, `platformio.ini`.
- `firmware/docs/` — документация базы (CoPots) + новые документы Potsy.

Что переиспользуется из базы: драйвер ST7789/canvas/шрифты, кнопки (click/double/long),
I2S аудио + Opus, питание/заряд/батарея, NimBLE-стек, экранная композиция и маскот Потсик,
меню настроек (яркость/звук/язык/сон), host-тесты `hg_core_tests`.

Что добавляется/меняется в Potsy:
1. **Potsy Link** — новый BLE GATT-протокол (раздел 4) вместо CoPhone: сервис `PotsyGatt`.
2. **Экраны Potsy**: Idle (часы+аватар+статус), Agent (баблы чата + статус связи), Stickers
   (карточка стикера), Call (входящий/активный/завершён), Menu (настройки/справка кнопок).
3. **Кнопочная модель** Potsy (раздел 3) — работает и без телефона (офлайн-демо).
4. **BLE для обеих плат**: включить NimBLE в `boards/zhengchen-154/sdkconfig.defaults`
   (`CONFIG_BT_ENABLED=y`, `CONFIG_BT_NIMBLE_ENABLED=y`, `CONFIG_BT_NIMBLE_SM_SC_ONLY=1`) и
   снять гейт `CONFIG_HG_BOARD_XIAOZHI_CUBE_154` в BLE-порте (сделать общим для обеих плат).
   Проверить RAM/Flash; при нехватке — урезать неиспользуемые экраны/строки CoPots.
5. **Potsy-брендинг**: имя устройства `Potsy`, версия прошивки `0.1.0`, реклама сервиса.

## 3. Кнопки и экраны

Кнопки: `TALK` = GPIO0, `UP` = GPIO40 (кубик) / GPIO10 (zheng), `DOWN` = GPIO39 (обе).
Жесты: `CLICK` (отпускание < 400 мс), `DOUBLE` (два клика < 350 мс), `LONG` (≥ 1200 мс),
`HOLD` (удержание для PTT: старт после 150 мс, стоп по отпусканию).

| Экран | TALK (GPIO0) | UP | DOWN |
|---|---|---|---|
| `IDLE` (стартовый) | hold — PTT (агент); click — перейти в AGENT; double — циклично по экранам | double/click — предыдущий экран | click — следующий экран; long — громкость |
| `AGENT` | hold — PTT (запись, отпустил — отправил); double — в IDLE | вверх по сообщениям | вниз по сообщениям |
| `STICKERS` | click — принять; double — отклонить; long — в MENU | предыдущий стикер | следующий стикер |
| `CALL` (входящий) | click — ответить; long — отклонить | — | — |
| `CALL` (активный) | hold — говорить (микрофон); double — завершить; click — перехват на телефон | click — спикер вкл/выкл | click — mute |
| `MENU` | click — выбрать пункт / войти | вверх по пунктам | вниз по пунктам; long — назад/выход |

Глобально: если телефон не связан, экран показывает бейдж `OFFLINE`, PTT-удержание выводит
подсказку «Нет связи с телефоном», но навигация, часы (RTC/uptime), батарея, меню и
демо-карточки работают — прошивку можно проверить сразу после записи без телефона.
При связанном телефоне экран синхронизируется с `UI_STATE` и событиями `CALL_STATE`/
`STICKER_ALERT`/`CHAT_STREAM`; локальные нажатия дублируются в `CTRL_EVENTS.BUTTON`.

### 3.1. Содержимое экранов (240×240, тёмный фон `#04050A`, неоновые акценты)
- **Idle**: время (из `TIME_SYNC` или uptime), дата/день; маскот Потсик в центре (состояние
  `avatar`: idle/listening/thinking/speaking/ambient_rec/call_active/offline_error);
  верхний статус-бар: BLE-иконка + `LINKED/OFFLINE` + батарея %; нижняя подсказка кнопок.
- **Agent**: заголовок `POTSY` + статус связи; 3–4 последних бабла (user/agent, источник
  `LOCAL`/`CLOUD`), индикатор `LISTENING`/`THINKING`/`SPEAKING`; при PTT — спектр/точки записи.
- **Stickers**: цветная рамка по типу (TASK cyan, CALENDAR violet, NOTE mint, CONTACT amber,
  PROMISE magenta, CALL_DRAFT magenta, QUOTE cyan), заголовок, подзаголовок, confidence,
  подсказки `TALK=OK • 2x=NO`.
- **Call**: caller + номер, состояние (`RINGING`/`ACTIVE`/`ENDED`), краткое саммари/цель
  звонка, длительность, живой транскрипт (2–3 последние реплики), подсказки кнопок.
- **Menu**: яркость (3–5 ступеней), звук (0–5), язык (`EN`/`RU`), «О прошивке» (версия,
  батарея, RAM, BLE MAC, link stats), «Сброс настроек». Сохраняется в NVS.

## 4. BLE-протокол Potsy Link

Роли: **телефон — GATT server (peripheral)**, рекламирует сервис; **ESP32 — GATT client
(central)**, сканирует, подключается, запрашивает MTU 247, открывает LE Secure Connections
bond (passkey/just-works запрещён, только SC), затем прикладное подтверждение кодом.

- Имя в рекламе: `Potsy` (phone). Service UUID в рекламе: `7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01`.
- Переподключение: backoff 4 с → 60 с; bonded-телефон ищется постоянно; без bond — окно
  привязки 120 с (открывается кнопкой/меню устройства или из приложения).
- MTU: устройство запрашивает 247; фрейминг CTRL/JSON режется по `MTU-3`.

### 4.1. Сервис и характеристики

| Характеристика | UUID | Свойства (телефон) | Направление | Формат |
|---|---|---|---|---|
| `POTSY_SERVICE` | `7f3a1c20-5b7e-4c2a-9d14-1a2b3c4d5e01` | primary | — | — |
| `AUDIO_UPLINK` | `…5e02` | WRITE_NO_RESPONSE \| WRITE | устройство → телефон | сырой Opus-пакет (один пакет на write/notify) |
| `AUDIO_DOWNLINK` | `…5e03` | NOTIFY | телефон → устройство | сырой Opus-пакет |
| `CTRL_EVENTS` | `…5e04` | WRITE \| NOTIFY | оба | `[len:u16le][payload]`, payload = `[opcode:u8][args]` |
| `UI_STATE` | `…5e05` | NOTIFY (WRITE опц.) | телефон → устройство | фрейм `[len:u16le][UTF-8 JSON]` |
| `CHAT_STREAM` | `…5e06` | WRITE \| NOTIFY | оба | фрейм JSON |
| `STICKER_ALERT` | `…5e07` | WRITE \| NOTIFY | оба | фрейм JSON |
| `OTA_CTRL` | `…5e08` | WRITE \| NOTIFY | оба | фрейм JSON |

Фрейминг: `len` — длина payload в little-endian u16; max сборки на устройстве: CTRL 512 Б,
JSON 2048 Б (больше — resync/отброс). Аудио-пакеты не фреймируются, длина = размер write/notify.
Телефон режет notify по `MTU-3`. При записи в `AUDIO_UPLINK` без подписки на `AUDIO_DOWNLINK`
телефон может разорвать соединение (защита от «глухого» клиента).

### 4.2. Опкоды `CTRL_EVENTS`

| Код | Имя | Направление | Payload |
|---|---|---|---|
| `0x01` | `PING` | устройство → телефон | пусто |
| `0x02` | `PONG` | телефон → устройство | `[seq:u32]` |
| `0x10` | `BUTTON` | устройство → телефон | `[btn:u8][gesture:u8][seq:u16le]` |
| `0x11` | `TIME_SYNC` | телефон → устройство | `[epochSec:u32le][tzOffsetMin:i16le]` |
| `0x20` | `CALL_STATE` | телефон → устройство | `[state:u8][dir:u8][flags:u8][callerLen:u16le][callerUtf8][summaryLen:u16le][summaryUtf8]` |
| `0x21` | `CALL_ACTION` | устройство → телефон | `[action:u8]` |
| `0x30` | `PAIR_HELLO` | устройство → телефон | `[deviceId:6B][code:6 ASCII digits]` |
| `0x31` | `PAIR_ACCEPT` | телефон → устройство | `[deviceId:6B]` |
| `0x32` | `PAIR_REJECT` | телефон → устройство | пусто |
| `0x40` | `PTT_STATE` | устройство → телефон | `[state:u8]` (0=START, 1=STOP, 2=CANCEL) |
| `0x7F` | `ACK` | оба | `[refOpcode:u8][status:u8]` (0=ok, 1=error) |

Идентификаторы кнопок: `0=TALK, 1=UP, 2=DOWN`. Жесты: `0=CLICK, 1=DOUBLE, 2=LONG,
3=HOLD_START, 4=HOLD_RELEASE`. `CALL_STATE.state`: `0=IDLE, 1=RINGING, 2=ACTIVE_AGENT,
3=ACTIVE_USER, 4=ENDED`; `dir`: `0=in, 1=out`; `flags` bit0 — speaker/громкая связь.
`CALL_ACTION.action`: `0=ANSWER, 1=DECLINE, 2=END, 3=INTERCEPT, 4=SPEAKER, 5=CALLBACK`.

### 4.3. JSON-схемы

`UI_STATE` (телефон → устройство, NOTIFY):
```json
{
  "screen": "idle",            // idle | agent | stickers | call | menu
  "avatar": "idle",            // idle|listening|thinking|speaking|ambient_rec|call_active|offline_error
  "link": "linked",            // linked | pairing | offline
  "battery": 74,               // % телефона (не устройства)
  "fw": "0.1.0",
  "clock": { "epoch": 1766314800, "tzMin": 180 },
  "title": "Сегодня", "subtitle": null,
  "badge": { "stickers": 2, "unread": 1 }
}
```
Устройство хранит последнее состояние и перерисовывает экран; при получении — короткий haptic/писк
только для `call`/`stickers`.

`CHAT_STREAM` (оба направления, фрейм JSON):
```json
{"t":"user","text":"Закажи столик на вечер"}
{"t":"delta","text":"Ищу свободные"}
{"t":"done","text":"Столик на 20:00 в «Пряном» подтверждён.","source":"LOCAL"}
{"t":"tool","name":"phone_prepare_call","status":"start"}
{"t":"tool","name":"phone_prepare_call","status":"done","ms":420}
{"t":"error","message":"Нет связи с облаком"}
```
Устройство показывает `user`/`delta`/`done` как баблы и статус инструмента; `error` — красная
строка. Устройство может отправить `{"t":"user","text":"..."}` (например, быстрый ответ из меню).

`STICKER_ALERT` (телефон → устройство):
```json
{"id":"stk_1042","type":"CALL_DRAFT","title":"Позвонить в «Пряный»",
 "subtitle":"Подтвердить бронь на 20:00","confidence":0.87,
 "actions":["accept","decline"]}
```
Устройство → телефон: `{"id":"stk_1042","action":"accept"}` или `{"action":"decline"}`.
После действия телефон присылает новый `UI_STATE`/`STICKER_ALERT` или пустой `id`.

`OTA_CTRL` (оба):
```json
{"cmd":"info"}
{"cmd":"info_result","fw":"0.1.0","slot":"ota_0","free":1340000}
{"cmd":"reboot"}
```
Полный OTA (begin/chunk/end) — зарезервировано на v2; в v1 устройство отвечает
`{"cmd":"error","reason":"ota_not_supported"}` на begin/chunk.

### 4.4. Привязка (bonding + код)
1. Устройство (окно привязки открыто) сканирует рекламу сервиса `…5e01`, подключается,
   инициирует LE Secure Connections pairing (passkey entry — 6-значный код показывается на
   экране устройства и вводится/подтверждается в приложении; Just Works запрещён).
2. Устройство шлёт `CTRL.PAIR_HELLO` с `deviceId` (6 байт из eFuse MAC) и текущим 6-значным
   кодом (ASCII).
3. Приложение показывает код пользователю; при подтверждении шлёт `CTRL.PAIR_ACCEPT` и
   сохраняет `deviceId`/адрес; устройство сохраняет bond в NVS и переходит в `LINKED`.
4. Переподключение: bonded-адрес → encrypt → `PING/PONG` → `UI_STATE` (без повторного кода).
5. Отвязать: в меню устройства `Забыть телефон` (стирает bond в NVS) и «Забыть» в приложении.

## 5. Аудио

- **Opus 16 кГц, моно, кадр 60 мс** (960 сэмплов), битрейт 24–32 кбит/с (переменный),
  один Opus-пакет на BLE write/notify. PCM внутри: 16 кГц вход микрофона, 24 кГц выход
  динамика (ресемплинг в порте).
- **PTT**: удержание TALK → `CTRL.PTT_STATE START` → поток `AUDIO_UPLINK` → отпускание →
  `CTRL.PTT_STATE STOP`. Телефон распознаёт и отвечает через `CHAT_STREAM` + `AUDIO_DOWNLINK`.
- **Звонок**: при `CALL_STATE RINGING/ACTIVE_*` аудио звонка (голос собеседника/агента) идёт
  в `AUDIO_DOWNLINK`, голос пользователя с микрофона устройства — в `AUDIO_UPLINK`
  (handsfree). Кнопки шлют `CALL_ACTION`.
- Буфер воспроизведения 4–8 кадров; при underrun — тишина без разрыва BLE. Микрофон — один
  владелец в момент времени (PTT/звонок приоритетнее ambient).

## 6. Энергоменеджмент и офлайн-буфер

- Экран гаснет по таймауту (по умолчанию 30 с; настраивается в меню), будим любой кнопкой.
- В простое BLE-соединение поддерживается с latency; реклама/скан — duty-cycled (окно 30 с,
  пауза 2 с между проходами при активном поиске).
- Офлайн-очередь: кольцевые буферы CTRL (512 Б) и JSON (2048 Б) в RAM; последние 8 баблов
  чата и последний стикер — в NVS, чтобы показать после перезагрузки. Аудио офлайн не
  буферизуется (кроме короткого PTT-буфера до 4 с в PSRAM — задел на v2).
- Батарея: ADC-калибровка по таблице платы; заряд-детект; latch power удерживает питание,
  выключение — из меню (LOW + hold).

## 7. Сборка, прошивка, приёмка

```bash
cd firmware/sdk/firmware/esp32
pio run -e xiaozhi-cube-154
pio run -e zhengchen-154
```

Merged-образ (пишется с `0x0`):
```bash
python3 tools/make_merged.py xiaozhi-cube-154     # или esptool merge_bin
esptool.py --chip esp32s3 -p /dev/ttyACM0 -b 460800 write_flash 0x0 release/firmware/potsy-xiaozhi-cube-154-merged.bin
# zhengchen: владелец зажимает BOOT+RST, затем:
esptool.py --chip esp32s3 --port /dev/ttyUSB0 --baud 460800 --before no_reset --after no_reset \
  write_flash -z --flash-mode dio --flash-size 16MB --flash-freq 80m 0x0 \
  release/firmware/potsy-zhengchen-154-merged.bin
```
(Точные имена артефактов и скрипт — в `firmware/README.md`; merged = bootloader@0x0 +
partitions@0x8000 + app@0x20000.)

Критерии приёмки M0:
- Обе сборки `SUCCESS`; `.bin` не превышает слот 0x1f0000; RAM/Flash записаны в отчёт.
- На экране после загрузки: `Idle` с часами/маскотом/статусом; кнопки TALK/UP/DOWN листают
  экраны `Idle → Agent → Stickers → Call → Menu`, в `Menu` меняются яркость/звук/язык.
- Реклама/скан BLE: устройство видно как Potsy-клиент, сервис `…5e01` в рекламе телефона.
- Host-тесты ядра (включая новые тесты Potsy Link: фрейминг, опкоды, JSON, парсер
  `CALL_STATE`/`UI_STATE`) проходят.
- На реальной плате (когда подключена и есть разрешение владельца): прошивка загружается,
  экран рисует, кнопки работают; отчёт с логом загрузки.

## 8. Известные ограничения v1
- OTA-обновление по BLE — только `info`/`reboot` (полный OTA — v2/USB).
- Реальная передача аудио по BLE зависит от MTU/качества связи; при плохом MTU телефон
  понижает битрейт Opus.
- Проверка на физических платах выполняется только при подключённом устройстве и с явного
  разрешения владельца.
