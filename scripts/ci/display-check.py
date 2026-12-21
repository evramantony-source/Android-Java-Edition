#!/usr/bin/env python3
"""Checks the game's display and touch input from the CI display test (scripts/ci/emulator-run.sh
with DISPLAY_SCALE set). The game activity (debug build) writes files/ci/display.txt every second:
orientation, view/framebuffer/window sizes, control boxes and the recent input it sent to the game.

  display-check.py layout display.txt <scale%> [sdl]   orientation landscape, framebuffer = surface x scale
                                                       on every path (GLFW, SDL), one overlay, no overlapping controls
  display-check.py size display.txt                    prints "W H" of the game view in px
  display-check.py fill screenshot.png                 the game image fills a landscape screen (no black bands)
  display-check.py slide before.txt after.txt DX DY    virtual mouse (slide): the pointer moved by about the
                                                       finger's movement, then a tap clicked where it was
  display-check.py click after.txt TX TY EX EY         direct touch (click): a tap at TX,TY clicked there and a
                                                       drag ending at EX,EY held the button down and released it there
  display-check.py scroll after.txt                    a scroll (two fingers or mouse wheel) reached the game
  display-check.py key after.txt GLFWKEY               a layout button's key was pressed and released
  display-check.py boxcentre display.txt LABEL         prints the screen px centre of the control LABEL

Positions are screen px; every one the game got must equal the screen position times the
framebuffer/surface factor (the resolution scale). Exits 1 with the reasons when a check fails.
"""
import importlib.util
import os
import re
import sys


def read(path):
    kv, sent, boxes = {}, [], []
    for line in open(path, encoding="utf-8", errors="replace"):
        line = line.rstrip("\n")
        if line.startswith("sent "):
            sent.append(line[5:])
        elif line.startswith("box "):
            boxes.append(line[4:])
        elif "=" in line:
            k, v = line.split("=", 1)
            kv[k] = v
    return kv, sent, boxes


def wh(v):
    m = re.match(r"(-?\d+)x(-?\d+)", v or "")
    return (int(m.group(1)), int(m.group(2))) if m else (0, 0)


def xy(v):
    m = re.match(r"(-?\d+),(-?\d+)", v or "")
    return (int(m.group(1)), int(m.group(2))) if m else None


def even_scaled(n, scale):
    return max(2, int(n * scale / 100)) & ~1


errors = []


def need(cond, msg):
    print(("  ok   " if cond else "  FAIL ") + msg)
    if not cond:
        errors.append(msg)


def factors(kv):
    vw, vh = wh(kv.get("view"))
    bw, bh = wh(kv.get("buffer"))
    return (bw / vw if vw else 1.0), (bh / vh if vh else 1.0)


def near(a, b, tol):
    return abs(a - b) <= tol


def layout(path, scale, sdl):
    kv, _, boxes = read(path)
    vw, vh = wh(kv.get("view")); bw, bh = wh(kv.get("buffer"))
    need(kv.get("orientation") == "landscape", f"activity is landscape (orientation={kv.get('orientation')}, rotation={kv.get('rotation')})")
    need(kv.get("requested") == "6", f"requested orientation stays sensorLandscape (6); got {kv.get('requested')}, SDL asked for {kv.get('sdlAsked', '-')}")
    need(vw > vh > 0, f"game view is landscape: {vw}x{vh}")
    rw, rh = wh(kv.get("root"))
    need((vw, vh) == (rw, rh), f"game view fills the window: view {vw}x{vh}, window {rw}x{rh}")
    need(kv.get("custom") == "false", "no custom resolution set")
    need(kv.get("scale") == str(scale), f"resolution scale is {scale}% (got {kv.get('scale')})")
    need((bw, bh) == (even_scaled(vw, scale), even_scaled(vh, scale)), f"framebuffer {bw}x{bh} = surface {vw}x{vh} x {scale}%")
    need(kv.get("engine") == f"{bw}x{bh}", f"size sent to the game {kv.get('engine')} = framebuffer")
    need(kv.get("glfw") == f"{bw}x{bh}", f"GLFW window/framebuffer size {kv.get('glfw')} = framebuffer")
    if sdl:
        need(kv.get("sdl") == "true", "the game window is an SDL window")
        need(kv.get("sdlSize") == f"{bw}x{bh}", f"SDL window/framebuffer size {kv.get('sdlSize')} = framebuffer")
    need(kv.get("overlays") == "1", f"one control overlay on screen (got {kv.get('overlays')})")
    need(int(kv.get("controls", "0")) > 0, f"controls laid out: {kv.get('controls')} boxes in the safe area")
    need(kv.get("overlaps", "x").split(" ")[0] == "0", f"no overlapping controls ({kv.get('overlaps')})")
    for b in boxes:
        print("       " + b)


