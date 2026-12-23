#!/usr/bin/env bash
# Публикация GitHub Release с APK (prod + demo) и merged-образами прошивки.
# Использование: scripts/publish-release.sh v0.1.0-alpha
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TAG="${1:-v0.1.0-alpha}"
PROD_APK="$ROOT/android/app/build/outputs/apk/prod/debug/app-prod-debug.apk"
DEMO_APK="$ROOT/android/app/build/outputs/apk/demo/debug/app-demo-debug.apk"
FW="$ROOT/release/firmware"

[ -f "$PROD_APK" ] || { echo "нет prod APK: $PROD_APK (собери ./gradlew assembleProdDebug)" >&2; exit 1; }
[ -f "$DEMO_APK" ] || { echo "нет demo APK: $DEMO_APK (собери ./gradlew assembleDemoDebug)" >&2; exit 1; }
ls "$FW"/*.bin >/dev/null 2>&1 || { echo "нет merged-бинов в $FW" >&2; exit 1; }

STAGE="$(mktemp -d)"
trap 'rm -rf "$STAGE"' EXIT
cp "$PROD_APK" "$STAGE/potsy-android-prod-debug.apk"
cp "$DEMO_APK" "$STAGE/potsy-android-demo-debug.apk"
cp "$FW"/potsy-*-merged.bin "$STAGE/"
cp "$FW/SHA256SUMS.firmware" "$STAGE/"
( cd "$STAGE" && sha256sum potsy-android-prod-debug.apk potsy-android-demo-debug.apk \
    potsy-xiaozhi-cube-154-merged.bin potsy-zhengchen-154-merged.bin > SHA256SUMS )

PROD_SHA="$(sha256sum "$STAGE/potsy-android-prod-debug.apk" | cut -d' ' -f1)"
DEMO_SHA="$(sha256sum "$STAGE/potsy-android-demo-debug.apk" | cut -d' ' -f1)"
PROD_SIZE="$(stat -c%s "$STAGE/potsy-android-prod-debug.apk")"
DEMO_SIZE="$(stat -c%s "$STAGE/potsy-android-demo-debug.apk")"

NOTES="$(mktemp)"
cat > "$NOTES" <<EOF
Potsy-Project $TAG — первый рабочий прототип M0 (Android + прошивка ESP32-S3).

## Что внутри
- **potsy-android-prod-debug.apk** ($PROD_SIZE Б, sha256 \`$PROD_SHA\`) — основной APK: реальные
  OpenAI-compatible провайдеры (облако или локальный сервер в LAN: Ollama/llama.cpp/OmniRoute и т.п.)
  для LLM/embeddings/STT/TTS, Air-Gap, ReAct-оркестратор агента с tool calling и подтверждениями,
  голосовой пайплайн (AudioRecord + VAD → STT → агент → TTS → AudioTrack, PTT в Core и Pulse),
  реальный BLE-стек Potsy Link v1 (GATT server, pairing passkey, UI_STATE/CHAT_STREAM/STICKER_ALERT/
  CALL_STATE/CALL_ACTION/OTA_CTRL), телефония Android (CallScreeningService, журнал/контакты,
  WorkManager-расписание, секретарь). Без dev-строк в UI, док поднят над системной навигацией.
- **potsy-android-demo-debug.apk** ($DEMO_SIZE Б, sha256 \`$DEMO_SHA\`) — витрина на mock-данных
  (все экраны, 3D-аватар, без сетевых провайдеров).
- **Прошивка ESP32-S3** (форк CoPots, GPL-3.0-or-later, Potsy Link v1) для \`xiaozhi-cube-154\`
  (\`potsy-xiaozhi-cube-154-merged.bin\`) и \`zhengchen-154\` (\`potsy-zhengchen-154-merged.bin\`):
  BLE-протокол по docs/08, экраны Idle/Agent/Stickers/Call/Menu, кнопки TALK/UP/DOWN,
  офлайн-демо, PTT Opus; \`SHA256SUMS.firmware\`.
- \`SHA256SUMS\` — контрольные суммы всех ассетов.

## Установка Android
\`adb install -r potsy-android-prod-debug.apk\` (Android 10+, нужны разрешения микрофона и Bluetooth).
Далее в приложении: Link → AI Hub → добавьте OpenAI-compatible провайдера (Base URL \`https://.../v1\`
или LAN-адрес локального сервера), ключ, «Тест», выберите модели для Main/Summarizer, STT и TTS.

## Прошивка кубика (xiaozhi-cube-154, USB-C /dev/ttyACM0)
\`\`\`
esptool --chip esp32s3 -p /dev/ttyACM0 -b 460800 --before default_reset --after hard_reset \\
  write_flash -z --flash-mode dio --flash-size 16MB --flash-freq 80m 0x0 \\
  potsy-xiaozhi-cube-154-merged.bin
\`\`\`
Zhengchen (CH340 /dev/ttyUSB0, зажать BOOT+RST): \`--before no_reset --after no_reset\` и тот же
\`write_flash ... 0x0 potsy-zhengchen-154-merged.bin\`. Инструкция по привязке — \`firmware/README.md\`
и \`docs/08_ESP32_S3_BLE_SPEC.md\` §4.4 (на устройстве Menu → «Привязать телефон», в приложении
Link → Компаньон → режим привязки, ввести 6-значный код с экрана кубика).

## Ограничения этого релиза
- На физическом железе прошивка и BLE-спаривание не проверялись (платы не подключались).
- Локальные on-device движки (LiteRT-LM, sherpa-onnx GigaAM/Piper) и Vault SAF/RAG, MCP, SIP Режим A —
  следующие этапы (см. \`docs/10_BACKEND_AGENT_TASKLIST.md\`); сейчас LLM/STT/TTS — через
  OpenAI-compatible API (облако или LAN-сервер).
- APK — debug-подпись; остаточные P2-замечания ревью — в \`docs/reviews/REVIEW_M0_R2.md\`.
EOF
gh release create "$TAG" --title "Potsy-Project $TAG" --notes-file "$NOTES" \
  "$STAGE/potsy-android-prod-debug.apk" "$STAGE/potsy-android-demo-debug.apk" \
  "$STAGE/potsy-xiaozhi-cube-154-merged.bin" "$STAGE/potsy-zhengchen-154-merged.bin" \
  "$STAGE/SHA256SUMS.firmware" "$STAGE/SHA256SUMS"
rm -f "$NOTES"
echo "Release $TAG опубликован: prod sha256=$PROD_SHA demo sha256=$DEMO_SHA"
