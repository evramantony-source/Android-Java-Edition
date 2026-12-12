#!/usr/bin/env python3
"""Writes Verdant's default control layout (controls/src/main/assets/controls/verdant_default.json).

It is Zalith Launcher 2's default layout (same layers, keys, styles and file format, so it opens in
Zalith's editor too), with every button given a size in dp and a spot worked out for the smallest
landscape safe area Verdant supports, 540x320 dp: a 5" 16:9 phone minus a display cutout. Positions
in the format are a share of the room beside the button, so on any larger screen the gaps between
buttons only grow; nothing overlaps from a 5" phone to a tablet (LayoutGeometryTest checks this).

    python3 scripts/controls/default-layout.py
"""
import json, os, sys

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
UPSTREAM = os.path.join(ROOT, "third_party/zalith/ZalithLauncher/src/main/assets/default_layout.json")
OUT = os.path.join(ROOT, "controls/src/main/assets/controls/verdant_default.json")
W, H = 540, 320  # smallest landscape safe area, dp
ROUNDED = "cac8c754ffa0"

def frac(pos, size, room):
    if pos == "R" or pos == "B":
        return 10000
    if pos == 0:
        return 0
    return int(round(pos / (room - size) * 10000))

def main():
    d = json.load(open(UPSTREAM, encoding="utf-8"))
    by_label = {}
    for layer in d["layers"]:
        for b in layer.get("normalButtons", []):
            by_label[b["text"]["default"]] = b
    gap = 4
    row2 = 40 + gap
    # label -> (new label, x, y, w, h, visibility)
    plan = {
        "GUI": ("GUI", "R", 0, 64, 40, None),
        "Esc": ("Esc", 0, 0, 64, 40, None),
        "F3": ("F3", 68, 0, 64, 40, None),
        "F5": ("F5", 136, 0, 64, 40, None),
        "Tab": ("Tab", 0, row2, 64, 40, None),
        "T": ("Chat", 68, row2, 64, 40, None),
        "IME": ("Keys", 136, row2, 64, 40, None),
        "Ctrl": ("Sprint", 204, row2, 64, 40, None),
        "Alt": ("Alt", 272, row2, 64, 40, None),
        "E": ("E", "R", row2, 56, 40, None),
        # layer "layer2": 2x2 block bottom right, in game only
        "PRI": ("Attack", W - 64 - 6 - 64, H - 52 - 6 - 52, 64, 52, "in_game"),
        "SEC": ("Use", "R", H - 52 - 6 - 52, 64, 52, "in_game"),
        "□": ("Sneak", W - 64 - 6 - 64, "B", 64, 52, "in_game"),
        "■": ("Jump", "R", "B", 64, 52, "in_game"),
    }
    missing = set(plan) - set(by_label)
    if missing:
        sys.exit(f"upstream layout changed, buttons not found: {missing}")
    for old, (label, x, y, w, h, vis) in plan.items():
        b = by_label[old]
        b["text"] = {"default": label, "matchQueue": []}
        b["position"] = {"x": frac(x, w, W), "y": frac(y, h, H)}
        b["buttonSize"] = {"type": "dp", "widthDp": float(w), "heightDp": float(h),
                           "widthPercentage": 1000, "heightPercentage": 1000,
                           "widthReference": "screen_height", "heightReference": "screen_height"}
        b["buttonStyle"] = ROUNDED
        if vis:
            b["visibilityType"] = vis
    for layer in d["layers"]:
        for j in layer.get("joystickButtons", []):
            # 120 dp, bottom left, a little in from the edges
            j["sizeType"] = "dp"; j["sizeDp"] = 120.0
            j["position"] = {"x": 300, "y": 9200}
    d["info"]["name"] = {"default": "default", "matchQueue": d["info"]["name"]["matchQueue"]}
    d["info"]["author"] = {"default": "Verdant (from MovTery's Zalith Launcher 2 layout)", "matchQueue": []}
    d["info"]["description"] = {"default": "Sized in dp for landscape screens from 5\" phones to tablets; no buttons overlap.", "matchQueue": []}
    d["info"]["versionName"] = "verdant-1"
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    with open(OUT, "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, indent=1)
        f.write("\n")
    print("wrote", os.path.relpath(OUT, ROOT))

if __name__ == "__main__":
    main()
