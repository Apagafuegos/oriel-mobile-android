#!/bin/sh
# Replaces the list of trusted browsers with the one that Google keeps for password managers.
# Look at the difference before you commit it: these apps may say which website they show.
set -eu
cd "$(dirname "$0")/.."
list=$(mktemp)
trap 'rm -f "$list"' EXIT
curl -fsSL https://www.gstatic.com/gpm-passkeys-privileged-apps/apps.json -o "$list"
python3 - "$list" app/src/main/assets/browsers.json <<'PY'
import json, sys

apps = json.load(open(sys.argv[1]))
assert all(app["info"]["package_name"] and app["info"]["signatures"] for app in apps["apps"])
with open(sys.argv[2], "w") as file:
    json.dump(apps, file, indent=1)
    file.write("\n")
PY
