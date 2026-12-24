#!/usr/bin/env bash
# Brings the parts of Oriel that this app is made of into `libs`.
#   fetch.sh         what the app needs, with ANDROID_NDK_ROOT on an x86-64 machine
#   fetch.sh --host  only what the tests on this computer need, on any machine
# ORIEL_CORE can be a checkout of oriel-core to build instead of the locked commit.
set -euo pipefail
cd "$(dirname "$0")/.."

design=1.0.0
design_sha256=46ce65ef91a8c36c2785571db63b531c15ac73f173de2d96f9bb99e2fa0b9fc3
mkdir -p libs/host

file=libs/oriel-design-android-$design.tar.gz
if ! echo "$design_sha256  $file" | sha256sum --check --status 2>/dev/null; then
  curl -fsSL -o "$file" \
    "https://github.com/Apagafuegos/oriel-design/releases/download/v$design/oriel-design-android-$design.tar.gz"
  echo "$design_sha256  $file" | sha256sum --check --strict
fi
tar -xzf "$file" -C libs --strip-components=1

core=${ORIEL_CORE:-}
if [[ -z "$core" ]]; then
  core=libs/oriel-core
  commit=$(grep -v '^#' core.lock)
  [[ -d "$core" ]] || git clone --quiet --filter=blob:none https://github.com/Apagafuegos/oriel-core.git "$core"
  git -C "$core" fetch --quiet origin "$commit"
  git -C "$core" checkout --quiet --detach "$commit"
fi
if [[ "${1:-}" == --host ]]; then
  "$core/bindings/android/build.sh" --kotlin
else
  "$core/bindings/android/build.sh"
fi
(cd "$core/bindings/android" && ./gradlew --quiet ${GRADLE_ARGS:-} publishReleasePublicationToReleaseRepository)
cp -r "$core/bindings/android/build/repository/." libs/
cp "$core/target/debug/liboriel_uniffi.so" libs/host/
