#!/usr/bin/env python3
"""Picks one Adreno and one Mali phone from Firebase Test Lab's current physical models.

Test Lab's model list (`gcloud firebase test android models list --format=json`) names each model
but not its GPU, so the family comes from KNOWN (model IDs whose chip is known) and then from
naming rules: Samsung model IDs ending in "q" are the Snapdragon variants, Pixel 6 to 9 use
Google Tensor (Mali), Pixel 5 and older use Snapdragon. The device test records the GPU the
phone itself reports (device.txt, gl_renderer), and the summary flags a pick whose GPU doesn't
match, so a wrong entry here shows up instead of being trusted.

Among the models of a family the newest Android version wins, then the newest model in KNOWN's
order. Models tagged deprecated are skipped.

Usage: device-pick.py models.json [family ...]   (families default to: adreno mali)
Prints JSON: {"adreno": {"model": ..., "version": ..., "name": ...}, "mali": {...}}
"""
import json
import re
import sys

# Model ID -> GPU family, newest first within a family (the first available one is preferred
# when two have the same Android version).
KNOWN = {
    # Snapdragon (Adreno)
    "pa3q": "adreno", "pa2q": "adreno", "pa1q": "adreno",  # Galaxy S25 Ultra/S25+/S25
    "e3q": "adreno", "e2q": "adreno", "e1q": "adreno",     # Galaxy S24 Ultra/S24+/S24 (US)
    "dm3q": "adreno", "dm2q": "adreno", "dm1q": "adreno",  # Galaxy S23 Ultra/S23+/S23
    "b0q": "adreno", "g0q": "adreno", "r0q": "adreno",     # Galaxy S22 Ultra/S22+/S22 (US)
    "q5q": "adreno", "q4q": "adreno", "q2q": "adreno", "b5q": "adreno", "b4q": "adreno",  # Fold/Flip
    "redfin": "adreno", "bramble": "adreno", "barbet": "adreno", "sunfish": "adreno",      # Pixel 5, 4a 5G, 5a, 4a
    "coral": "adreno", "flame": "adreno", "crosshatch": "adreno", "blueline": "adreno",
    "OnePlus9": "adreno", "OnePlus8": "adreno",
    # Google Tensor, Exynos and MediaTek with Mali
    "tokay": "mali", "caiman": "mali", "komodo": "mali", "comet": "mali", "tegu": "mali",  # Pixel 9 family, 9a
    "husky": "mali", "shiba": "mali", "akita": "mali",     # Pixel 8 Pro, 8, 8a
    "cheetah": "mali", "panther": "mali", "lynx": "mali", "felix": "mali", "tangorpro": "mali",  # Pixel 7 family
    "raven": "mali", "oriole": "mali", "bluejay": "mali",  # Pixel 6 Pro, 6, 6a
    "a54x": "mali", "a53x": "mali", "a34x": "mali", "a33x": "mali", "a25x": "mali", "a25": "mali",
    "a15": "mali", "a15x": "mali", "a14": "mali", "a14x": "mali", "a13": "mali", "a12": "mali",
    "o1s": "mali", "t2s": "mali", "p3s": "mali", "x1s": "mali", "beyond1": "mali", "beyond2": "mali",
    # Neither (listed so the rules below don't misfile them)
    "e1s": "xclipse", "e2s": "xclipse", "e3s": "xclipse", "r0s": "xclipse", "a55x": "xclipse", "a35x": "mali",
    "frankel": "powervr", "blazer": "powervr", "mustang": "powervr",  # Pixel 10 family (Tensor G5)
}


def family(m):
    mid, name = m.get("id", ""), (m.get("name") or "")
    if mid in KNOWN:
        return KNOWN[mid]
    maker = (m.get("manufacturer") or m.get("brand") or "").lower()
    if maker == "samsung" and re.fullmatch(r"[a-z0-9]+q", mid):
        return "adreno"
    pixel = re.search(r"Pixel (\d+)", name)
    if pixel:
        n = int(pixel.group(1))
        return "adreno" if n <= 5 else "mali" if n <= 9 else "powervr"
    return None


def newest_version(m):
    vs = [v for v in m.get("supportedVersionIds", []) if str(v).isdigit()]
    return max(vs, key=int) if vs else None


def pick(models, fam):
    order = list(KNOWN)
    cands = []
    for m in models:
        if m.get("form") != "PHYSICAL" or any("deprecated" in t for t in m.get("tags", [])):
            continue
        if family(m) != fam or "arm64-v8a" not in m.get("supportedAbis", ["arm64-v8a"]):
            continue
        v = newest_version(m)
        if v is None or int(v) < 29:
            continue
        rank = order.index(m["id"]) if m["id"] in order else len(order)
        cands.append((-int(v), rank, m["id"], v, m.get("name", m["id"])))
    if not cands:
        return None
    _, _, mid, v, name = sorted(cands)[0]
    return {"model": mid, "version": v, "name": name, "family": fam}


def main():
    models = json.load(open(sys.argv[1]))
    fams = sys.argv[2:] or ["adreno", "mali"]
    out = {f: pick(models, f) for f in fams}
    print(json.dumps(out))
    missing = [f for f, p in out.items() if p is None]
    if missing:
        sys.stderr.write("No physical model found for: " + ", ".join(missing) + "\n")


if __name__ == "__main__":
    main()
