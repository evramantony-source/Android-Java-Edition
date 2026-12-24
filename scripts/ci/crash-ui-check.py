#!/usr/bin/env python3
"""Checks the crash screen from uiautomator dumps taken while scrolling down it.

The buttons' labels must be on one line and inside the screen ("Close" once ended up as one letter
per line), and the screen must name the exception, the cause and the loader update.

Usage: scripts/ci/crash-ui-check.py <folder with 1.xml, 2.xml, ...>
"""
import pathlib
import re
import sys
import xml.etree.ElementTree as ET

BUTTONS = ["Share log", "Play again", "Close"]
TEXTS = ["Unsupported class file major version 69", "is too old for Minecraft", "Update loader to", "launcher_latest.log"]


def main(folder):
    seen, width = {}, 0
    for f in sorted(pathlib.Path(folder).glob("*.xml")):
        try:
            root = ET.parse(f).getroot()
        except ET.ParseError:
            continue
        for n in root.iter("node"):
            x1, y1, x2, y2 = map(int, re.findall(r"-?\d+", n.get("bounds", "[0,0][0,0]")))
            width = max(width, x2)
            if n.get("text"):
                seen.setdefault(n.get("text"), []).append((x1, y1, x2, y2))
    bad = 0
    for b in BUTTONS:
        # A label half scrolled off is cut; the tallest one seen is the whole label.
        box = max(seen.get(b, []), key=lambda r: r[3] - r[1], default=None)
        ok = box is not None and box[2] - box[0] > box[3] - box[1] and box[0] >= 0 and box[2] <= width
        print(f"  {'ok' if ok else 'FAILED'}: button {b!r} at {box} (screen {width} wide)")
        bad += not ok
    for t in TEXTS:
        ok = any(t in s for s in seen)
        print(f"  {'ok' if ok else 'FAILED'}: text {t!r}")
        bad += not ok
    if bad:
        print("  texts seen:", " | ".join(list(seen)[:60]))
    sys.exit(1 if bad else 0)


if __name__ == "__main__":
    main(sys.argv[1])
