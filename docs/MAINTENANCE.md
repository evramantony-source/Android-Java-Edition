# Keeping Verdant Launcher working

This guide is for you, the owner, with no programming needed. Everything here works from the
GitHub app or github.com on a phone.

**How the app keeps working on its own:**
- **New Minecraft versions** (26.x releases and snapshots, and later ones) appear in the app by
  themselves. The version list comes live from Mojang, and the app picks the Java version each game
  version asks for.
- If a version needs a Java the app doesn't include, the app **downloads it** from the sources listed
  in `compat/overrides.json`. Each download is checked against its published SHA-256 before use.
- **Small fixes for a particular version** go in one file, `compat/overrides.json`. You edit it on
  GitHub, and the app fetches it at its next start and before each launch. No new APK is needed
  (section 5).
- **Engine updates**: every Wednesday GitHub checks for a new Zalith Launcher 2 release. If there is
  one, GitHub builds and tests it, then opens a **pull request** for you to merge (section 1).
- **Launch tests**: every Monday GitHub starts the newest Minecraft versions in an Android emulator
  (section 2).
- **Device tests**: every Wednesday GitHub starts Minecraft on two real phones in Firebase Test Lab,
  one with an Adreno GPU and one with a Mali GPU (section 9).

Contents:
1. Merge an engine-update pull request
2. Read a failed check and download its files
3. Install the newest APK
4. Signing secrets (one-time setup)
5. `compat/overrides.json`: every field, with examples
6. When a build or test fails
7. One-time GitHub settings
8. Outside services used by the home features
9. Device tests on real phones (Firebase Test Lab)
10. Display and touch problems (orientation, picture size, controls)

---

## 1. Merge an engine-update pull request

You get a GitHub notification titled **"Engine update: Zalith Launcher 2 <version>"**.

1. Open it: in the GitHub app, **Notifications** or **Pull requests**; on the website, the
   repository's **Pull requests** tab.
2. Read the **Test results** table at the top of the description.
   - **Everything passed** (all rows ✅): continue to step 3.
   - **Something failed** (any ❌): don't merge yet. See section 6.
   - A ⚠️ line saying files "may need a programmer" means upstream changed code that Verdant also
     changed. If the tests still passed, merging is usually fine. If not, leave the pull request
     open; the current app keeps working.
3. Scroll to the bottom and tap **Merge pull request**, then **Confirm merge**. (In the GitHub app the
   button may be under **⋯**.)
4. Merging starts the **Build** workflow on `main`. About 25 minutes later the new APK is in the
   **Latest build** release (section 3).
5. You can delete the `engine-update/...` branch when GitHub offers it.

To check for an engine update by hand: **Actions → Engine update → Run workflow**.

