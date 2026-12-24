#!/usr/bin/env python3
"""Builds the launch-test matrix for the version coverage run (.github/workflows/launch-test.yml).

Every release, beta and alpha in Mojang's version manifest gets a vanilla row, plus loader rows
for the Minecraft versions each loader is most used with. Versions from 26.x on can't be drawn by
the emulator's GPU, so their rows run with LIMIT=renderer (scripts/ci/emulator-run.sh).

Prints the matrix as JSON ({"include": [...]}) for $GITHUB_OUTPUT.

Usage: scripts/ci/version-matrix.py manifest.json
"""
import json
import re
import sys

# Loader rows: (loader id for the CI hook, display name, Minecraft versions). "newest:1.21" means
# the newest release of the 1.21 line in the manifest; "release" the newest release.
LOADERS = [
    ("fabric", "Fabric", ["1.14.4", "1.16.5", "1.20.1", "newest:1.21", "release"]),
    ("quilt", "Quilt", ["1.20.1", "newest:1.21", "release"]),
    ("forge", "Forge", ["1.7.10", "1.8.9", "1.12.2", "1.16.5", "1.18.2", "1.20.1", "newest:1.21", "release"]),
    ("neoforge", "NeoForge", ["1.21.1", "newest:1.21", "release"]),
    ("optifine", "OptiFine", ["1.8.9", "1.12.2", "1.16.5", "1.20.1"]),
    ("legacy_fabric", "Legacy Fabric", ["1.8.9", "1.12.2"]),
    # Cleanroom is not offered in v1.0 (D-048), so it has no row.
]
# Loader installs run their installer in the emulator; give them longer.
LOADER_TIMEOUT = 50
VANILLA_TIMEOUT = 30


# One per pack-format era: 1 (1.8), 3 (1.12), 6 (1.16), 15 (1.20.1), and the newest 1.21.x.
PACK_VERSIONS = ["1.8.9", "1.12.2", "1.16.5", "1.20.1", "newest:1.21"]
# Quick play into a world exists from 1.20; the first and the newest that the emulator can draw.
SEED_VERSIONS = ["1.20.1", "newest:1.21"]


def beyond_emulator(version):
    """26.x and later need GPU features no emulator GPU mode offers (docs/TEST_REPORT.md)."""
    m = re.match(r"^(\d+)\.", version)
    return bool(m) and int(m.group(1)) >= 26


def row(name, version, loader, timeout, pack="", seed=""):
    limit = beyond_emulator(version)
    return {
        "pack": pack,
        "seed": seed,
        "name": name + (" (to renderer)" if limit else ""),
        "version": version,
        "loader": loader,
        "api": "opengl",
        "gpu": "swangle_indirect" if limit else "swiftshader_indirect",
        "limit": "renderer" if limit else "",
        "timeout": timeout,
    }


def main(path):
    versions = json.load(open(path))["versions"]
    ids = {v["id"] for v in versions}
    releases = [v["id"] for v in versions if v["type"] == "release"]

    def resolve(spec):
        if spec == "release":
            return releases[0]
        if spec.startswith("newest:"):
            line = spec.split(":", 1)[1]
            return next((r for r in releases if r == line or r.startswith(line + ".")), None)
        return spec if spec in ids else None

    rows = []
    for v in versions:  # newest first, as the manifest lists them
        if v["type"] in ("release", "old_beta", "old_alpha"):
            rows.append(row(v["id"], v["id"], "vanilla", VANILLA_TIMEOUT))
    for loader, display, specs in LOADERS:
        seen = set()
        for spec in specs:
            mc = resolve(spec)
            if mc and mc not in seen:
                seen.add(mc)
                rows.append(row(f"{display} {mc}", mc, loader, LOADER_TIMEOUT))
    # Resource Pack Creator: a pack made from the version's own jar, installed and turned on the
    # way "Test in game" does it; the row passes only if the game's log shows the pack loaded.
    seen = set()
    for spec in PACK_VERSIONS:
        mc = resolve(spec)
        if mc and mc not in seen and not beyond_emulator(mc):
            seen.add(mc)
            rows.append(row(f"Resource pack {mc}", mc, "vanilla", VANILLA_TIMEOUT, pack="1"))
    # Seeds: a world made from a saved seed, started straight into it (quick play, 1.20+).
    for spec in SEED_VERSIONS:
        mc = resolve(spec)
        if mc and not beyond_emulator(mc):
            rows.append(row(f"Seed world {mc}", mc, "vanilla", VANILLA_TIMEOUT, seed="1"))
    if len(rows) > 256:
        sys.exit(f"{len(rows)} rows: GitHub allows at most 256 jobs in one matrix")
    print(json.dumps({"include": rows}, separators=(",", ":")))


if __name__ == "__main__":
    main(sys.argv[1])
