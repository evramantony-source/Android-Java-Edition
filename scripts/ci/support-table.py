#!/usr/bin/env python3
"""Turns the coverage run's per-row results into one Markdown support table.

Each launch row of the coverage run uploads a status-<n> artifact holding row.json
({index, name, version, loader, status, detail}). This prints the table, newest version first,
with a count per result, for the run summary and docs/VERSIONS.md.

Usage: scripts/ci/support-table.py <folder with the downloaded status-* artifacts>
"""
import json
import pathlib
import sys
from collections import Counter

LABEL = {
    "pass": "✅ title screen",
    "screen": "✅ running, screen drawn",
    "renderer": "⚠️ started, emulator GPU limit",
}


def main(folder):
    rows = [json.loads(p.read_text()) for p in pathlib.Path(folder).rglob("row.json")]
    rows.sort(key=lambda r: int(r.get("index", 0)))
    count = Counter(r["status"] for r in rows)
    ok = count["pass"] + count["screen"]
    # Rows that passed by their log line also record whether the emulator showed a drawn screen.
    blank = sum(1 for r in rows if r["status"] == "pass" and r.get("screen") == "blank")
    print(f"**{ok} of {len(rows)} rows reached the game's screen**"
          f" ({count['pass']} title screen by log, {count['screen']} by screenshot),"
          f" {count['renderer']} stopped at the emulator's GPU limit,"
          f" {len(rows) - ok - count['renderer']} failed.")
    if blank:
        print(f"\n{blank} of the title-screen rows showed a blank screen on the emulator when it was checked"
              " (the game got there by its log; the emulator's GPU didn't show it).")
    print()
    print("| Version | Loader | Result | Detail |")
    print("|---|---|---|---|")
    for r in rows:
        label = LABEL.get(r["status"], "❌ " + r["status"])
        if r["status"] == "pass" and r.get("screen"):
            label += ", screen drawn" if r["screen"] == "drawn" else ", emulator screen blank"
        detail = r.get("detail", "").replace("|", "/")
        # Feature rows (a resource pack turned on, a seed world opened) name what they add.
        name = r.get("name", "")
        extra = next((f" + {k.lower()}" for k in ("Resource pack", "Seed world") if name.startswith(k)), "")
        print(f"| {r['version']} | {r['loader']}{extra} | {label} | {detail} |")


if __name__ == "__main__":
    main(sys.argv[1])
