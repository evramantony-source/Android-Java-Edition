#!/usr/bin/env python3
"""Checks the Java download sources in compat/overrides.json ("javaSources") against the real files.

For every Java version in MAJORS and every CPU in ARCHES it resolves each source the same way the
app does (engine/.../runtime/JavaDownloader.kt: same {major}/{arch} substitution, same CPU
spellings, newest 30 releases, first matching asset, GitHub's published SHA-256 required; for
"github-files", the folder's universal.tar.xz and bin-<cpu>.tar.xz with GitHub's git SHA-1), then:
  - downloads the file(s) and compares each checksum with the published or configured one;
  - opens the .tar.xz and reads its `release` file, which must say that Java version and CPU
    (the app refuses the runtime otherwise).

Fails (exit 1) when:
  - a configured source points at something that no longer resolves, downloads or matches its
    SHA-256 (a dead link must be noticed before a new Minecraft needs it);
  - a Java version and CPU has no working source at all;
  - a Java version and CPU has fewer than MIN_SOURCES working sources (no fallback).
Writes a Markdown table to $GITHUB_STEP_SUMMARY and a JSON report to the path given by --report.

Usage: scripts/ci/check-java-sources.py [--report java-sources.json] [--majors 8,17,21,25]
       scripts/ci/check-java-sources.py --inventory owner/repo[,owner/repo...]
         lists the Java files in those repositories' newest releases (name, size, SHA-256 published
         or not), to find the right "asset" or "assetPattern" for a new source.
"""
import argparse, hashlib, io, json, lzma, os, re, sys, tarfile, tempfile, urllib.request, urllib.error

MAJORS = [8, 17, 21, 25]
ARCHES = ["arm64", "x86_64"]
MIN_SOURCES = 2
# Kept in step with JavaDownloader.ARCH_SPELLINGS.
ARCH_SPELLINGS = {
    "arm64": "(?:arm64|aarch64|arm64-v8a)", "x86_64": "(?:x86_64|amd64|x64)",
    "arm": "(?:arm(?!64)|aarch32|armv7|armeabi)", "x86": "(?:x86(?!_64)|i[3-6]86)",
}
# OS_ARCH values a runtime's `release` file may use for each CPU.
RELEASE_ARCH = {"arm64": {"aarch64", "arm64"}, "x86_64": {"x86_64", "amd64"}, "arm": {"arm", "aarch32"}, "x86": {"x86", "i386", "i686"}}
REPO = re.compile(r"^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+$")
UA = {"User-Agent": "verdant-java-source-check"}


def get(url, accept=None):
    h = dict(UA)
    if accept: h["Accept"] = accept
    tok = os.environ.get("GITHUB_TOKEN")
    if tok and url.startswith("https://api.github.com/"): h["Authorization"] = "Bearer " + tok
    return urllib.request.urlopen(urllib.request.Request(url, headers=h), timeout=120)


_releases = {}
def releases(repo):
    if repo not in _releases:
        with get(f"https://api.github.com/repos/{repo}/releases?per_page=30", "application/vnd.github+json") as r:
            _releases[repo] = json.load(r)
    return _releases[repo]


def candidate(src, major, arch):
    """(file names, [(url, algo, hex)], release or ref) the app would pick, or None. Raises when the app would refuse it."""
    t = src.get("type")
    if t == "url":
        if src.get("major") == major and src.get("arch") in (None, arch) and src.get("url") and src.get("sha256"):
            return os.path.basename(src["url"]), [(src["url"], "sha256", src["sha256"].lower())], "-"
        return None
    if t == "github-files":
        return github_files(src, major, arch)
    if t != "github-release":
        return None
    repo = src.get("repo") or ""
    if not REPO.match(repo):
        return None
    exact = src["asset"].replace("{major}", str(major)).replace("{arch}", arch) if src.get("asset") else None
    pattern = None
    if src.get("assetPattern"):
        pattern = re.compile(src["assetPattern"].replace("{major}", str(major)).replace("{arch}", ARCH_SPELLINGS.get(arch, re.escape(arch))))
    if exact is None and pattern is None:
        return None
    for rel in releases(repo):
        for a in rel.get("assets") or []:
            name = a.get("name") or ""
            if name != exact and not (pattern and pattern.search(name)):
                continue
            digest = a.get("digest") or ""
            if not digest.startswith("sha256:"):
                raise ValueError(f"{name} in {repo} has no published SHA-256 (the app refuses it)")
            return name, [(a["browser_download_url"], "sha256", digest[7:].lower())], rel.get("tag_name", "?")
    return None


