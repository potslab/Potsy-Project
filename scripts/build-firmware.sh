#!/usr/bin/env bash
# Сборка прошивки для обеих плат + merged-образы в release/firmware.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
FW="$ROOT/firmware/sdk/firmware/esp32"
cd "$FW"
pio run -e xiaozhi-cube-154
pio run -e zhengchen-154
mkdir -p "$ROOT/release/firmware"
if [ -f tools/make_merged.py ]; then
  python3 tools/make_merged.py xiaozhi-cube-154 --out "$ROOT/release/firmware/potsy-xiaozhi-cube-154-merged.bin" || true
  python3 tools/make_merged.py zhengchen-154 --out "$ROOT/release/firmware/potsy-zhengchen-154-merged.bin" || true
fi
cd "$ROOT/release/firmware" && sha256sum *.bin > SHA256SUMS.firmware
echo "Готово: $ROOT/release/firmware"
