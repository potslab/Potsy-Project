#!/usr/bin/env bash
# Запуск headless-эмулятора AVD pots_test и ожидание загрузки.
set -euo pipefail
AVD="${1:-pots_test}"
EMU="${ANDROID_HOME:-/home/al/Android/Sdk}/emulator/emulator"
if ! adb devices | grep -q "emulator-"; then
  nohup "$EMU" -avd "$AVD" -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect \
    -no-snapshot-save >/tmp/potsy-emulator.log 2>&1 &
fi
adb wait-for-device
for i in $(seq 1 120); do
  [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ] && { echo "booted"; exit 0; }
  sleep 2
done
echo "emulator boot timeout" >&2
exit 1