def github_files(src, major, arch):
    repo = src.get("repo") or ""
    if not REPO.match(repo) or not src.get("path"):
        return None
    path = src["path"].replace("{major}", str(major)).replace("{arch}", arch).strip("/")
    ref = src.get("ref") or "main"
    try:
        with get(f"https://api.github.com/repos/{repo}/contents/{path}?ref={ref}", "application/vnd.github+json") as r:
            listing = json.load(r)
    except urllib.error.HTTPError as e:
        if e.code == 404: return None  # no such folder: this source has no Java for this version
        raise
    if not isinstance(listing, list):
        return None
    files = {o.get("name"): o for o in listing}
    want = ["universal.tar.xz", f"bin-{arch}.tar.xz"]
    if any(n not in files or not files[n].get("download_url") or not files[n].get("sha") for n in want):
        return None
    return " + ".join(want), [(files[n]["download_url"], "gitsha1", files[n]["sha"]) for n in want], f"{ref} ({path})"


def fetch(url, algo, expected):
    """Downloads [url] into a temporary file; returns (file, size) or raises ValueError on a checksum mismatch."""
    f = tempfile.TemporaryFile()
    with get(url) as r:
        while True:
            b = r.read(1 << 20)
            if not b: break
            f.write(b)
    size = f.tell()
    h = hashlib.sha256() if algo == "sha256" else hashlib.sha1(b"blob %d\0" % size)
    f.seek(0)
    while True:
        b = f.read(1 << 20)
        if not b: break
        h.update(b)
    got = h.hexdigest()
    if got != expected:
        f.close()
        raise ValueError(f"{os.path.basename(url)}: {algo} {got} doesn't match {expected}")
    f.seek(0)
    return f, size


def verify(parts, major, arch):
    """Downloads every part; returns (ok, detail)."""
    rel, total = None, 0
    for url, algo, expected in parts:
        try:
            f, size = fetch(url, algo, expected)
        except ValueError as e:
            return False, str(e)
        total += size
        with f:
            try:
                with tarfile.open(fileobj=f, mode="r:xz") as tar:
                    for m in tar:
                        if m.isfile() and m.name.lstrip("./") == "release":
                            rel = tar.extractfile(m).read().decode("utf-8", "replace"); break
            except (tarfile.TarError, lzma.LZMAError, EOFError) as e:
                return False, f"{os.path.basename(url)} is not a readable .tar.xz: {e}"
    if rel is None:
        return False, "no `release` file at the top of the archive (the app can't read its version)"
        fields = dict((k, v.strip().strip('"')) for k, _, v in (l.partition("=") for l in rel.splitlines()) if k)
        ver, osarch = fields.get("JAVA_VERSION", "?"), fields.get("OS_ARCH", "?")
        vmajor = ver.split(".")[1] if ver.startswith("1.") else re.split(r"[.+_-]", ver)[0]
        if vmajor != str(major):
            return False, f"archive is Java {ver}, not {major}"
        if osarch not in RELEASE_ARCH[arch]:
            return False, f"archive is for {osarch}, not {arch}"
        return True, f"Java {ver}, {osarch}, {total // (1 << 20)} MB, checksum{'s' if len(parts) > 1 else ''} OK"


