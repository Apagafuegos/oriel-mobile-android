#!/usr/bin/env bash
# Runs an empty Oriel server for the tests at http://localhost:8080, until it is stopped.
# ORIEL_SERVER_BIN can be a server to use instead of building the locked commit.
set -euo pipefail
cd "$(dirname "$0")/.."

server=${ORIEL_SERVER_BIN:-}
if [[ -z "$server" ]]; then
  source=libs/oriel-server
  commit=$(grep -v '^#' server.lock)
  [[ -d "$source" ]] || git clone --quiet --filter=blob:none https://github.com/Apagafuegos/oriel-server.git "$source"
  git -C "$source" fetch --quiet origin "$commit"
  git -C "$source" checkout --quiet --detach "$commit"
  (cd "$source" && cargo build --release --locked)
  mkdir -p libs/host
  cp "$source/target/release/oriel-server" libs/host/
  server=libs/host/oriel-server
fi
[[ "${1:-}" != --build ]] || exit 0

data=$(mktemp -d)
ORIEL_LISTEN_ADDR=127.0.0.1:18081 ORIEL_TRUSTED_PROXIES=127.0.0.1/32 ORIEL_ALLOW_INSECURE_HTTP=true \
  ORIEL_DATA_DIR=$data ORIEL_DATABASE_URL="sqlite://$data/oriel.db?mode=rwc" "$server" > "$data/log" &
server_pid=$!
python3 scripts/test-proxy.py &
proxy_pid=$!
trap 'kill $server_pid $proxy_pid; rm -rf "$data"' EXIT
trap exit INT TERM
# Bash only reacts to being stopped while it waits, not while a command runs.
wait $proxy_pid