To check that the whole process still works when there is no new release: **Actions → Engine
update → Run workflow**, tick **Test run**, then **Run workflow**. About an hour later a pull request
titled **"[Test, don't merge] Engine update ..."** appears, with the test results and changelog
filled in as for a real update. Read it, then **Close pull request** (don't merge) and delete its
`engine-update/test-...` branch (the branch's page has a delete button: **Code → branches**).
Last proven on 2026-12-07: pull request #1 from run 47885434748, build and all 12 launch-test rows
passed and the results table filled in.

## 2. Read a failed check and download its files

1. Open the repository's **Actions** tab (in the GitHub app: the repository → **Actions**; on a phone
   browser, turn on **Desktop site** if the tab is missing).
2. Tap the workflow (**Build**, **Launch test** or **Engine update**), then the run with the red ✗.
3. The run page lists its jobs. A red job is the one that failed. Tap it, then the red step, to read
   its last lines. Lines starting with **Error** explain the problem in plain words where possible
   (for example "Signing secrets missing").
4. **Download the files:** go back to the run page (the summary) and scroll to **Artifacts**. Each
   launch-test row has one artifact named after the version, for example
   `launch-26.3-vanilla-opengl`. It is a `.zip` containing:

   | File | What it shows |
   |---|---|
   | `screenshot.png` | the emulator screen at the end |
   | `latest.log` | the game's own log; the last 50 lines usually name the problem |
   | `crash-reports/` | Minecraft's crash report, if the game crashed |
   | `launcher-logs/` | Verdant's log: downloads, the Java chosen, overrides applied |
   | `results.txt`, `runner.txt` | what the test did, step by step, and why it passed or failed |
   | `logcat.txt` | Android's system log (for programmers) |
   | `options.txt` | the game settings used, including `preferredGraphicsBackend` |

   On a phone, tap the artifact to download it, then open the zip in your Files app.
5. Artifacts are kept for 14 days. Use **Re-run jobs → Re-run failed jobs** to try again: the
   emulator sometimes fails for reasons unrelated to the app, such as a slow download.

## 3. Install the newest APK

1. Open this link on the phone; it always downloads the newest signed build of `main` (bookmark it):
   `https://github.com/evramantony-source/Android-Java-Edition/releases/download/latest-build/Verdant-arm64.apk`
   The release page, with the commit it was built from and `SHA256SUMS.txt`, is
   `https://github.com/evramantony-source/Android-Java-Edition/releases/tag/latest-build`.
2. `Verdant-arm64.apk` suits almost every phone. `Verdant-universal.apk` also runs on 32-bit and
   x86 devices.
3. Open the downloaded file and tap **Install** (or **Update**). The first time, Android asks you to
   allow "Install unknown apps" for your browser or Files app: allow it.
4. Your instances, worlds and accounts are kept. Every `main` build is signed with the same permanent
   key, so each installs over the previous one.

Don't install APKs from other branches or from pull requests: they use a different key, and Android
would make you uninstall first, which deletes your instances.

## 4. Signing secrets (one-time setup)

Builds on `main` must be signed with the permanent key you were given (`verdant-release.p12`, its
base64 text and its password). Until these four secrets exist, every Build run on `main` fails with
"Signing secrets missing".

**On a phone (github.com in the browser):**
1. Open `https://github.com/evramantony-source/Android-Java-Edition/settings/secrets/actions`. If the
   page doesn't load in the GitHub app, use Chrome or Safari and sign in. On a small screen, turn on
   **Desktop site** in the browser menu.
2. Tap **New repository secret**.
3. **Name:** `KEYSTORE_BASE64`. **Secret:** paste the whole base64 text: one long line of about
   5,700 characters, with no spaces or line breaks added. Tap **Add secret**.
4. **New repository secret** → **Name:** `KEYSTORE_PASSWORD`, **Secret:** the password → **Add secret**.
5. **New repository secret** → **Name:** `KEY_ALIAS`, **Secret:** `verdant` → **Add secret**.
6. **New repository secret** → **Name:** `KEY_PASSWORD`, **Secret:** the same password again →
   **Add secret**.
7. Open **Actions → Build**, tap the newest failed `main` run, then **Re-run all jobs**. It should
   turn green, and the step "Check main builds carry the release certificate" confirms the right key
   was used.

Names must be typed exactly as shown, in capitals. A space or line break that the keyboard adds
before or after a value is ignored. If a value is still wrong, the Build says which secret, in the
step "Check the signing secrets open the keystore". GitHub never shows a secret again, so **keep
`verdant-release.p12` and the password in a password manager and a private cloud drive**. If the key
is lost, new builds can't update the installed app.

## 5. `compat/overrides.json`

This file fixes problems with particular Minecraft versions without a new APK.

**How to edit it:** open the repository → `compat` → `overrides.json` → the ✏️ pencil (**Edit**) →
make the change → **Commit changes** → commit directly to `main`. The Build workflow checks that the
file is still readable; a red ✗ there means a typo (usually a missing comma or quote). The app
downloads the new file at its next start and before each launch. GitHub may take up to 5 minutes to
serve the new copy. If the download fails, the app uses the last copy it downloaded, or the one built
into the APK.

### Layout

```json
{
  "schema": 1,
  "rules": [ ...rules... ],
  "javaSources": [ ...where to download Java... ],
  "vulkan": { ...what Minecraft's Vulkan renderer needs... },
  "loaderRules": [ ...mod loader builds known not to work... ],
  "testedLoaders": [ ...mod loader builds a launch test started... ],
  "androidMods": [ ...mods known to fail on Android... ]
}
```

JSON rules: text in "double quotes", items separated by commas, no comma after the last item in a
list `[ ]` or a group `{ }`. Fields the app doesn't know are ignored. A rule the app can't read is
skipped and noted in the launcher log; the other rules still apply.

### Rules

A rule has a `match` that says which launches it applies to, and one or more changes. Every rule
whose `match` fits is applied, in file order. For single values (`java`, `renderer`, `graphicsApi`,
`lwjgl`, `vulkanDriver`) the later rule wins; lists add up.

**`match`** (every field optional; all the fields you give must fit; an empty `match` applies to
every launch):

| Field | Meaning | Example |
|---|---|---|
| `versions` | exact version names | `["26.2-snapshot-1", "26.2-snapshot-2"]` |
| `pattern` | a pattern the version name must contain (regular expression; `^` = starts with, `\\.` = a dot) | `"^26\\.2"` = every 26.2 snapshot, pre-release, release candidate and release |
| `from` | this version and every newer one, by Mojang's release date | `"26.2-snapshot-1"` |
| `to` | this version and every older one | `"26.1"` |
| `types` | Mojang's version types: `release`, `snapshot` (snapshots, pre-releases and release candidates), `old_beta`, `old_alpha` | `["snapshot"]` |
| `loaders` | `vanilla`, `fabric`, `quilt`, `forge`, `neoforge`, `optifine`, `legacy_fabric` | `["fabric", "quilt"]` |
| `gpus` | patterns for the phone's GPU name as OpenGL ES reports it (regular expressions, case ignored; the launch log's `GPU (for compat rules):` line shows it) | `["Adreno \\(TM\\) 8[0-9]{2}"]` = Adreno 800 series |
| `devices` | phone models (Android's model name, as in the launch log's `GPU (for compat rules):` line); a model that starts with one of these matches | `["SM-S938"]` = Galaxy S25 Ultra |

A version that came out after the app last downloaded Mojang's list counts as the newest, so `from`
reaches it and `to` doesn't. A `from` or `to` name that doesn't exist matches nothing, so a typo
can't affect every version.

