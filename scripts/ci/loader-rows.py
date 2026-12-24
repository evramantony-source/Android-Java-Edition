#!/usr/bin/env python3
"""Launch-test rows for every mod loader on the newest Minecraft release it has builds for.

The CI hook installs the build the launcher itself picks in "Create instance" (the same code), so
these rows fail when that pick can't start the game. They run every Monday and on CI pushes
(.github/workflows/launch-test.yml, standard rows). OptiFine gets a second row when its newest
Minecraft version only has previews: the newest version with a finished build.

Prints a JSON list of matrix rows. A loader whose site doesn't answer is reported and gets a row for
the newest release anyway, so it can't drop out of the check unnoticed.

Usage: scripts/ci/loader-rows.py manifest.json
"""
import json
import re
import sys
import urllib.request

UA = {"User-Agent": "VerdantLauncher-CI/1.0"}


def get(url):
    for attempt in range(4):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30) as r:
                return r.read().decode("utf-8", "replace")
        except Exception as e:  # noqa: BLE001 - reported below
            last = e
    raise last


def neoforge_prefix(mc):
    """1.21.1 -> 21.1. ; 26.4 -> 26.4.0. ; 26.4.1 -> 26.4.1. (as ForgeLikeProvider.neoForgeFor)."""
    p = mc.split(".")
    if p[0] == "1":
        return f"{p[1]}.{p[2] if len(p) > 2 else 0}."
    return mc + (".0." if len(p) == 2 else ".")


def versions_with_builds(loader, releases):
    """Releases the loader has a build for, newest first (at least the newest one; not a full list)."""
    if loader in ("fabric", "quilt"):
        base = {"fabric": "https://meta.fabricmc.net/v2", "quilt": "https://meta.quiltmc.org/v3"}[loader]
        for r in releases[:12]:
            if json.loads(get(f"{base}/versions/loader/{r}")):
                return [r]
        return []
    if loader == "legacy_fabric":
        games = {g["version"] for g in json.loads(get("https://meta.legacyfabric.net/v2/versions/game")) if g["stable"]}
        return [r for r in releases if r in games]
    if loader == "forge":
        have = set(re.findall(r"<version>([^<-]+)-", get("https://maven.minecraftforge.net/net/minecraftforge/forge/maven-metadata.xml")))
        return [r for r in releases if r in have]
    if loader == "neoforge":
        all_ = json.loads(get("https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge"))["versions"]
        return [r for r in releases if any(v.startswith(neoforge_prefix(r)) for v in all_)]
    raise ValueError(loader)


def optifine(releases):
    files = re.findall(r"adloadx\?f=([^\"'&]+\.jar)", get("https://optifine.net/downloads"))
    def game(f):
        return f.removeprefix("preview_").removeprefix("OptiFine_").split("_")[0]
    any_ = {game(f) for f in files}
    done = {game(f) for f in files if not f.startswith("preview_")}
    first = next((r for r in releases if r in any_), None)
    finished = next((r for r in releases if r in done), None)
    return list(dict.fromkeys(v for v in (first, finished) if v))


def row(loader, display, mc):
    # 26.x can't be drawn by the emulator's GPU (docs/TEST_REPORT.md).
    limit = int(mc.split(".")[0]) >= 26
    return {
        "name": f"Launcher's pick: {display} {mc}" + (" (to renderer)" if limit else ""),
        "version": mc, "loader": loader, "api": "opengl",
        "gpu": "swangle_indirect" if limit else "swiftshader_indirect",
        "limit": "renderer" if limit else "", "timeout": 60,
    }


def main(path):
    releases = [v["id"] for v in json.load(open(path))["versions"] if v["type"] == "release"]
    rows = []
    for loader, display in (("fabric", "Fabric"), ("quilt", "Quilt"), ("forge", "Forge"), ("neoforge", "NeoForge"),
                            ("optifine", "OptiFine"), ("legacy_fabric", "Legacy Fabric")):
        try:
            found = optifine(releases) if loader == "optifine" else versions_with_builds(loader, releases)[:1]
            if not found:
                raise RuntimeError("no build for any release")
        except Exception as e:  # noqa: BLE001
            print(f"::warning title={display}::couldn't read its version list ({e}); testing {releases[0]}", file=sys.stderr)
            found = [releases[0]]
        rows += [row(loader, display, mc) for mc in found]
    print(json.dumps(rows, separators=(",", ":")))


if __name__ == "__main__":
    main(sys.argv[1])
