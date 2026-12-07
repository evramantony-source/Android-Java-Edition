#!/usr/bin/env python3
"""Sanity check of the arm64-v8a APK, the one phones install (no arm64 device runs in CI).

Fails (exit 1) when anything a phone needs is missing or built for the wrong CPU:
  - native libraries in lib/arm64-v8a: the launcher/JVM core, every renderer library the engine's
    renderer list names (engine/.../renderer/Renderers.kt), and the Vulkan path;
  - every native library is a 64-bit ARM (AArch64) ELF file, and no other ABI is packed;
  - LWJGL: for every bundled LWJGL version, lwjgl.jar, lwjgl-vulkan.jar and the arm64 natives;
  - Java runtimes 8, 17, 21 and 25: universal.tar.xz, bin-arm64.tar.xz and version, and the
    runtime's `release` file says that Java version for aarch64;
  - R8 kept every class the native code calls by name (scripts/check-jni-classes.sh).
Writes a Markdown report to $GITHUB_STEP_SUMMARY.

Usage: scripts/ci/check-arm64-apk.py app-arm64-release.apk
"""
import io, lzma, os, re, subprocess, sys, tarfile, zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
JAVA = [8, 17, 21, 25]
# The launcher's JVM and game process (Zalith's native side) and audio, input and AWT.
CORE = ["libpojavexec.so", "libpojavexec_awt.so", "libawt_headless.so", "libawt_xawt.so", "libjsound.so",
        "libopenal.so", "liblinkerhook.so", "libexithook.so", "libbytehook.so", "libc++_shared.so",
        "libunpack200.so", "libjnidispatch.so"]
# Vulkan path: device capability check (Graphics compatibility screen) and the bundled Turnip driver.
VULKAN = ["libvulkan_check.so", "libvulkan_freedreno.so"]
LWJGL_NATIVES = ["liblwjgl.so", "liblwjgl_opengl.so", "libfreetype.so"]


def renderer_libraries():
    src = open(os.path.join(ROOT, "engine/src/main/java/dev/verdant/engine/renderer/Renderers.kt")).read()
    return sorted(set(re.findall(r'override val (?:library|egl) = "(lib[^"]+\.so)"', src)))


def elf_arch(data):
    if data[:4] != b"\x7fELF": return "not ELF"
    cls = {1: "32-bit", 2: "64-bit"}.get(data[4], "?")
    machine = int.from_bytes(data[18:20], "little")
    return {183: "AArch64", 40: "ARM", 62: "x86_64", 3: "x86"}.get(machine, f"machine {machine}") + " " + cls


