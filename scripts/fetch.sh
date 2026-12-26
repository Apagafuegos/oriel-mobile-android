#!/usr/bin/env bash
# Brings the parts of Oriel that this app is made of into `libs`, from their releases.
#   fetch.sh          what the app needs
#   fetch.sh --tests  also the core for this computer, which the unit tests run with; needs Rust
# While `core_commit` names a commit of oriel-core, that is built instead of using a release. Needs Rust
# and ANDROID_NDK_ROOT.
# ORIEL_CORE can be a checkout of oriel-core to build and use instead, with ANDROID_NDK_ROOT.
set -euo pipefail
cd "$(dirname "$0")/.."

core=0.6.0
core_sha256=61b25f73e21b461a5b209403d462e64ed6211932985fb8a48f3f6d0c708acfee
# Passkeys need more than 0.6.0 has. Empty again once there is a release with it.
core_commit=f18b7e541a3ed028d802a0c0072334517bd995f6
design=1.0.0
design_sha256=46ce65ef91a8c36c2785571db63b531c15ac73f173de2d96f9bb99e2fa0b9fc3
mkdir -p libs/host

# download <name> <version> <checksum>
download() {
  local file=libs/$1-android-$2.tar.gz
  if ! echo "$3  $file" | sha256sum --check --status 2>/dev/null; then
    curl -fsSL -o "$file" "https://github.com/Apagafuegos/$1/releases/download/v$2/$1-android-$2.tar.gz"
    echo "$3  $file" | sha256sum --check --strict
  fi
}

download oriel-design "$design" "$design_sha256"
tar -xzf "libs/oriel-design-android-$design.tar.gz" -C libs --strip-components=1

source=${ORIEL_CORE:-}
# checkout <commit or tag>
checkout() {
  source=libs/oriel-core
  [[ -d "$source" ]] || git clone --quiet --filter=blob:none https://github.com/Apagafuegos/oriel-core.git "$source"
  git -C "$source" fetch --quiet origin "$1"
  git -C "$source" checkout --quiet --detach FETCH_HEAD
}
[[ -n "$source" || -z "$core_commit" ]] || checkout "$core_commit"
if [[ -n "$source" ]]; then
  "$source/bindings/android/build.sh"
  (cd "$source/bindings/android" && ./gradlew --quiet ${GRADLE_ARGS:-} publishReleasePublicationToReleaseRepository)
  cp -r "$source/bindings/android/build/repository/." libs/
else
  download oriel-core "$core" "$core_sha256"
  tar -xzf "libs/oriel-core-android-$core.tar.gz" -C libs
fi

[[ "${1:-}" == --tests ]] || exit 0
[[ -n "$source" ]] || checkout "refs/tags/v$core"
(cd "$source" && cargo build --locked -p oriel-uniffi)
cp "$source/target/debug/liboriel_uniffi.so" libs/host/
