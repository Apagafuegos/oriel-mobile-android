#!/usr/bin/env bash
# Runs the tests on the connected phone or emulator, with a server on this computer.
#   test-device.sh          all of them
#   test-device.sh app 1/2  the first half of the tests of the app
#   test-device.sh rest     everything but the tests of the app
set -euo pipefail
cd "$(dirname "$0")/.."

ORIEL_SERVER_BIN=${ORIEL_SERVER_BIN:-libs/host/oriel-server} scripts/test-server.sh &
trap 'mkdir -p build; adb logcat -d > build/logcat.txt; kill %1' EXIT
# The app accepts http only for the phone itself, so its port leads here.
adb reverse tcp:8080 tcp:8080
adb logcat -c
smoke() { python3 scripts/smoke.py app/build/outputs/apk/free/release/app-free-release.apk; }
case ${1:-all} in
  all)
    ./gradlew --continue :core:security:connectedDebugAndroidTest :app:connectedPlayDebugAndroidTest
    smoke
    ;;
  app)
    runner=-Pandroid.testInstrumentationRunnerArguments
    ./gradlew :app:connectedPlayDebugAndroidTest "$runner.numShards=${2#*/}" "$runner.shardIndex=$((${2%/*} - 1))"
    ;;
  rest)
    ./gradlew :core:security:connectedDebugAndroidTest
    smoke
    ;;
  *) exit 2 ;;
esac