def inventory(repos):
    md = ["## Java files in releases", ""]
    for repo in repos:
        md += [f"### {repo}", ""]
        try:
            rels = releases(repo)
        except (urllib.error.URLError, OSError, json.JSONDecodeError) as e:
            md += [f"Can't read releases: {e}", ""]; continue
        md += ["| Release | Published | File | Size | SHA-256 published |", "|---|---|---|---|---|"]
        n = 0
        for rel in rels:
            for a in rel.get("assets") or []:
                name = a.get("name", "")
                if not re.search(r"(?i)jre|jdk|java|runtime|openjdk", name): continue
                n += 1
                md.append(f"| {rel.get('tag_name')} | {(rel.get('published_at') or '')[:10]} | {name} | {a.get('size', 0) // (1 << 20)} MB | {'yes' if (a.get('digest') or '').startswith('sha256:') else 'no'} |")
        if n == 0: md.append(f"| (none of {len(rels)} releases has a Java file) | | | | |")
        md.append("")
    text = "\n".join(md) + "\n"
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        open(os.environ["GITHUB_STEP_SUMMARY"], "a").write(text)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--overrides", default="compat/overrides.json")
    ap.add_argument("--report", default="java-sources.json")
    ap.add_argument("--majors", default=",".join(map(str, MAJORS)))
    ap.add_argument("--inventory", default="")
    args = ap.parse_args()
    if args.inventory:
        inventory([r.strip() for r in args.inventory.split(",") if r.strip()])
        return
    majors = [int(x) for x in args.majors.split(",") if x]
    sources = json.load(open(args.overrides)).get("javaSources") or []
    rows, errors, working = [], [], {}
    used = set()
    for major in majors:
        for arch in ARCHES:
            working[(major, arch)] = 0
            for i, src in enumerate(sources):
                label = src.get("repo") or src.get("url") or f"source {i + 1}"
                try:
                    c = candidate(src, major, arch)
                except (urllib.error.URLError, ValueError, OSError, json.JSONDecodeError) as e:
                    rows.append(dict(major=major, arch=arch, source=label, ok=False, detail=f"can't resolve: {e}"))
                    errors.append(f"Java {major} {arch} from {label}: can't resolve: {e}")
                    continue
                if c is None:
                    rows.append(dict(major=major, arch=arch, source=label, ok=None, detail="no file for this Java and CPU"))
                    continue
                name, parts, tag = c
                used.add(i)
                try:
                    ok, detail = verify(parts, major, arch)
                except (urllib.error.URLError, OSError) as e:
                    ok, detail = False, f"download failed: {e}"
                rows.append(dict(major=major, arch=arch, source=label, ok=ok, release=tag, asset=name,
                                 files=[dict(url=u, algo=a, hash=h) for u, a, h in parts], detail=detail))
                if ok: working[(major, arch)] += 1
                else: errors.append(f"Java {major} {arch} from {label} ({parts[0][0]}): {detail}")
            n = working[(major, arch)]
            if n == 0:
                errors.append(f"Java {major} {arch}: no source has a working file")
            elif n < MIN_SOURCES:
                errors.append(f"Java {major} {arch}: only {n} working source, no fallback (need {MIN_SOURCES})")
    # A "url" source that matches no Java version or CPU checked here is still checked once, as configured.
    for i, src in enumerate(sources):
        if i in used or src.get("type") != "url" or not src.get("url"):
            continue
        major, arch = src.get("major"), src.get("arch") or "arm64"
        try:
            ok, detail = verify([(src["url"], "sha256", (src.get("sha256") or "").lower())], major, arch)
        except (urllib.error.URLError, OSError) as e:
            ok, detail = False, f"download failed: {e}"
        rows.append(dict(major=major, arch=arch, source=src["url"], ok=ok, detail=detail))
        if not ok: errors.append(f"Java {major} {arch} from {src['url']}: {detail}")

    json.dump(dict(rows=rows, errors=errors), open(args.report, "w"), indent=2)
    icon = {True: "✅", False: "❌", None: "—"}
    md = ["## Java download sources", "", "| Java | CPU | Source | Release | File | Result |", "|---|---|---|---|---|---|"]
    for r in rows:
        md.append(f"| {r['major']} | {r['arch']} | {r['source']} | {r.get('release', '')} | {r.get('asset', '')} | {icon[r['ok']]} {r['detail']} |")
    md += ["", "Working sources per Java and CPU: " + ", ".join(f"{m} {a}: {n}" for (m, a), n in working.items())]
    if errors:
        md += ["", "### Problems", ""] + [f"- {e}" for e in errors]
    text = "\n".join(md) + "\n"
    print(text)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        open(os.environ["GITHUB_STEP_SUMMARY"], "a").write(text)
    for e in errors:
        print(f"::error title=Java download source::{e}")
    sys.exit(1 if errors else 0)


if __name__ == "__main__":
    main()
