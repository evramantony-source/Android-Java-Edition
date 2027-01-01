#!/usr/bin/env python3
"""Drives the launcher's CurseForge screens on the emulator, against the mock server CiActivity started.

Without a key Browse shows the setup guide; a wrong key is refused; the right one is accepted and
Browse then lists results; a project page opens; a file its author blocks leads to CurseForge's page.

Usage: scripts/ci/curseforge-ui.py <folder for screenshots and dumps>
"""
import pathlib
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

# FakeCurseForge.KEY: shaped like a real key, and made up.
KEY = "$2a$10$0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTU"
out = pathlib.Path(sys.argv[1])
step = 0


def adb(*args, timeout=60):
    return subprocess.run(["adb", *args], capture_output=True, timeout=timeout).stdout


def nodes():
    """(text, box) of everything on the screen with a text or a description."""
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml")
    try:
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml"))
    except ET.ParseError:
        return []
    found = []
    for n in root.iter("node"):
        box = tuple(map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]"))))
        for t in {n.get("text"), n.get("content-desc")} - {None, ""}:
            found.append((t, box))
    return found


def find(text, exact=True):
    return [(t, b) for t, b in nodes() if (t == text if exact else text in t) and b[2] > b[0] and b[3] > b[1]]


def wait(text, exact=True, seconds=40, scroll=False):
    end = time.time() + seconds
    while time.time() < end:
        hits = find(text, exact)
        if hits:
            return hits
        if scroll:
            w, h = size()
            adb("shell", "input", "swipe", str(w // 2), str(h * 65 // 100), str(w // 2), str(h * 45 // 100), "500")
        time.sleep(1)
    return []


def size():
    w, h = re.findall(rb"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1]
    return int(w), int(h)


def shot(name):
    global step
    step += 1
    (out / f"{step:02d}-{name}.png").write_bytes(adb("exec-out", "screencap", "-p"))


def check(name, ok, detail=""):
    shot(name.replace(" ", "-"))
    print(f"  {'ok' if ok else 'FAILED'}: {name}{' ' + detail if detail else ''}", flush=True)
    if not ok:
        print("  texts seen:", " | ".join(t for t, _ in nodes())[:1500])
        sys.exit(1)


def tap(text, exact=True, scroll=False, lowest=False):
    hits = wait(text, exact, scroll=scroll)
    check(f"find {text}", bool(hits))
    _, b = max(hits, key=lambda h: h[1][3]) if lowest else hits[0]
    adb("shell", "input", "tap", str((b[0] + b[2]) // 2), str((b[1] + b[3]) // 2))
    time.sleep(2)


def hide_keyboard():
    if b"mInputShown=true" in adb("shell", "dumpsys", "input_method"):
        adb("shell", "input", "keyevent", "4")
        time.sleep(1)


def type_key(label, key):
    tap(label, scroll=True)
    adb("shell", f"input text '{key}'")
    time.sleep(1)
    hide_keyboard()


def main():
    out.mkdir(parents=True, exist_ok=True)
    adb("shell", "settings", "put", "system", "accelerometer_rotation", "0")
    adb("shell", "settings", "put", "system", "user_rotation", "0")
    time.sleep(3)
    tap("Browse", lowest=True)
    check("guide without a key", bool(wait("CurseForge needs your own free key")))
    check("platform switch", bool(find("Modrinth")) and bool(find("CurseForge")))
    tap("Enter key", scroll=True)
    type_key("API key", "wrong-key-1234567890")
    tap("Save", scroll=True)
    check("wrong key is refused", bool(wait("CurseForge key missing or invalid", exact=False, scroll=True)))
    type_key("Replace with a new key", KEY)
    tap("Save", scroll=True)
    check("right key is accepted", bool(wait("CurseForge accepts this key.", scroll=True)))
    check("the key is not readable on the screen", not find(KEY, exact=False))
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)
    check("results with a key", bool(wait("Just Enough Items (JEI)", scroll=True)))
    # A date once ran down the card, one letter per line.
    narrow = [t for t, b in nodes() if len(t) > 3 and b[3] - b[1] > 3 * (b[2] - b[0])]
    check("no text squeezed into a column", not narrow, str(narrow or ""))
    tap("Just Enough Items (JEI)")
    check("project page", bool(wait("Versions")) and bool(find("Gallery")) and bool(wait("by tester", exact=False)))
    adb("shell", "input", "keyevent", "4")
    time.sleep(2)
    tap("Closed Mod", scroll=True)
    tap("Install")
    # The list of instances, unless one is chosen already.
    if wait("CI 1.20.1", seconds=8):
        tap("CI 1.20.1", lowest=True)
    check("blocked file is left to the player", bool(wait("Import file")) and bool(find("Open page")) and bool(find("closed-1.jar")))


main()
