#!/usr/bin/env bash
# Публикация GitHub Release с APK и merged-образами прошивки.
# Использование: scripts/publish-release.sh v0.1.0-alpha
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TAG="${1:-v0.1.0-alpha}"
APK="$ROOT/android/app/build/outputs/apk/demo/debug/app-demo-debug.apk"
FW="$ROOT/release/firmware"

[ -f "$APK" ] || { echo "нет APK: $APK" >&2; exit 1; }
ls "$FW"/*.bin >/dev/null 2>&1 || { echo "нет merged-бинов в $FW" >&2; exit 1; }

cd "$ROOT/release"
cp "$APK" ./potsy-android-demo-debug.apk
sha256sum potsy-android-demo-debug.apk firmware/*.bin > SHA256SUMS
NOTES="$(mktemp)"
cat > "$NOTES" <<'EOF'
Potsy-Project M0 — первая поставка.

## Что внутри
- **Android (demo flavor)**: мультимодульное приложение Potsy — все экраны на демо-бэкенде
  (Pulse, Core, Stickers, Vault, Link: Компаньон / Звонки / AI Hub / Система), 3D-аватар из
  частиц, Spatial Deck + Morphing Command Dock, Room + FTS5, Hilt DI (demo/prod).
- **Прошивка ESP32-S3** (форк CoPots, GPL-3.0-or-later) для `xiaozhi-cube-154` (кубик) и
  `zhengchen-154`: Potsy Link BLE (GATT), кнопочное управление, экраны Idle/Agent/Stickers/
  Call/Menu, офлайн-демо, Opus PTT.
- **Документация**: `docs/00`–`docs/11`.

## Установка
- APK: `adb install -r potsy-android-demo-debug.apk`.
- Кубик: `esptool.py --chip esp32s3 -p /dev/ttyACM0 -b 460800 write_flash 0x0 potsy-xiaozhi-cube-154-merged.bin`.
- Zhengchen: зажать BOOT+RST, затем
  `esptool.py --chip esp32s3 --port /dev/ttyUSB0 --baud 460800 --before no_reset --after no_reset write_flash -z --flash-mode dio --flash-size 16MB --flash-freq 80m 0x0 potsy-zhengchen-154-merged.bin`.

## Ограничения M0
- Android работает на демо-бэкенде (`demo`): реальные движки LLM/STT/TTS и SIP подключаются
  в M1 через контракты `:core:contracts` (см. `docs/00_OVERVIEW_AND_HANDOFF.md`,
  `docs/10_BACKEND_AGENT_TASKLIST.md`).
- Прошивка собрана для обеих плат, на физическом железе не проверялась (платы не подключены).
EOF
gh release create "$TAG" --title "Potsy-Project $TAG" --notes-file "$NOTES" \
  potsy-android-demo-debug.apk SHA256SUMS firmware/*.bin
