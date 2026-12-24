"""Uses the release build of the app on the connected phone or emulator like a person would.

The other device tests run in a debug build. This one finds what is missing from the release after
it has been made smaller. Needs the server of `test-server.sh`, as `test-device.sh` starts it.
"""

import re
import subprocess
import sys
import time
import uuid
import xml.etree.ElementTree as ET
from pathlib import Path

APP = "com.oriel.app.free"
PASSWORD = "crumpled-otter-violin-77"
SCREEN = Path("build/smoke.xml")


def adb(*command):
    done = subprocess.run(["adb", *command], capture_output=True, text=True, timeout=120)
    return done.stdout + done.stderr


def screen():
    adb("shell", "uiautomator", "dump", "/data/local/tmp/screen.xml")
    text = adb("exec-out", "cat", "/data/local/tmp/screen.xml")
    if not text.startswith("<?xml"):
        return []
    SCREEN.write_text(text)
    return [node for node in ET.fromstring(text).iter("node") if node.get("package") == APP]


def wait(what, find):
    end = time.monotonic() + 90
    while time.monotonic() < end:
        if found := find(screen()):
            return found
        time.sleep(1)
    sys.exit(f"{what} did not appear, see {SCREEN}")


def text(words):
    return wait(words, lambda nodes: [node for node in nodes if words in node.get("text")])


def fields(count):
    def find(nodes):
        found = [node for node in nodes if node.get("class") == "android.widget.EditText"]
        return found if len(found) == count else None

    return wait(f"{count} fields", find)


def tap(node):
    left, top, right, bottom = map(int, re.findall(r"\d+", node.get("bounds")))
    adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))
    time.sleep(1)


def type_into(number, count, value):
    tap(fields(count)[number])
    adb("shell", "input", "text", value)


def press_enter():
    adb("shell", "input", "keyevent", "KEYCODE_ENTER")


def start():
    adb("shell", "am", "start", "-W", "-n", f"{APP}/com.oriel.app.MainActivity")


def main():
    SCREEN.parent.mkdir(exist_ok=True)
    adb("uninstall", APP)
    if "Success" not in (answer := adb("install", sys.argv[1])):
        sys.exit(answer)
    # It would offer to save the password in the middle of this.
    adb("shell", "settings", "put", "secure", "autofill_service", "null")

    start()
    tap(text("Create account")[0])
    entries = ["http://localhost:8080", f"jane-{uuid.uuid4().hex[:6]}@example.com", PASSWORD, PASSWORD]
    for number, value in enumerate(entries):
        type_into(number, len(entries), value)
    press_enter()
    text("What you save in Oriel appears here.")
    print("Created an account")

    adb("shell", "am", "force-stop", APP)
    start()
    text("Unlock Oriel")
    type_into(0, 1, PASSWORD)
    press_enter()
    text("What you save in Oriel appears here.")
    print("Opened the vault after a restart")
    adb("uninstall", APP)


main()
