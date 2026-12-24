#!/usr/bin/env python3
"""Collects which loader builds a launch-test run started, for "testedLoaders" in compat/overrides.json.

The app calls a loader build "recommended" only when this list says a launch test of exactly that
build reached the title screen on that Minecraft version (docs/DECISIONS.md D-121).

Usage: scripts/ci/tested-loaders.py <folder with the status-* artifacts> <source text> [compat/overrides.json]
Prints a Markdown table. With the third argument the file's testedLoaders list is updated: results
for the same loader, Minecraft version and build are replaced, others stay; failed rows are only printed.
"""
import json
import pathlib
import re
import sys

RESULT = {"pass": "pass", "renderer": "started"}


def number_key(v):
    return [(1, int(p), "") if p.isdigit() else (0, 0, p) for p in re.split(r"[.\-+_]", v)]


def main(folder, source, target=None):
    rows = [json.loads(p.read_text()) for p in sorted(pathlib.Path(folder).rglob("row.json"))]
    rows = [r for r in rows if r.get("loader", "vanilla") != "vanilla"]
    print("| Loader | Minecraft | Build | Result |\n|---|---|---|---|")
    new = {}
    for r in sorted(rows, key=lambda r: (r["loader"], number_key(r["version"]))):
        build, status = r.get("loaderVersion") or "?", r["status"]
        label = {"pass": "✅ title screen", "renderer": "⚠️ started, emulator GPU limit"}.get(status, "❌ " + status)
        print(f"| {r['loader']} | {r['version']} | {build} | {label} |")
        if status in RESULT and build != "?":
            key = (r["loader"], r["version"], build)
            # The title screen beats "started" when one run holds both.
            if new.get(key, {}).get("result") != "pass":
                new[key] = {"loader": key[0], "mc": key[1], "version": key[2], "result": RESULT[status], "source": source}
    if not target:
        return
    path = pathlib.Path(target)
    text = path.read_text()
    old = {(t["loader"], t["mc"], t["version"]): t for t in json.loads(text).get("testedLoaders", [])}
    for key, t in new.items():
        # A title screen seen once stays: 26.x reaches it on some GPUs only.
        if t["result"] == "started" and old.get(key, {}).get("result") == "pass":
            continue
        old[key] = t
    entries = sorted(old.values(), key=lambda t: (t["loader"], number_key(t["mc"]), number_key(t["version"])))
    block = "[\n" + ",\n".join("    " + json.dumps(t, ensure_ascii=False) for t in entries) + "\n  ]"
    out, n = re.subn(r'("testedLoaders": )\[[^\]]*\]', lambda m: m.group(1) + block, text)
    if n != 1:
        sys.exit("compat/overrides.json has no testedLoaders list")
    json.loads(out)
    path.write_text(out)


if __name__ == "__main__":
    main(*sys.argv[1:4])
