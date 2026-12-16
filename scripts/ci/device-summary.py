#!/usr/bin/env python3
"""Summarises Firebase Test Lab device-test results (.github/workflows/device-test.yml).

Reads every result.txt the device test (DeviceLaunchTest) wrote, with the device.txt and
screen.png beside it, checks the screenshot with screen-check.py, and prints a Markdown table.
With --json FILE it also writes the rows as JSON (for docs/VERSIONS.md's "Real device" column).

A row passes on a real phone only when the game's log reached the title screen, the game was
still running 20 seconds later, and the screenshot shows a drawn screen: a real GPU has no
excuse for a blank screen. A pick whose reported GPU isn't the family it was chosen for is flagged.

Usage: device-summary.py <folder with downloaded results> [--json out.json]
"""
import json
import pathlib
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent


def kv(path):
    out = {}
    if path.is_file():
        for line in path.read_text(errors="replace").splitlines():
            if "=" in line:
                k, v = line.split("=", 1)
                out[k.strip()] = v.strip()
    return out


def screen(png):
    if not png.is_file():
        return "none", ""
    r = subprocess.run([sys.executable, "-I", str(HERE / "screen-check.py"), str(png)], capture_output=True, text=True)
    verdict = (r.stdout or r.stderr).strip()
    return (verdict.split()[0] if verdict else "unknown"), verdict


def main(folder, json_out=None):
    rows = []
    for res in sorted(pathlib.Path(folder).rglob("result.txt")):
        d = res.parent
        r, dev = kv(res), kv(d / "device.txt")
        # The workflow puts each Test Lab run under <family>-<group>/.
        run_dir = next((p.name for p in d.parents if p.parent == pathlib.Path(folder)), "")
        fam = run_dir.split("-")[0] if run_dir else ""
        gpu = dev.get("gl_renderer", "unknown")
        drawn, verdict = screen(d / "screen.png")
        ok = r.get("status") == "pass" and drawn == "drawn"
        if r.get("status") == "pass" and drawn != "drawn":
            result = "⚠️ title screen by log, screen " + ("blank" if drawn == "blank" else "not captured")
        else:
            result = "✅ title screen, screen drawn" if ok else "❌ " + r.get("status", "no result")
        mismatch = fam and fam not in ("", "xclipse", "powervr") and fam.lower() not in gpu.lower()
        rows.append({
            "family": fam, "device": dev.get("model", ""), "android": dev.get("android", ""), "gpu": gpu,
            "vulkan": dev.get("vulkan", ""), "version": r.get("version", ""), "loader": r.get("loader", ""),
            "api": r.get("api", ""), "pass": ok, "result": result, "detail": r.get("detail", ""),
            "launcher": r.get("launcher", ""), "backend": r.get("backend", ""), "screen": verdict,
            "gpu_mismatch": bool(mismatch), "label": d.name,
            "vulkan_driver": r.get("vulkan_driver", ""), "vulkan_loaded": r.get("vulkan_loaded", ""),
            "vulkan_result": r.get("vulkan_result", ""), "driver_check": r.get("driver_check", ""),
        })
    passed = sum(r["pass"] for r in rows)
    print(f"**{passed} of {len(rows)} real-device launches reached a drawn title screen.**\n")
    devices = {}
    for r in rows:
        devices.setdefault(r["device"], r)
    if devices:
        print("| Device | Android | GPU (reported by the phone) | Vulkan |")
        print("|---|---|---|---|")
        for name, r in devices.items():
            flag = " ⚠️ not the family it was picked for" if r["gpu_mismatch"] else ""
            print(f"| {name} | {r['android']} | {r['gpu']}{flag} | {r['vulkan']} |")
        print()
    print("| Device | Version | Loader | Graphics API | Result | Detail |")
    print("|---|---|---|---|---|---|")
    for r in rows:
        detail = " ".join(x for x in (r["detail"], r["launcher"], r["backend"]) if x).replace("|", "/")[:300]
        print(f"| {r['device']} | {r['version']} | {r['loader']} | {r['api']} | {r['result']} | {detail} |")
    vk = [r for r in rows if r["api"] == "vulkan" or r["vulkan_result"]]
    if vk:
        print("\n**Vulkan driver and result** (system driver first; Turnip only when it fails):\n")
        print("| Device | Version | Graphics API | Driver chosen | Driver loaded | Result | Driver check |")
        print("|---|---|---|---|---|---|---|")
        for r in vk:
            cells = [r["device"], r["version"], r["api"], r["vulkan_driver"][:120], r["vulkan_loaded"], r["vulkan_result"][:160], r["driver_check"][:160]]
            print("| " + " | ".join(c.replace("|", "/") for c in cells) + " |")
    if json_out:
        pathlib.Path(json_out).write_text(json.dumps(rows, indent=1))
    return 0 if rows and passed == len(rows) else 1


if __name__ == "__main__":
    args = sys.argv[1:]
    j = None
    if "--json" in args:
        i = args.index("--json"); j = args[i + 1]; del args[i:i + 2]
    sys.exit(main(args[0], j))