**Changes:**

| Field | What it does |
|---|---|
| `comment` | a note for people; it is also written to the launcher log when the rule applies |
| `jvmArgs` | Java arguments added after the launcher's own, e.g. `["-Dsome.flag=true"]` |
| `removeJvmArgs` | removes Java arguments that **start with** any of these, e.g. `["-XX:+UseZGC"]` |
| `gameArgs` | game arguments added at the end |
| `removeGameArgs` | removes game arguments equal to any of these, together with the value after them, e.g. `["--quickPlayPath"]` |
| `env` | environment variables for the game, e.g. `{"MESA_GL_VERSION_OVERRIDE": "4.6"}` |
| `java` | use this Java version instead of the one the game version asks for, e.g. `25` |
| `renderer` | renderer to use when the instance's renderer is **Automatic** (name or id as shown in the app), e.g. `"MobileGlues"` |
| `graphicsApi` | `"opengl"` or `"vulkan"`, used when the instance's Graphics API is **Auto** |
| `lwjgl` | which bundled LWJGL to use: `"3.3.3"` or `"3.4.1"` (or a newer one a future engine bundles) |
| `libraries` | swap or remove a library (below) |
| `vulkanDriver` | Vulkan driver for Minecraft's own Vulkan renderer: `"system-first"` (the phone's driver; the bundled Turnip only when the phone's driver finds no GPU or lacks something Minecraft needs) or `"turnip-first"` (Turnip on Adreno, the phone's driver when Turnip can't load). Zink keeps its own setting. See "Vulkan driver" below |

**`libraries`** entries:

| Field | Meaning |
|---|---|
| `match` | `group:artifact` of the library, optionally with `:version`, e.g. `"org.lwjgl:lwjgl-glfw"` |
| `remove` | `true` removes it from the game |
| `replace` | the replacement, `group:artifact:version` |
| `url` | where to download the replacement jar |
| `sha1` | the replacement's SHA-1; **required**. The jar is refused if it doesn't match |

### Worked examples

**A new version needs an extra Java argument.** Say 26.5 snapshots crash unless
`-Dorg.lwjgl.util.NoChecks=true` is set:

```json
"rules": [
  {
    "comment": "26.5 snapshots need NoChecks (crash in LWJGL checks)",
    "match": { "pattern": "^26\\.5" },
    "jvmArgs": ["-Dorg.lwjgl.util.NoChecks=true"]
  }
]
```

**Force OpenGL for one version** (its Vulkan renderer has a bug), for instances on Auto:

```json
{
  "comment": "26.3: Vulkan renderer flickers, use OpenGL",
  "match": { "versions": ["26.3"] },
  "graphicsApi": "opengl"
}
```

**Use Vulkan for every snapshot from 26.6 on** when the phone supports it:

```json
{
  "comment": "Snapshots from 26.6 on: prefer Vulkan",
  "match": { "from": "26.6-snapshot-1", "types": ["snapshot"] },
  "graphicsApi": "vulkan"
}
```

**Use a different Java** for a range of versions:

```json
{
  "comment": "26.7 to 26.8 run better on Java 25 than on 27",
  "match": { "from": "26.7-snapshot-1", "to": "26.8" },
  "java": 25
}
```

**Prefer a renderer** for Fabric on 26.x:

```json
{
  "comment": "Fabric 26.x: MobileGlues",
  "match": { "pattern": "^26\\.", "loaders": ["fabric"] },
  "renderer": "MobileGlues"
}
```

**Use the other bundled LWJGL**, or replace one library with a fixed jar:

```json
{
  "comment": "Old snapshots: LWJGL 3.3.3",
  "match": { "to": "1.21.4" },
  "lwjgl": "3.3.3"
},
{
  "comment": "Replace lwjgl-freetype in 26.4 with a fixed build",
  "match": { "pattern": "^26\\.4" },
  "libraries": [
    {
      "match": "org.lwjgl:lwjgl-freetype",
      "replace": "org.lwjgl:lwjgl-freetype:3.4.1-fixed",
      "url": "https://example.org/lwjgl-freetype-3.4.1-fixed.jar",
      "sha1": "0123456789abcdef0123456789abcdef01234567"
    }
  ]
}
```

**Remove a game argument** the app can't handle:

```json
{
  "comment": "26.9 quick play argument breaks start",
  "match": { "from": "26.9-snapshot-1" },
  "removeGameArgs": ["--quickPlayPath"]
}
```

When the file has several rules, separate them with commas inside `"rules": [ ... ]`.

### `javaSources`: where missing Java versions come from

When a game version asks for a Java the APK doesn't include (8, 17, 21 and 25 are included), the app
tries these sources in order. Each entry is either:

- `"type": "github-release"`: searches the newest releases of a GitHub repository (`repo`) for a
  file whose name matches `asset` (exact name) or `assetPattern` (a pattern). In both, `{major}` is
  the Java version and `{arch}` the phone's CPU (arm64 also matches "aarch64"). GitHub publishes a
  SHA-256 for every release file; files without one are refused.