def fill(png):
    here = os.path.dirname(os.path.abspath(__file__))
    spec = importlib.util.spec_from_file_location("screen_check", os.path.join(here, "screen-check.py"))
    sc = importlib.util.module_from_spec(spec); spec.loader.exec_module(sc)
    w, h, bpp, rows = sc.read_png(png)
    need(w > h, f"screenshot is landscape: {w}x{h}")
    # A 4x4 grid: the title screen's panorama is behind every cell, so none may be (nearly) all black.
    # The portrait bug left the top 55 % black; a framebuffer smaller than the surface leaves bands.
    worst = []
    for gy in range(4):
        for gx in range(4):
            black = total = 0
            for y in range(gy * h // 4, (gy + 1) * h // 4, 4):
                r = rows[y]
                for x in range(gx * w // 4, (gx + 1) * w // 4, 4):
                    i = x * bpp
                    total += 1
                    if r[i] < 10 and r[i + 1] < 10 and r[i + 2] < 10:
                        black += 1
            share = black / max(1, total)
            worst.append(share)
            if share > 0.85:
                errors.append(f"cell {gx},{gy} is {share:.0%} black")
    need(max(worst) <= 0.85, f"game image fills the screen (blackest of 16 cells: {max(worst):.0%} black)")


def sent_events(sent, kind):
    return [s for s in sent if s.startswith(kind + " ")]


def slide(before, after, dx, dy):
    kv0, _, _ = read(before)
    kv, sent, _ = read(after)
    fx, fy = factors(kv)
    vw, vh = wh(kv.get("view"))
    p0, p1 = xy(kv0.get("pointer")), xy(kv.get("pointer"))
    need(kv.get("mouseMode") == "SLIDE", f"mouse mode is slide ({kv.get('mouseMode')})")
    need(p0 is not None and p1 is not None, f"pointer before {p0}, after {p1}")
    if p0 and p1:
        # The finger's first few px (touch slop) don't move the pointer.
        tol = 0.04 * vw + 24 * float(kv.get("density", "1"))
        need(near(p1[0] - p0[0], dx, tol) and near(p1[1] - p0[1], dy, tol),
             f"pointer moved by {p1[0] - p0[0]},{p1[1] - p0[1]} px for a {dx},{dy} px drag (tolerance {tol:.0f})")
    cursors = sent_events(sent, "cursor")
    need(len(cursors) >= 3, f"cursor positions sent to the game while dragging: {len(cursors)}")
    downs = [s for s in sent if s.startswith("button 0 down")]
    ups = [s for s in sent if s.startswith("button 0 up")]
    need(len(downs) >= 1 and len(ups) >= 1, f"tap clicked the left button: {downs[-1:] + ups[-1:]}")
    if downs and p1:
        at = xy(downs[-1].split("@")[1])
        exp = (p1[0] * fx, p1[1] * fy)
        need(at is not None and near(at[0], exp[0], 2) and near(at[1], exp[1], 2),
             f"click at game {at} = pointer {p1} x {fx:.3f},{fy:.3f} = {exp[0]:.0f},{exp[1]:.0f}")


def click(after, tx, ty, ex, ey):
    kv, sent, _ = read(after)
    fx, fy = factors(kv)
    need(kv.get("mouseMode") == "CLICK", f"mouse mode is click ({kv.get('mouseMode')})")
    downs = [s for s in sent if s.startswith("button 0 down")]
    ups = [s for s in sent if s.startswith("button 0 up")]
    need(len(downs) >= 2 and len(ups) >= 2, f"a tap and a drag each pressed and released the left button: {len(downs)} down, {len(ups)} up")
    if downs and ups:
        tap = xy(downs[0].split("@")[1])
        need(tap is not None and near(tap[0], tx * fx, 3) and near(tap[1], ty * fy, 3),
             f"tap at screen {tx},{ty} clicked game {tap} (expected {tx * fx:.0f},{ty * fy:.0f})")
        end = xy(ups[-1].split("@")[1])
        need(end is not None and near(end[0], ex * fx, 3) and near(end[1], ey * fy, 3),
             f"drag released at game {end} (expected {ex * fx:.0f},{ey * fy:.0f})")
    p = xy(kv.get("pointer"))
    need(p is not None and near(p[0], ex, 3) and near(p[1], ey, 3), f"pointer followed the finger to {p} (expected {ex},{ey})")


def scroll(after):
    _, sent, _ = read(after)
    sc = sent_events(sent, "scroll")
    need(any(abs(float(s.split()[1].split(",")[1])) > 0 for s in sc), f"scroll reached the game: {sc[-2:]}")


def key(after, code):
    _, sent, _ = read(after)
    keys = [s for s in sent if s.startswith(f"key {code} ")]
    need(any(s.endswith("down") for s in keys) and any(s.endswith("up") for s in keys), f"key {code} pressed and released: {keys}")


def pad(path, family, hidden, prompts=None):
    """Controller presets: which controller the game thinks is connected and whether the touch layer hides."""
    kv, _, _ = read(path)
    need(kv.get("pad") == family, f"controller connected: pad={kv.get('pad')} (want {family}), profile={kv.get('padProfile')}")
    want = "WhenGamepad" if hidden == "hidden" else "None"
    need(kv.get("hideWhen") == want, f"touch controls {'hidden' if hidden == 'hidden' else 'shown'}: hideWhen={kv.get('hideWhen')}")
    if prompts is not None:
        need(kv.get("padPrompts") == prompts, f"button prompts showing={kv.get('padPrompts')} (want {prompts})")


def boxcentre(path, label):
    kv, _, boxes = read(path)
    l, t, r, b = (int(v) for v in (kv.get("cutout") or "0,0,0,0").split(","))
    for line in boxes:
        m = re.match(r"(\S+)\[[^]]*\] (-?\d+),(-?\d+) (\d+)x(\d+)", line)
        if m and m.group(1) == label:
            x, y, w, h = map(int, m.groups()[1:])
            print(l + x + w // 2, t + y + h // 2); return
    sys.exit(f"no control {label}")


def main():
    cmd = sys.argv[1]
    if cmd == "boxcentre":
        boxcentre(sys.argv[2], sys.argv[3]); return
    if cmd == "size":
        kv, _, _ = read(sys.argv[2]); print(*wh(kv.get("view"))); return
    if cmd == "layout":
        layout(sys.argv[2], int(sys.argv[3]), len(sys.argv) > 4 and sys.argv[4] == "sdl")
    elif cmd == "fill":
        fill(sys.argv[2])
    elif cmd == "slide":
        slide(sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5]))
    elif cmd == "click":
        click(sys.argv[2], *map(int, sys.argv[3:7]))
    elif cmd == "scroll":
        scroll(sys.argv[2])
    elif cmd == "key":
        key(sys.argv[2], int(sys.argv[3]))
    elif cmd == "pad":
        pad(sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5] if len(sys.argv) > 5 else None)
    elif cmd == "scrollonly":
        scroll(sys.argv[2])
        _, sent, _ = read(sys.argv[2])
        need(not any(s.startswith("button ") for s in sent), f"no click sent: {[s for s in sent if s.startswith('button ')]}")
    else:
        sys.exit(f"unknown check {cmd}")
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()
