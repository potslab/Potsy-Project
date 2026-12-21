#!/usr/bin/env bash
# Сборка demo-APK и unit-тестов Potsy.
set -euo pipefail
cd "$(dirname "$0")/../android"
./gradlew assembleDemoDebug testDemoDebugUnitTest "$@"
echo "APK: $(pwd)/app/build/outputs/apk/demo/debug/app-demo-debug.apk"
