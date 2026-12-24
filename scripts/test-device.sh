#!/usr/bin/env bash
# Runs the tests on the connected phone or emulator, with a server on this computer.
set -euo pipefail
cd "$(dirname "$0")/.."

ORIEL_SERVER_BIN=${ORIEL_SERVER_BIN:-libs/host/oriel-server} scripts/test-server.sh &
trap 'mkdir -p build; adb logcat -d > build/logcat.txt; kill %1' EXIT
# The app accepts http only for the phone itself, so its port leads here.
adb reverse tcp:8080 tcp:8080
# On a slow emulator, one that says that Android itself is slow would stay in front of the app. A crash
# of the app still fails the tests, because its screen is gone.
adb shell settings put global hide_error_dialogs 1
adb logcat -c
./gradlew --continue :core:security:connectedDebugAndroidTest :app:connectedPlayDebugAndroidTest
python3 scripts/smoke.py app/build/outputs/apk/free/release/app-free-release.apk
