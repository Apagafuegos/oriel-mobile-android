#!/usr/bin/env bash
# Runs the tests on the connected phone or emulator, with a server on this computer.
set -euo pipefail
cd "$(dirname "$0")/.."

ORIEL_SERVER_BIN=${ORIEL_SERVER_BIN:-libs/host/oriel-server} scripts/test-server.sh &
trap 'mkdir -p build; adb logcat -d > build/logcat.txt; kill %1' EXIT
# The app accepts http only for the phone itself, so its port leads here.
adb reverse tcp:8080 tcp:8080
adb logcat -c
./gradlew --continue :core:security:connectedDebugAndroidTest :app:connectedPlayDebugAndroidTest
python3 scripts/smoke.py app/build/outputs/apk/free/release/app-free-release.apk