- `"type": "github-files"`: a folder in a GitHub repository (`repo`, branch `ref`, default
  `main`) holding Zalith's split runtime: `universal.tar.xz`, `bin-<cpu>.tar.xz` and `version`.
  `path` names the folder, with `{major}`. GitHub publishes a checksum (git SHA-1) for every file.
- `"type": "url"`: one file for one Java version: `major`, `arch` (`arm64`, `x86_64`, `arm` or
  `x86`; leave it out for all CPUs), `url` and `sha256` (required).

The file must be a `.tar.xz` of an Android JRE, the same kind Zalith and PojavLauncher use. Example
for a Java 29 build published somewhere:

```json
{ "type": "url", "major": 29, "arch": "arm64",
  "url": "https://github.com/SOMEONE/REPO/releases/download/jre29/jre29-arm64.tar.xz",
  "sha256": "64 hexadecimal characters" }
```

The file now has two sources, both checked against the real files on 2026-12-07 (DECISIONS D-088):
1. **AngelAuraMC/angelauramc-openjdk-build** releases: `jre{major}-android-{arch}.tar.xz`, Java 8,
   17, 21 and 25 for arm64 and x86_64.
2. **ZalithLauncher/ZalithLauncher2** (the engine's own repository), folder
   `ZalithLauncher/src/main/assets/runtimes/jre-{major}` on `main`: the runtimes Zalith bundles,
   updated with every Zalith release. When Zalith adds a new Java (for example `jre-29`), the app
   can download it from here before any engine update.

The **Java sources** workflow checks both every Tuesday: for each Java version and CPU it downloads
the file the app would pick, checks its checksum and that it really is that Java for that CPU, and
fails if a link stops working or a Java version is left with fewer than two working sources. Its
summary page shows a table of every file.

To find the right file name for a new source, run **Actions → Java sources → Run workflow** and
type the repository (`owner/name`) in **inventory**: the summary lists every Java file in its
releases and whether GitHub publishes a checksum for it.

### `vulkan`: what Minecraft's Vulkan renderer needs

`minApi` (lowest Vulkan version, e.g. `"1.2"`), `extensions` and `features` (names as in the Vulkan
specification). The **Graphics compatibility** screen checks the phone against this list, and
**Auto** uses Vulkan only when everything is present. If Mojang announces a new requirement, add its
name here. docs/VULKAN.md has more.

### `loaderRules` and `testedLoaders`: which mod loader build the app picks

The app picks the **newest finished build that works** with the chosen Minecraft version, and a beta
only when no finished build does. `loaderRules` says what doesn't work. The app stops a launch with
such a build and offers **Update loader**.

| Field | Meaning |
|---|---|
| `loader` | `fabric`, `quilt`, `forge`, `neoforge`, `optifine` or `legacy_fabric` |
| `mcFrom`, `mcTo` | Minecraft versions the rule covers, both included; leave out for no limit. Compared by number, so a pre-release counts as its release |
| `min` | oldest build that works there |
| `broken` | builds that don't work, e.g. `["0.30.2"]` |
| `outdated` | builds that work but shouldn't be kept; the instance page offers the update and launches aren't stopped |
| `unsupported` | `true`: no build works yet. The app says "not supported yet" and suggests Fabric |
| `reason` | one plain sentence shown to the player |
| `sources` | where this was seen |

`testedLoaders` lists builds that passed a launch test. A build is called **recommended** only when
this list has exactly that loader, Minecraft version and build with `"result": "pass"` (title screen
reached). `"started"` means the test emulator's GPU stopped it at the renderer; the app then says
"latest", and "latest · untested" for a build not in the list.

**To update the list after a run:** open the **Launch test** run → **Summary** → "Tested loader
builds" shows the results. Download the **tested-loaders** artifact; it holds `overrides.json` with
the results added. Copy it over `compat/overrides.json` on `main`.

**To test one build:** run **Launch test** with `versions` set to `loader:minecraft:build`, e.g.
`quilt:26.4.1:0.30.2`. Without the build (`quilt:26.4.1`) it uses the one the app picks.

### `androidMods`: mods known to fail on Android

The smart mod advice (D-118) warns about these mods on the instance page, before Play and in Browse.
Edit the list on GitHub; phones pick it up at the next start, with no new APK. Each entry:

| Field | Meaning |
|---|---|
| `name` | Shown to the player |
| `ids` | Mod ids as the jar declares them (`fabric.mod.json` `id`, `mods.toml` `modId`, `mcmod.info` `modid`) |
| `files` | Optional regular expressions for file names, case ignored (for jars without metadata, like OptiFine) |
| `slugs` | Modrinth/CurseForge project slugs, so Browse warns before installing |
| `severity` | `crash` (the game won't start) and `broken` (the mod doesn't work) stop Play with a fix; `warning` (works with limits) only shows on the instance page and in Browse |
| `reason` | One or two plain sentences: what goes wrong and what to do |
| `loaders` | Optional: `Fabric`, `Quilt`, `Forge`, `NeoForge` |
| `mcVersions`, `modVersions` | Optional ranges in Fabric syntax (`"1.16.x"`, `"<=1.12.2"`, `"<2.0"`) |
| `alternative` | Optional `{ "name": "Sodium", "modrinth": { "Fabric": "sodium", "Forge": "embeddium", "*": "..." } }`: the fix becomes "Replace with …" (install from Modrinth, then disable the old jar) |
| `renderer`, `rendererName` | Optional renderer id the mod needs (for example `opengles3_desktopgl_zink_kopper`, "Kopper Zink (Vulkan)"): the fix becomes "Use …" |
| `sources` | Links to the issue, wiki page or test that shows the problem. Add one for every entry |

Example:

```json
{
  "name": "Example Mod",
  "ids": ["examplemod"],
  "slugs": ["example-mod"],
  "severity": "crash",
  "reason": "Example Mod needs a desktop-only native library, so the game crashes while loading it. Disable it.",
  "sources": ["https://github.com/example/example-mod/issues/1"]
}
```

A unit test (`ModAdvisorTest.shippedAndroidListIsValid`) checks that every entry has a reason, a
source, a known severity and readable patterns; the Build check runs it.

### Vulkan driver (`vulkanDriver`)

The file starts with one rule for every launch: `"vulkanDriver": "system-first"`. Each launch's
log (`launcher_latest.log`, or the log panel) then shows:

- `Vulkan driver: System driver (system-first: system driver has Vulkan 1.3.284 and everything
  Minecraft needs)`, or the Turnip driver with the reason the phone's driver was passed over;
- `AdrenoSupp: Loaded Turnip` or `OSMDroid: Loaded Vulkan`: what the native loader really loaded;
- `Graphics backend: Vulkan active (system libvulkan.so)` or `Graphics backend: Vulkan failed →
  OpenGL fallback (<reason>; driver: …)`. The **Graphics compatibility** screen shows the same as
  "Last launch with Vulkan".

To send one GPU or phone to Turnip first (for example if its own driver crashes Minecraft), add a
rule **after** the first one; the later rule wins:

```json
{
  "comment": "Example: Adreno 600 series, Turnip first",
  "match": { "gpus": ["Adreno \\(TM\\) 6[0-9]{2}"] },
  "vulkanDriver": "turnip-first"
}
```

Turnip only drives Adreno GPUs; on other GPUs `turnip-first` still ends up with the phone's driver.
This choice affects only Graphics API **Vulkan** (and **Default**, where the game may try Vulkan).
With **OpenGL**, only the Zink renderer uses Vulkan, and it follows **Settings → Zink: prefer system
driver**.

## 6. When a build or test fails

| What failed | What to do |
|---|---|
| **Build** on `main`: "Signing secrets missing" | Add the four secrets (section 4) and re-run. |
| **Build** on `main`: "release certificate" mismatch | A secret holds a different keystore. Put the original `verdant-release.p12` base64 back in `KEYSTORE_BASE64`. If the message says the certificate is `<unreadable>`, the step couldn't read any signature: its log shows `apksigner`'s output; check the runner's build-tools. |
| **Build** right after you edited `compat/overrides.json` | The JSON has a typo. Open the failed step: it names the line. Fix it with the pencil, or open the file's **History** and restore the previous version. |
| A **Launch test** row named "**(to renderer)**" shows a yellow "Emulator GPU limit" warning | Normal. The emulator can't draw Minecraft 26.x, so these rows check everything up to the graphics renderer (docs/TEST_REPORT.md). A green check with this warning is a pass. |
| **Launch test**: one row failed, others passed | Tap **Re-run failed jobs** once; emulator downloads sometimes time out. If it fails again, download the row's artifact (section 2) and read the end of `latest.log` or the crash report. A message about an argument, a library or Java can often be fixed with a rule in `compat/overrides.json` (section 5). |
| **Launch test**: a row ends with "stalled" | The game stopped writing to its log for 15 minutes. `runner.txt` and `threads-1.txt` in the artifact show what its main thread was waiting for. If it is a mod, run the row again without it: in the `versions` box, `pack:<slug>!<part of the file name>:<loader>:<version>`. |
| **Launch test**: only the **snapshot** rows fail | Snapshots change often. If the release rows pass, the app is fine for normal play. Wait for the next engine update, or add an override for that snapshot. |
| **Launch test**: only **Vulkan** rows fail | The game still works on OpenGL. Add a `graphicsApi: "opengl"` rule for those versions (section 5) so Auto avoids Vulkan there. |
| **Launch test**: every row fails | Often a GitHub or Mojang outage: re-run the next day. If it persists, the newest APK may be broken; keep using the one installed. |
| **Engine update**: the build or tests fail | Don't merge. The current app keeps working. Close the pull request; the next upstream release brings a new one. To be asked again about the same release, delete its `engine-update/...` branch (repository → **Branches**). |
| **Engine update**: "Couldn't open the pull request" | Turn on the setting in section 7, then **Re-run failed jobs**. |
| The app says "no download source has Java N" | Section 5, `javaSources`. |
| **Java sources** fails: "can't resolve" or "download failed" for one source | That source moved or removed a file. If the other source still works for the same Java and CPU, nothing breaks yet. Use **inventory** (section 5, `javaSources`) on the repository to find the new file name, and update `asset` or `path`. |
| **Java sources** fails: "only 1 working source" or "no source has a working file" | Fix as above, or add another source; until then a new Minecraft that needs a Java the APK doesn't bundle may fail to start. |
| **Build**: "KEY_ALIAS doesn't name a key" or "KEYSTORE_PASSWORD doesn't open the keystore" | Re-enter that secret (section 4): **Settings → Secrets and variables → Actions → the secret → Update**. Type the value exactly; capitals don't matter for the alias. A *warning* "KEY_ALIAS doesn't name the key in the keystore; its only key (verdant) is used instead" is harmless (the build still signs with your key and the certificate check proves it); set `KEY_ALIAS` to exactly `verdant` to silence it. |
| **Build**: "arm64 APK" check fails | A native library, a Java runtime or an R8 class went missing from the APK phones install, usually after an engine update. Don't merge or install it; the summary page names what is missing. |

Nothing that fails on GitHub changes the app on your phone. Only an APK you install does that.

## 7. One-time GitHub settings

- **Settings → General → Default branch:** tap the switch icon, choose **main**, then **Update**. The weekly
  Engine update and Launch test runs only start from the default branch, and the app reads
  `compat/overrides.json` from `main`.
- **Settings → Actions → General → Workflow permissions:** select **Read and write permissions** and
  tick **Allow GitHub Actions to create and approve pull requests**. The Engine update workflow needs
  this to open its pull request.
- **Settings → Secrets and variables → Actions:** the four signing secrets (section 4).
- **Settings → Notifications** (your account): keep **Actions** and **Pull requests** notifications on,
  so you hear about engine updates and failures.
- Keep the repository **public**: public repositories get unlimited free Actions minutes and the
  hardware acceleration the emulator tests need.

## 8. Outside services used by the home features

None of these is needed to start the game. If one stops working, only the feature that uses it is
affected; the fix is in the file named.

| Feature | Service | If it stops working |
|---|---|---|
| Skin Studio: import from a player name | `api.mojang.com` (name → UUID), `sessionserver.mojang.com` (UUID → skin), `textures.minecraft.net` (images) | The import shows Mojang's error. If Mojang moves an endpoint, change the URLs in `core/.../auth/MojangPlayerApi.kt` (the class takes them as constructor arguments; the tests use a mock server). Import from a PNG file keeps working. |
| Skin Studio: apply to a Microsoft account | `api.minecraftservices.com/minecraft/profile/skins` | Same code as the Accounts wardrobe: `core/.../auth/MinecraftProfileApi.kt`. Offline and authlib-injector accounts are unaffected. |
| Skin Studio: apply to an authlib-injector account | That account's own server (`{api}/api/user/profile/{uuid}/skin`) | Servers decide whether launchers may upload; a refusal is shown as "doesn't let launchers change the skin". Nothing to fix in the launcher. |
| Skin & Cape Search: player lookup | Same Mojang endpoints as the Skin Studio import | Same fix (`MojangPlayerApi.kt`). The Gallery tab is unaffected. |
| Skin & Cape Search: gallery | `api.mineskin.org/v2/skins` (no key) | The Gallery tab shows the error; player lookup keeps working. If MineSkin changes its API, update `core/.../skins/MineSkinApi.kt` (tests in `MineSkinApiTest`). If it starts requiring a key, the gallery needs one entered in Settings like the CurseForge key (D-122), or the tab can be turned off in Settings → Features. |
| Cape Studio: Microsoft official capes | `api.minecraftservices.com/minecraft/profile` (list), `…/minecraft/profile/capes/active` (switch, hide); pictures from `textures.minecraft.net` | `core/.../auth/MinecraftProfileApi.kt`, shared with the Accounts wardrobe. Designing capes and offline/authlib-injector capes are unaffected. |
| Cape Studio: authlib-injector capes | That account's server (`{api}/api/user/profile/{uuid}/cape`) | Many servers don't accept capes from launchers; the server's refusal is shown. Nothing to fix in the launcher. |
| Resource Pack Creator | None online: it reads the installed client jar. It depends on the jar's `version.json` `pack_version` (and its layout before 1.14) | If a future version changes how `pack_version` is written, the New pack dialog says the format can't be read for that version. Fix `core/.../packs/PackFormat.kt` (`fromJar`); `ResourcePacksTest` has a case per era, and the "Resource pack" launch-test rows show whether the game accepts the result. |
| Worlds, Seeds, Screenshots, Play stats | None online: they read and write files in the instances' game folders (`level.dat`, `stats/`, `region/*.mca`, `screenshots/`) and Verdant's own `home/` folder | If a future version changes the chunk format, the map shows "no explored area" for it; the other details keep working. Fix `core/.../home/WorldMap.kt` (`columns`); `HomeTest` has a chunk per era. If a version stops upgrading the old-format seed `level.dat`, the "Seed world" launch-test rows fail: fix `Worlds.createSeedWorld`. |
| Servers | Each server itself (Minecraft's server list ping, TCP) | Nothing external to maintain. A server that only answers the old ping still shows; one reached only through an SRV record shows "can't reach" but can be joined. |
| Quick join (play a world, join a server) | The version's own launch arguments (`--quickPlaySingleplayer`, `--quickPlayMultiplayer`) | If Mojang renames these flags, quick join falls back to the title screen (world) or `--server` (server) by itself; update the flag names in `engine/.../launch/GameLauncher.kt` (`supportsQuickPlay`). |
| Minecraft news | `launchercontent.mojang.com/v2/javaPatchNotes.json`, `/v2/news.json`, `/v2/<contentPath>` (the official launcher's feeds) and Mojang's version manifest | The tab shows "Couldn't load everything" and keeps what did load. If Mojang moves the feeds, change the base URL or paths in `core/.../home/MinecraftNews.kt`. Nothing else depends on them. |
| Widgets | None online. Jetpack Glance (`androidx.glance`, version in `gradle/libs.versions.toml`) | If a Glance update breaks the build, keep the previous version in `libs.versions.toml`. Widgets only start games through the shortcut intent (`InstanceShortcuts`), so the launch path is unaffected. |

The weekly **Launch test** coverage run (Saturdays) also checks every Minecraft version still
launches; its "Version support table" job summary lists each version's result.

---

## 9. Device tests on real phones (Firebase Test Lab)

`.github/workflows/device-test.yml` (**Actions → Device test (Firebase Test Lab)**) installs the
arm64 debug APK on real phones in Google's Firebase Test Lab and presses Play, using the same CI
hook as the emulator rows. A launch passes when all of these hold:
1. the game's `latest.log` reaches the title screen;
2. the game is still running 20 seconds later;
3. a screenshot shows a drawn screen;
4. `latest.log` has no `OshiLibcFunctionsStub` error (D-112);
5. on an Adreno phone, a Prefer Vulkan row got the Vulkan driver the rule asks for: the system
   driver when it has everything Minecraft needs, and the native loader didn't load Turnip anyway
   (D-111). `result.txt` records `vulkan_driver`, `vulkan_loaded`, `vulkan_result` ("Vulkan active"
   or "Vulkan failed → OpenGL fallback (reason)") and `driver_check`. The summary has a table of
   them.

**Phones.** Each run reads the list of physical phones Test Lab offers that day
(`gcloud firebase test android models list`) and picks one with an **Adreno** GPU (Snapdragon) and
one with a **Mali** GPU (Google Tensor, Exynos or MediaTek). The model list doesn't say which GPU a
phone has, so `scripts/ci/device-pick.py` knows chips by model ID (`KNOWN`). It also uses naming
rules: Samsung IDs ending in `q` are Snapdragon, Pixel 6–9 are Tensor/Mali.

The run summary shows the GPU each phone actually reported, and flags a phone that isn't the family
it was picked for. When Test Lab adds or removes phones, nothing needs changing unless the summary
flags a wrong GPU or says "none available": then add the model ID with its family to `KNOWN`.

**What runs.** Each run is one phone running one group of versions:

| Group | Versions | Graphics API |
|---|---|---|
| older | 1.20.1 (vanilla), 1.21.11 + Fabric | Auto |
| newer | 26.1.2; the newest release (read from Mojang's manifest on the day) twice | 26.1.2: Auto; newest: Prefer OpenGL, then Prefer Vulkan |

Each version gets up to 13 minutes, inside Test Lab's 45-minute limit for one run on a physical phone.

**Free quota (Spark plan).** Test Lab allows **5 test runs a day on physical phones** (and 10 on
virtual ones), for the whole Firebase project. One phone running one group counts as one run.

**Schedule.** Every Wednesday at 05:23 UTC: 2 phones × 2 groups = **4 runs**, which leaves 1 run that
day for a manual retry. Don't start the full workflow (both groups, both phones) again on the same
day: the fifth run would succeed, and the sixth to eighth would be refused for quota.

To retry one failed row, start the workflow by hand with **groups** = the failed group and
**phones** = the failed phone: that is 1 run. If a day's quota is used up, Test Lab refuses the run
and the job fails with a quota message. Start it again the next day; the quota resets daily.
Upgrading the Firebase project to Blaze removes the limit: then about $5 per phone-hour.

**Start it by hand.** Actions → **Device test (Firebase Test Lab)** → **Run workflow**. Choose
**groups** (`all`, `older`, `newer`) and **phones** (`both`, `adreno`, `mali`).

**Read the results.**
- The run's **Summary** page shows a table per phone and a combined "Real-device results" table:
  version, Graphics API, result, the renderer the launcher chose, and the game's graphics backend.
- Each run's artifact **device-<phone>-<group>** holds everything Test Lab recorded:
  - `video.mp4`;
  - `logcat`;
  - the test's XML report;
  - for each version (under `artifacts/sdcard/Download/verdant/<version>/`): `result.txt`, `device.txt`
    (model, Android version, GPU, Vulkan support), `screen.png`, `latest.log`,
    `game-launcher.log`, `options.txt`, `crash-reports/` and the launcher's logs.
- The summary also links to the run in the Firebase console.

**Setup (once).** The workflow needs two repository secrets:
- `FIREBASE_SA_KEY`: the JSON key of a service account in the Firebase project;
- `FIREBASE_PROJECT_ID`: the project ID, e.g. `verdant-9cb55`.

Without them it only writes "Device test skipped" in its summary. To set them up from a phone:

1. Enable the APIs. Open each page below in a browser signed in to the project owner's Google
   account, and tap **Enable**:
   - `console.cloud.google.com/apis/library/testing.googleapis.com?project=<project>` (Cloud Testing API)
   - `console.cloud.google.com/apis/library/toolresults.googleapis.com?project=<project>` (Cloud Tool Results API)
2. Create the service account:
   1. Open `console.cloud.google.com/iam-admin/serviceaccounts?project=<project>`.
   2. Tap **Create service account**, name it `github-device-test`, then tap **Create and continue**.
   3. For the role, choose **Basic → Editor**, then **Continue** and **Done**.
3. Create its key: tap the account, open **Keys**, tap **Add key → Create new key → JSON**. A `.json`
   file downloads.
4. Add the secrets. On GitHub: repository **Settings → Secrets and variables → Actions → New
   repository secret**.
   - `FIREBASE_SA_KEY`: the whole content of the `.json` file.
   - `FIREBASE_PROJECT_ID`: the project ID.

   Then delete the downloaded file.

Why Editor: Google's Test Lab IAM guide says a test started with `gcloud` stores its results in a
bucket Firebase creates, and "this requires the principal executing the test to have the
roles/editor role". The narrower pair, **Firebase Test Lab Admin** with **Firebase Analytics
Viewer**, works only with a results bucket you own (`--results-bucket`), and buckets need the
Blaze plan. The key exists only as the GitHub secret. To withdraw access, delete the key or the
service account on the same page.

**When a phone fails.**
1. Open `device.txt` (which GPU and driver) and `result.txt` (where it stopped).
2. Open `crash-reports/` or `latest.log`.
3. Watch `video.mp4` to see what was on screen.

A wrong Vulkan driver for one GPU or phone is fixed with a `vulkanDriver` rule matched by `gpus` or
`devices` (section 5, "Vulkan driver").

Renderer problems on one GPU family are fixed in `compat/overrides.json`:
- a `renderer` preference for that version (section 5);
- or the order in `engine/.../renderer/Renderers.kt` (`order`).

A real phone has no "emulator GPU limit": a blank screen or a renderer crash there is a real failure.

## 10. Display and touch problems (orientation, picture size, controls)

**On a phone.** In the game menu, open **Controls** and turn on **Touch debug**. It shows:
- a cross where each touch lands;
- that touch in screen pixels and in game pixels;
- the last cursor position and button event sent to the game;
- the surface and framebuffer sizes.

Game pixels must equal screen pixels times the resolution scale. The framebuffer must equal the
surface times the scale. Ask the reporter for a screenshot with it on.

**In CI.** The Launch test's "Display …" rows start the emulator in portrait with rotation lock on.
They check orientation, sizes, controls and touch input (TEST_REPORT, "Display and touch").

To rerun only those checks for another version or scale, run the emulator script locally with
`DISPLAY_SCALE=<percent>` set. Their files are in the row's artifact:
- `display-*.txt`: what the game reported at each step;
- `display-checks.txt`: each check and its result;
- `display-screen.png`: the screenshot used for the fill check.

**Default controls.** The default layout is generated: edit `scripts/controls/default-layout.py`,
run it, and commit `controls/src/main/assets/controls/verdant_default.json`.
`LayoutGeometryTest` fails if any two buttons overlap, or a button leaves the screen, on screens
from 540×320 dp to a 13" tablet. A default that a player never changed is replaced on update. One
they edited is left alone.

## 11. CurseForge

**The key.** Each player enters their own key in **Settings → CurseForge**. Nothing to set up on GitHub: if
the old `CURSEFORGE_API_KEY` secret exists, delete it (Settings → Secrets and variables → Actions). Never
paste a key into an issue, a workflow or a file. If a key leaks, delete it at console.curseforge.com and
create a new one.

| What you see | What to do |
|---|---|
| "CurseForge key missing or invalid" in the app | **Settings → CurseForge → Test**. If it fails, copy the whole key again or create a new one. |
| The same message, and Test says the key works | CurseForge refuses that one request. Send `launcher_latest.log`; the key is never in it. |
| Downloads fail after CurseForge moved its files to a new address | Add the new host to `HOSTS` in `core/.../net/CurseForgeAuth.kt`. The key goes only to hosts on that list. |
| A project type is missing or empty | The class numbers are in `core/.../content/CurseForgeSource.kt`; CurseForge lists them at `/v1/categories?gameId=432&classesOnly=true`. |
| The **P6 checks (curseforge)** row fails | Open its artifact: `runner.txt` names the check, `ui/` has a screenshot of each step. |

**Tests need no key.** `core/src/mockapi/.../FakeCurseForge.kt` is a small server that answers like
CurseForge. The unit tests (`CurseForgeTest`) and the emulator row both use it: no key, invalid key,
blocked file, search, and mod and modpack installs. It can't show that CurseForge changed something, so
check with your own key now and then (docs/TEST_REPORT.md, P4-9).

**Does `edge.forgecdn.net` need the key?** On 1 January 2027 it still gave files without one. The app
sends the key there anyway, so it keeps working if CurseForge starts asking for it.