def main(apk):
    z = zipfile.ZipFile(apk)
    names = set(z.namelist())
    problems, md = [], ["## arm64 APK check", "", f"`{os.path.basename(apk)}`", ""]

    def section(title, rows):
        md.extend([f"### {title}", "", "| Item | Result |", "|---|---|"] + [f"| {a} | {b} |" for a, b in rows] + [""])

    # ABIs
    abis = sorted({n.split("/")[1] for n in names if n.startswith("lib/") and n.count("/") >= 2})
    if abis != ["arm64-v8a"]:
        problems.append(f"lib/ holds {abis}, expected only arm64-v8a")
    # Native libraries
    libs = {n.split("/")[-1]: n for n in names if n.startswith("lib/arm64-v8a/") and n.endswith(".so")}
    rows = []
    for group, wanted in (("core", CORE), ("renderer", renderer_libraries()), ("Vulkan", VULKAN)):
        for lib in wanted:
            if lib in libs:
                rows.append((f"{lib} ({group})", "✅"))
            else:
                rows.append((f"{lib} ({group})", "❌ missing")); problems.append(f"missing lib/arm64-v8a/{lib} ({group})")
    wrong = [f"{l}: {a}" for l, n in sorted(libs.items()) if (a := elf_arch(z.read(n)[:64])) != "AArch64 64-bit"]
    rows.append((f"all {len(libs)} libraries are AArch64 64-bit", "✅" if not wrong else "❌ " + "; ".join(wrong)))
    problems += [f"wrong CPU: {w}" for w in wrong]
    section("Native libraries", rows)

    # LWJGL
    rows = []
    versions = sorted({n.split("/")[3] for n in names if n.startswith("assets/app_runtime/lwjgl/") and n.count("/") >= 4})
    if not versions:
        problems.append("no LWJGL in assets/app_runtime/lwjgl")
    for v in versions:
        base = f"assets/app_runtime/lwjgl/{v}"
        need = [f"{base}/lwjgl.jar", f"{base}/lwjgl-vulkan.jar"] + [f"{base}/natives/arm64-v8a/{l}" for l in LWJGL_NATIVES]
        miss = [n.split("/", 4)[-1] for n in need if n not in names]
        bad = [n.split("/")[-1] for n in names if n.startswith(f"{base}/natives/arm64-v8a/") and n.endswith(".so") and elf_arch(z.read(n)[:64]) != "AArch64 64-bit"]
        count = sum(1 for n in names if n.startswith(f"{base}/natives/arm64-v8a/"))
        rows.append((f"LWJGL {v}", "✅ lwjgl, lwjgl-vulkan, " + f"{count} arm64 natives" if not miss and not bad else "❌ " + ", ".join(miss + [f"{b} not AArch64" for b in bad])))
        problems += [f"LWJGL {v}: missing {m}" for m in miss] + [f"LWJGL {v}: {b} not AArch64" for b in bad]
    section("LWJGL", rows)

    # Java runtimes
    rows = []
    for major in JAVA:
        base = f"assets/runtimes/jre-{major}"
        need = [f"{base}/universal.tar.xz", f"{base}/bin-arm64.tar.xz", f"{base}/version"]
        miss = [n.split("/")[-1] for n in need if n not in names]
        if miss:
            rows.append((f"Java {major}", "❌ missing " + ", ".join(miss))); problems.append(f"Java {major}: missing {', '.join(miss)}"); continue
        rel = None
        with tarfile.open(fileobj=io.BytesIO(z.read(f"{base}/bin-arm64.tar.xz")), mode="r:xz") as t:
            for m in t:
                if m.isfile() and m.name.lstrip("./") == "release":
                    rel = t.extractfile(m).read().decode("utf-8", "replace"); break
        f = dict((k, v.strip().strip('"')) for k, _, v in (l.partition("=") for l in (rel or "").splitlines()) if k)
        ver, arch = f.get("JAVA_VERSION", "?"), f.get("OS_ARCH", "?")
        vmajor = ver.split(".")[1] if ver.startswith("1.") else re.split(r"[.+_-]", ver)[0]
        ok = vmajor == str(major) and arch in ("aarch64", "arm64")
        version = z.read(f"{base}/version").decode().strip()
        rows.append((f"Java {major}", f"{'✅' if ok else '❌'} {ver} for {arch} (bundle {version})"))
        if not ok: problems.append(f"Java {major}: runtime says {ver} for {arch}")
    section("Java runtimes", rows)

    # R8 keep check
    r = subprocess.run([os.path.join(ROOT, "scripts/check-jni-classes.sh"), apk], capture_output=True, text=True)
    out = (r.stdout + r.stderr).strip().splitlines()
    section("R8 keep check", [("classes the native code calls by name are in the dex", ("✅ " if r.returncode == 0 else "❌ ") + (out[-1] if out else ""))])
    if r.returncode != 0:
        problems.append("R8 keep check failed: " + " / ".join(out[-5:]))

    if problems:
        md += ["### Problems", ""] + [f"- {p}" for p in problems]
    text = "\n".join(md) + "\n"
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        open(os.environ["GITHUB_STEP_SUMMARY"], "a").write(text)
    for p in problems:
        print(f"::error title=arm64 APK::{p}")
    return 1 if problems else 0


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    sys.exit(main(sys.argv[1]))
