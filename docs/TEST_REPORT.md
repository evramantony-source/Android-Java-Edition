# Test report

**Rule:** a launch is marked ✅ only after it has been run on a real device and the result was
reported back. CI can show that the APK builds and the unit tests pass. It can't show that Minecraft
launches. Until a row has a device result it reads **Not verified**, or **Deferred — no device** while there is no device to test on.

**Status (2026-12-05): every device test is Deferred — no device.** There's no Android phone or
tablet to test on yet. The emulator launch tests (below, and `.github/workflows/launch-test.yml`)
replace them where they can, but an emulator pass is not a device result (see "What the emulator
does not prove").

Legend: ✅ verified working · ❌ verified failing · ⚠️ works with issues (see notes) · — not applicable · **Not verified**

## Automated (CI)

| Check | Phase 1 | Phase 2 | Phase 3 | Phase 4 | Phase 5 | Phase 6 | Phase 7 |
|---|---|---|---|---|---|---|---|
| `./gradlew lint test assembleRelease` | Passed locally and on GitHub Actions (run 47381694548) | Passed locally and on GitHub Actions (run 47386546001) | Passed locally and on GitHub Actions (run 47395506431) | Passed locally. The Build workflow run for the Phase 4 commit is the record | Passed locally and on GitHub Actions (run 47491678848) | Passed locally and on GitHub Actions (run 47495743140) | Passed locally. The Build workflow run for the Phase 7 commit is the record |
| Unit tests: offline UUID/name rules, Maven paths, library rules and replacements, official-only URLs, download retry/fallback/SHA-1 verification, version ordering, argument splitting | 22 tests, all passing | Still passing | Still passing | Still passing | Still passing | Still passing | Still passing |
| Unit tests: Microsoft device-code flow (pending, slow_down, XBL→XSTS→Minecraft chain, XErr messages, game not owned, client ID not approved, expired refresh token, no client ID), authlib-injector (ALI header, character choice and binding, wrong password, validate), nide8auth IDs, instances (create, unique ids, fixed id, rename, pin order, duplicate, delete, play time, isolation, corrupt JSON), settings (defaults, persistence, corrupt data), PNG skin size, offline skin server (signed textures verify with the served key, slim/classic metadata, name lookup, unknown players) | — | 54 tests, all passing | Still passing | Still passing | Still passing | Still passing | Still passing |
| Unit tests: NBT reader (level.dat, servers.dat, gzip), instance files (enable/disable, import naming, worlds, servers, logs), task queue (progress, failure, cancel before start), library sort and grouping, launcher log (writing, retention), cape sizes | — | — | All passing | Still passing | Still passing | Still passing | Still passing |
| APK contains every native library and engine asset upstream ships (39 `.so` for arm64, 4 JREs, LWJGL 3.3.3/3.4.1, components with SHA-1 manifests) | Checked by listing the APK | Unchanged | Unchanged | Unchanged | Unchanged | Unchanged | Unchanged |
| Unit tests: loader version lists (Fabric, Quilt, Forge, NeoForge Maven metadata, stable/recommended, NeoForge for 1.20.1, version order), Maven `.sha1` checks (download, offline cache, mismatch refused), Modrinth and CurseForge request building and parsing (facets, loader ids, sort, paging limits, dependencies, SHA-1), install plans (required dependencies, already installed, SHA-1 refused), modpack formats (`.mrpack`, CurseForge, MultiMC, MCBBS, format detection, zip-slip paths), mod metadata (fabric.mod.json, quilt.mod.json, mods.toml, mcmod.info), OptiFine download page parsing, world zip import, data packs, favourites, open-by-ID parsing, Markdown rendering | — | — | — | All passing | Still passing | Still passing | Still passing |
| Unit tests: control layouts (Zalith default layout loads, import naming, broken and newer-editor files refused, default restored, safe names), Minecraft options and GUI scale, hotbar size and slots, gamepad mapping, gyroscope direction in both landscapes, modifier keys, touch-block halves, control settings shared between processes, file manager (paths kept inside the instance, trash and restore, name clashes, size limit), Microsoft profile API (skins, multipart upload, capes, errors), game resolution, input magnifier area, resolution parsing | — | — | — | — | All passing | Still passing | Still passing |
| Unit tests: pre-launch checker (storage, offline, memory, Java, renderer, mods for another loader, duplicates, order), device tiers and recommended memory, crash signatures (missing dependency, wrong game version, duplicates, Mixin, Java class version, out of memory, shaders, renderer, killed by Android), backups (replace, restore as new, shared game folder, zip-slip refused with nothing changed, foreign zips refused), update checker (Modrinth hash lookup, titles, disabled files stay disabled, tampered download refused, old file kept), asset clean-up (inherited indexes, only unused objects, refuses when an index is missing), FPS history, export formats | — | — | — | — | — | All passing | Still passing |
| Every class the native libraries look up by name (`FindClass` strings, `Java_*` exports) is in the R8-shrunk release APK (`scripts/check-jni-classes.sh`, a CI step) | — | — | — | — | — | — | Passing: 15 classes checked |
| Unit tests: shortcut instance ids (plain folder names only) | — | — | — | — | — | — | All passing |

## Emulator launch tests

**Every version (coverage run, 2026-12-08):** 162 of 165 Minecraft versions in Mojang's list and 21 of 22 mod-loader rows reached the game's screen; the rest (26.2–26.4, Fabric 26.4) stopped at the emulator's GPU limit. Results per version, and what each label means: [VERSIONS.md](VERSIONS.md).

`.github/workflows/launch-test.yml` runs on every manual start, every Monday, and inside every
engine-update pull request. Each row installs the debug APK in an Android emulator (API 34,
google_apis, x86_64, 4 GB RAM, `-gpu swiftshader_indirect`, or `swangle_indirect` for 26.x), creates the offline account `CITest`
and an instance, downloads the game and presses Play. A row passes only when the game's
`latest.log` shows the title screen was reached ("Sound engine started" or the texture atlas line)
within 45 minutes. It fails on a crash report, the game process ending, or the timeout. Every row
uploads a screenshot, the launcher log, `latest.log`, `options.txt` and any crash report as an
artifact. Versions are picked from Mojang's live manifest on every run, so "latest release" and
"latest snapshot" move by themselves.

**Rows marked "(to renderer)".** No emulator GPU can draw Minecraft 26.x. Its OpenGL renderer needs
texture buffers (OpenGL ES 3.2) and its Vulkan renderer needs Vulkan 1.2 with dynamic rendering,
push descriptors and vertex attribute divisors. The emulator offers OpenGL ES 3.1 at most and
doesn't pass those Vulkan extensions through. This was tried with SwiftShader (`swiftshader_indirect`),
ANGLE on SwiftShader (`swangle_indirect`) and the runner's own Mesa llvmpipe/lavapipe (`-gpu host`).
These rows therefore pass when:
- the launcher downloaded the version, picked its Java (25) and started the game;
- the game got through its arguments, LWJGL, and window and graphics-context creation (`Using
  graphics backend` in `latest.log`);
- the row's Graphics API reached `options.txt` (the launcher logs the line it wrote);
- on Vulkan rows, the game tried its Vulkan renderer;
- and the only failure is that GPU limit (shader errors for texture buffers or fragment outputs,
  or the Vulkan feature check).

Any other error, crash or stall fails the row. Whether 26.x reaches the title screen is checked
only on a real phone.

<!-- EMULATOR-RESULTS -->
### Results

Launch test run 47537724449, commit `3ba14bc`, 2026-12-05. Versions were read from Mojang's live
manifest that day (latest release 26.3, latest snapshot 26.4-rc-1). Every row installed the APK
built from that commit.

| Row | Java (chosen from the version JSON) | Emulator GPU | Result | Real device (Test Lab) |
|---|---|---|---|---|
| 1.20.1 vanilla | 17 | SwiftShader (`swiftshader_indirect`) | ✅ Title screen ("Sound engine started") | not run yet |
| 1.21.11 vanilla | 21 | SwiftShader | ✅ Title screen ("Sound engine started") | — |
| 26.3 vanilla, Prefer OpenGL | 25 | ANGLE (`swangle_indirect`) | ⚠️ (to renderer) passed: game started; `options.txt` got `"opengl"`; stopped at the GPU limit (fragment-output shader error) | not run yet |
| 26.3 vanilla, Prefer Vulkan | 25 | ANGLE | ⚠️ (to renderer) passed: `options.txt` got `"vulkan"`; the game rejected the emulator's Vulkan (missing `VK_EXT_vertex_attribute_divisor` and others), fell back to OpenGL and stopped at the GPU limit | not run yet |
| 26.4-rc-1 vanilla, Prefer OpenGL | 25 | ANGLE | ⚠️ (to renderer) passed: stopped at the GPU limit (`GL_EXT_texture_buffer` not supported) | not run yet |
| 26.4-rc-1 vanilla, Prefer Vulkan | 25 | ANGLE | ⚠️ (to renderer) passed: `options.txt` got `"vulkan"`; the Vulkan feature check failed as above; stopped at the GPU limit | not run yet |
| Fabric on 26.3 | 25 | ANGLE | ⚠️ (to renderer) passed: Fabric Loader 0.20.1 loaded 4 mods; stopped at the GPU limit | — |
| P6-1 pre-launch checks (memory warning and fix; Forge mod in a Fabric instance, disabled) | — | SwiftShader | ✅ (on the previous run it found a real crash, fixed in `3ba14bc`, D-087) | — |
| P6-5 backups (create, restore over, restore as new) | — | SwiftShader | ✅ | — |
| P6-6 update checker (real Modrinth data: Lithium, FerriteCore) | — | SwiftShader | ✅ | — |
| P6-7 shortcuts (recent, launch from shortcut, removed on delete) | — | SwiftShader | ✅ | — |

✅ = passed fully. ⚠️ = passed as far as the emulator can go; the title screen of 26.x is not checked.


### Display and touch (emulator display test)

These rows reproduce the conditions of a phone report (Galaxy S25 Ultra, 26.4 Fabric: portrait
picture in the bottom-left corner, overlapping buttons, dead virtual mouse; fixes in D-109). The
emulator starts in **portrait with rotation lock on**. Each row presses Play and then checks
(D-110, `scripts/ci/display-check.py`):

| Check | How |
|---|---|
| Landscape | the activity's configuration is landscape, and its requested orientation is still `sensorLandscape` after SDL asked for its own |
| Framebuffer = surface × scale | the view (= window) size times the resolution scale, rounded to even numbers, equals the framebuffer, the size sent to the game, the GLFW window size and, for 26.x, the SDL window size |
| Picture fills the screen | the screenshot is landscape and none of its 16 cells is all black |
| Controls | exactly one control overlay; no two control boxes that can show together overlap |
| Virtual mouse (slide) | a drag moves the pointer by the finger's movement; a tap clicks the left button where the pointer is, at pointer × scale in game pixels |
| Direct touch (click) | a tap clicks at the finger; a drag holds the left button, follows the finger and releases where it ends |
| Default button | a tap on the drawn box of the default layout's F3 button sends F3 down and up |
| Scroll | a two-finger drag and a mouse-wheel turn each send a scroll to the game. Android 14's `adb shell input` has no scroll command and only one finger, so the debug build sends these two through the activity's own touch and mouse handlers |

| Row | Scale | Result |
|---|---|---|
| 1.20.1 (GLFW) | 50 % | ✅ all checks (framebuffer 320×160 for a 640×320 view) |
| 1.20.1 (GLFW) | 100 % | ✅ all checks |
| newest 1.21.x (GLFW) | 75 % | ✅ all checks (1.21.11; framebuffer 480×240) |
| newest release (SDL window; the emulator can't draw it, so orientation and sizes only) | 75 % | ✅ (26.4): SDL asked for sensor-portrait (7), the activity stayed sensor-landscape (6); SDL window 480×240 = framebuffer; start-up log hidden by the first frame |

Launch test run 49016320039, commit `3e470b5`, 2026-12-12; the emulator is 640×320 px at density 1. The first run (49014893138) passed every check but the mouse wheel, which `adb` on Android 14 can't send.

The default layout is also checked without an emulator: `LayoutGeometryTest` covers 12 landscape
screens from 540×320 dp (a 5" phone minus a cutout) to a 13" tablet, at 4 densities.

### Vulkan driver, graphics backend and OSHI (D-111, D-112, D-113)

From a phone report (Galaxy S25 Ultra, Adreno 830, 26.4 Fabric, Graphics API Vulkan): Turnip was
given to Minecraft's Vulkan renderer and found no GPU, so the game fell back to OpenGL without
saying so; MioLibPatcher's OSHI stub failed under Fabric; Java printed two warnings about the
launcher's `--add-exports`. Every launch-test row that starts the game now also checks:

| Check | Fails the row when |
|---|---|
| OSHI stub | `OshiLibcFunctionsStub` appears in `latest.log` or the launch log |
| Java warnings | "Unknown module: net.fabricmc… specified to --add-exports" (or another loader's main package) or "package sun.security.action not in java.base" |
| Vulkan driver logged | the game picked a backend but the launch log has no `Vulkan driver:` line |
| Backend result logged | the game picked a backend but the launch log has no `Graphics backend:` line ("Vulkan active", "Vulkan failed → OpenGL fallback (reason)" or "OpenGL; Vulkan not tried") |
| Prefer OpenGL | a Graphics API OpenGL row tried Vulkan first |

| Row (emulator) | Result |
|---|---|
| Fabric 26.4, OpenGL | ✅ no OSHI error; 0 "Failed retrieving info for group" warnings (before: 14, CPU and memory missing); started on OpenGL (`--graphicsBackend opengl`) |
| 26.4, OpenGL | ✅ "Graphics backend forced to opengl"; `Graphics backend: OpenGL (OpenGL); Vulkan not tried` |
| 26.4 and newest release candidate, Vulkan | ✅ `Vulkan driver: System driver (system-first: system driver lacks VK_KHR_dynamic_rendering, …; Turnip can't run on this GPU)`; native loader loaded the system `libvulkan.so`; `Graphics backend: Vulkan failed → OpenGL fallback (Device missing capabilities; driver: system libvulkan.so)`, the expected result on the emulator's GPU |
| NeoForge 26.4 | ✅ no OSHI errors |
| Forge 26.4 | ✅ no stub error; ⚠️ its system report still says "No SystemInfoProvider found" (hardware, software). A separate problem in ForgeBootstrap's module layer; the game runs |
| Quilt 26.4 / 26.4-pre-1 | ❌ **missed bug, corrected 2026-12-24.** Quilt had no loader for 26.4 that day. On 26.4-pre-1 the launcher picked Quilt Loader 0.24.0, which stopped before the game started ("Unsupported class file major version 69"). This row was wrongly written off here as "not testable"; the real fault was that the launcher picked a 2024 loader build (D-121, section "Loader builds" below) |

Runs 49822831660, 49822883259 (commit `040b9c7`), 49827011870 and 49827007510 (`c5a339e`), 2026-12-16.
**Not verified on an Adreno phone yet**: whether the S25 Ultra's own driver now gives
"Vulkan active". The device test's Vulkan rows on an Adreno phone check the chosen driver (section
below), once the Firebase secrets are set.

### Loader builds: which one the launcher picks (D-121)

**Why the Quilt 0.24.0 crash on 26.4.1 wasn't caught earlier.**

| Earlier test | Minecraft | Quilt Loader | Result |
|---|---|---|---|
| Every-version run 48121240172, 2026-12-08 | 1.20.1 and 1.21.11 | not recorded in the logs; the same code picked 0.24.0 for both | passed: 0.24.0 works there |
| Modpack row, run 51087429934 | 1.21.1 | 0.29.1, chosen by the pack | passed |
| Run 49822883259, 2026-12-16 | 26.4 | none listed that day | failed: "List is empty" |
| Run 49827007510, 2026-12-16 | 26.4-pre-1 | 0.24.0 | failed with this same error; wrongly written off as "not testable" |

So no Quilt row on Minecraft 26.x ever passed, no scheduled row covered Quilt on the newest release,
and the test logs didn't show which loader build was used.

**What runs now.** Every Monday (and on every launch-test push) the "Launcher's pick" rows start every
loader on the newest Minecraft release it has builds for, with the build "Create instance" would pick.
Each row prints that build, and the "Tested loader builds" job lists all of them. The `precheck` row
checks that an instance with Quilt 0.24.0 on the newest release is stopped before launch and updated
by one tap; the `crash` row reads the crash screen at normal and large font size.

**Results, 2026-12-24** (runs 51639392140 and 51641025413, emulator only):

| Loader | Minecraft | Build | Result |
|---|---|---|---|
| Fabric | 1.20.1 | 0.14.22 | ✅ title screen |
| Fabric | 1.20.1 | 0.20.1 | ✅ title screen |
| Fabric | 1.21.1 | 0.20.1 | ✅ title screen |
| Fabric | 1.21.11 | 0.20.1 | ✅ title screen |
| Fabric | 26.1.2 | 0.20.1 | ✅ title screen |
| Fabric | 26.4.1 | 0.20.1 | ⚠️ loader and game start, then the emulator GPU limit |
| Forge | 1.12.2 | 1.12.2-14.23.5.2864 | ✅ title screen |
| Forge | 1.20.1 | 1.20.1-47.1.39 | ✅ title screen |
| Forge | 1.20.1 | 1.20.1-47.4.32 | ✅ title screen |
| Forge | 1.21.11 | 1.21.11-61.2.6 | ✅ title screen |
| Forge | 26.1.2 | 26.1.2-64.1.8 | ✅ title screen |
| Forge | 26.4.1 | 26.4.1-68.0.2 | ⚠️ loader and game start, then the emulator GPU limit |
| Legacy Fabric | 1.12.2 | 0.20.1 | ✅ title screen |
| Legacy Fabric | 1.13.2 | 0.20.1 | ✅ title screen |
| NeoForge | 1.21.1 | 21.1.268 | ✅ title screen |
| NeoForge | 1.21.11 | 21.11.48 | ✅ title screen |
| NeoForge | 26.1.2 | 26.1.2.130 | ✅ title screen |
| NeoForge | 26.4.1 | 26.4.1.5-beta | ⚠️ loader and game start, then the emulator GPU limit |
| OptiFine | 1.20.1 | HD_U_I6 | ✅ title screen |
| OptiFine | 1.21.11 | HD_U_J9 | ✅ title screen |
| OptiFine | 26.3 | HD_U_K3 | ⚠️ loader and game start, then the emulator GPU limit |
| Quilt | 1.20.1 | 0.30.2 | ✅ title screen |
| Quilt | 1.21.1 | 0.29.1 | ✅ title screen |
| Quilt | 1.21.1 | 0.30.2 | ✅ title screen |
| Quilt | 1.21.11 | 0.30.2 | ✅ title screen |
| Quilt | 26.1.2 | 0.30.2 | ✅ title screen |
| Quilt | 26.4.1 | 0.30.2 | ⚠️ loader and game start, then the emulator GPU limit |
| Quilt | 26.4.1 | 0.31.0-beta.9 | ⚠️ loader and game start, then the emulator GPU limit |

⚠️ rows are not a pass: the emulator lacks `GL_EXT_texture_buffer`, so the title screen on Minecraft
26.2 and newer still has to be seen on a phone. Both Quilt builds asked for on 26.4.1 (0.30.2 and
0.31.0-beta.9) got equally far. The crash screen was read and looked at on a 320 dp wide screen at
font size 1.0 and 1.6.

### Better MC (BMC4 v59 Forge, BMC2 v40 Fabric, both from Modrinth; D-123, D-125, D-126)

| Check, 1 January 2027 | BMC4 | BMC2 |
|---|---|---|
| Install | passed, 340/340 files | passed, 336/336 files |
| Play as it is | froze: its Missing Mods Checker waits for 51 CurseForge files | froze: the same, 34 files |
| Checker turned off, without those files | **reached the title screen** | crashed while loading: mods need TerraBlender, Balm and FTB Library, which are on the list |
| With all files | not tested: needs a real CurseForge key | not tested: needs a real CurseForge key |

BMC2 also froze on a console question from its Memory Settings mod when it had less than 3000 MB. With D-126
the question is answered once and loading goes on.

### Real devices (Firebase Test Lab)

`.github/workflows/device-test.yml` runs the **arm64** debug APK on real phones in Firebase Test Lab
every Wednesday: one with an Adreno GPU and one with a Mali GPU, picked from the physical models Test
Lab offers that day (D-108). The instrumented test `DeviceLaunchTest` presses Play for:
- 1.20.1;
- Fabric 1.21.11;
- 26.1.2;
- the newest release, once with Prefer OpenGL and once with Prefer Vulkan.

A launch passes only if all three hold:
- `latest.log` reaches the title screen;
- the game is still running 20 s later;
- the screenshot is drawn.

On a real phone there is no "GPU limit" excuse: a blank screen or a renderer crash fails. Each run
keeps a video, logcat, `latest.log`, crash reports, a screenshot and the phone's reported GPU and
Vulkan support. The results fill the **Real device** columns here and in [VERSIONS.md](VERSIONS.md).
Setup and the free-quota schedule: docs/MAINTENANCE.md, section 9.

Status: the workflow is in place and builds. It has not run on a phone yet, because the Firebase
secrets (`FIREBASE_SA_KEY`, `FIREBASE_PROJECT_ID`) are not set.

### What the emulator does not prove

An emulator pass means the launcher, the downloads, Java and LWJGL work, and that the game reaches
its title screen with a **software** GPU (SwiftShader, on an x86_64 CPU). It does **not** prove
that the game runs on a real phone:
- **Real GPUs and their drivers are not tested.** Adreno (Qualcomm) and Mali (Arm) drivers behave
  differently from SwiftShader and from each other; most launch problems on phones are driver
  problems.
- **The arm64 build is not tested.** The emulator runs the x86_64 libraries and Java. The arm64
  JREs and renderer libraries that phones use are never loaded in CI.
- **Only three renderers are tested, and only on the emulator's x86_64 build.** The rows use the
  launcher's recommended renderer: MobileGlues from 1.17 on, Krypton Wrapper before (D-105). A
  comparison run on 1.7.10, 1.8.9, 1.12.2 and 1.16.5 showed MobileGlues reaching the title screen
  by the log but leaving the screen blank, while Krypton Wrapper and GL4ES drew it. Rows that pass
  by the log now also record whether the screenshot was drawn. Zink, Freedreno, Turnip, Panfrost
  and renderer plugins need real hardware.
- **26.x drawing is not tested, on OpenGL or Vulkan** ("(to renderer)" rows above). Whether a phone's
  driver offers OpenGL ES 3.2, or Vulkan 1.2 with dynamic rendering and push descriptors, only shows
  on the phone (Settings → Graphics compatibility).
- **Touch controls, performance, heat, memory pressure and Android killing the game in the
  background** are not tested.

### First real-device checklist

When you get a phone, do these once, in order, and write the results in "Device results" below:
1. Install the newest APK from the **Latest build** release (docs/MAINTENANCE.md, "Install the newest
   APK"). Open it and finish the welcome screen.
2. **Settings → Graphics compatibility**: note the OpenGL ES version, the Vulkan version, the driver
   and whether "Minecraft's Vulkan renderer" is supported.
3. Add an offline account. Create a vanilla instance of the **latest release**, leave the renderer on
   Automatic and the Graphics API on Auto, and press Play. Note whether it reaches the title screen
   and opens a new world.
4. The same instance with **Graphics API → Prefer OpenGL**, then **Prefer Vulkan** (if step 2 said
   supported).
5. A **1.20.1** vanilla instance (Java 17) and a **1.21.x** one (Java 21).
6. A **Fabric** instance of the latest release with Sodium from Browse.
7. Play for 10 minutes: check the touch controls, the FPS overlay and that the phone doesn't get too
   hot. Switch to another app and back.
8. If anything fails: tap **Share log** on the crash screen and keep the file; the crash screen also
   names the most common causes and offers a fix.

## Launch matrix (device)

Fill in device, SoC/GPU and Android version for each run. From Phase 3 on, launch vanilla rows from
an instance's **Play** button. The debug screen is still under Settings → Diagnostics. Loader rows
L1–L10 are testable from Phase 4 (steps P4-1 to P4-6).

| # | Minecraft | Java (auto) | Loader / content | MobileGlues | Krypton Wrapper | GL4ES | Kopper Zink | VirGL | Freedreno | Panfrost |
|---|---|---|---|---|---|---|---|---|---|---|
| M1 | 1.21.x (latest 1.21) | 21 | vanilla | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device (Adreno only) | Deferred — no device (Mali only) |
| M2 | 1.20.1 | 17 | vanilla | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| M3 | 1.16.5 | 8 | vanilla | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| M4 | 1.12.2 | 8 | vanilla | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| M5 | latest release | 21+ | vanilla | Deferred — no device | Deferred — no device | — (max 1.21.4) | Deferred — no device | Deferred — no device | Deferred — no device | — (max 1.21.4) |
| L1 | 1.21.x | 21 | Fabric + Sodium | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L2 | 1.20.1 | 17 | Forge, 50+ mods (modpack) | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L3 | 1.21.1 | 21 | NeoForge | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L4 | 1.21.x | 21 | Fabric + Iris + a shader pack | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L5 | 1.20.1 | 17 | Quilt + Fabric API | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L6 | 1.8.9 | 8 | Legacy Fabric | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L7 | 1.12.2 | 8 | Forge | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L8 | 1.16.5 | 8 | Forge | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L9 | 1.20.1 | 17 | OptiFine on its own | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |
| L10 | 1.20.1 | 17 | Forge + OptiFine as a mod | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device | Deferred — no device |

Device results:

| Date | Device | SoC / GPU | Android | APK (name) | Tests run | Result |
|---|---|---|---|---|---|---|
| — | Deferred — no device | — | — | — | — | No device available yet |

---

## Phase 1 manual test steps

**Status: Deferred — no device.**

Use the **arm64-v8a** APK from the latest green Build run (see `docs/BUILD.md` §3). Use Wi-Fi: the
first launch of a version downloads 400–700 MB.

### T1: Install and open
1. Install `VerdantLauncher-…-arm64….apk`.
2. Open **Verdant Launcher**.

**Expected:** a dark screen titled **"Engine test"** with an offline-username field, a Minecraft version
picker set to the newest 1.21.x release, a renderer picker, a memory slider and an
**Install & launch** button. The unofficial-build notice is at the bottom.

### T2: Username validation (offline accounts)
1. Type `ab`. **Expected:** red helper text "3–16 characters: letters, numbers and _" and the button
   disabled.
2. Type `bad name!`. **Expected:** the same.
3. Type `Tester_01`. **Expected:** no error, button enabled.

### T3: Vanilla 1.21.x, default renderer (matrix M1, first column)
1. Username `Tester_01`, keep the default version and renderer, memory about 2048 MB, then tap
   **Install & launch**.
2. **Expected while installing:** a progress bar and status text that moves through version JSON,
   client jar, libraries `n/N`, asset index, assets `n/N`, then "Preparing runtime / components",
   then "Starting game…". No error card.
3. **Expected in the game screen:** a black screen with a scrolling log panel on the left. Within
   about 30–120 s the Mojang loading screen appears, the log panel hides, and the **title screen** shows
   "Minecraft 1.21.x/Verdant Launcher 0.x.y" in the bottom-left corner (from Phase 2 on; Phase 1 showed
   "Minecraft 1.21.x/release"). It must not show "Demo".
4. Tap **Singleplayer → Create New World → Create New World**. Use the free cursor: drag to move it,
   tap to click.
5. **Expected in the world:**
   - Dragging turns the camera.
   - The **W A S D** pad moves you and **⎵** jumps.
   - Holding a finger still for about 0.4 s breaks blocks; a quick tap places or uses.
   - **E** opens the inventory and **Esc** (or the Android back gesture) opens the pause menu.
   - **⌨** opens a text box whose text appears in chat (press **T** first).
   - **F3** shows the debug overlay. It names the GL renderer in the top right, for example "MobileGlues", "gl4es" or "zink".
6. Pause → **Save and Quit to Title** → **Quit Game**.
   **Expected:** the game closes and the launcher opens again by itself (from Phase 2 on). No error
   dialog appears, because the exit code is 0.

### T4: Offline relaunch
1. After T3, turn on **airplane mode**.
2. Open the app and tap **Install & launch** again with the same version.

**Expected:** no download errors. Files are verified from disk and the game reaches the title screen
again. This proves offline accounts and the cached manifest work without a network.

### T5: Every renderer (rest of M1)
Repeat T3 steps 1–3 for each entry in the renderer picker. The picker lists the recommended
renderers for your GPU first.
- If a renderer doesn't support the chosen version, the launcher falls back to the recommended one
  and says so in the status text. Record that as "fallback".
- Freedreno is meant for Adreno (Snapdragon) GPUs and Panfrost for Mali. A failure on the other GPU
  family is expected and is not a bug.

### T6: Older versions (M2–M4)
Repeat T3 with **1.20.1**, **1.16.5** and **1.12.2**.
- **Expected:** the launcher picks Java 17 for 1.20.1 and Java 8 for 1.16.5 and 1.12.2 by itself. The first
  launch of each Java version unpacks it, which takes 10–30 s.
- 1.12.2 shows the classic title screen.

### T7: Memory setting
Set memory to the maximum, then launch 1.21.x and open F3.

**Expected:** the "Mem" line in F3 shows a maximum close to the value you chose.

---

## Phase 2 manual test steps

**Status: Deferred — no device.**

Phase 2 is the core layer: accounts, settings, instances, Java runtimes and installer options. The
Modrinth-style UI is Phase 3, so these tests still use the **Engine test** screen, which now has an
**Accounts** section. Install the APK from the Phase 2 Build run **over** the Phase 1 app. You don't
need to uninstall it, and downloaded game files are kept.

### P2-1: Offline accounts
1. Under **Accounts**, type `ab` in **New offline account name**.
   **Expected:** red text "3–16 characters: letters, numbers and _" and **Add** is disabled.
2. Type `bad name!`. **Expected:** the same.
3. Type `Tester_01` and tap **Add**. **Expected:** "Tester_01" appears in the list with the
   badge **Offline** and its radio button selected. The name field clears.
4. Add `Tester_02`. **Expected:** two accounts, and Tester_01 stays selected.
5. Add `Tester_01` again. **Expected:** no duplicate is created.
6. Select Tester_02, close the app (swipe it away in Recents) and reopen it.
   **Expected:** Tester_02 is still selected. The default account is saved.
7. Tap **Remove** on Tester_02. **Expected:** it disappears and Tester_01 becomes selected.

### P2-2: Offline skin (local skin server)
1. Save a 64×64 Minecraft skin PNG to the phone, for example a skin from a skin site.
2. Optionally tick **Next skin uses the slim (Alex) model**. Then tap **Skin** next to Tester_01 and pick the PNG.
   **Expected:** no error. The account line says the account has a skin.
3. Try a PNG that isn't 64×64 or 64×32, such as a photo.
   **Expected:** an error card: "Skins must be 64×64 or 64×32 pixels (this one is W×H)."
4. Launch 1.21.x with Tester_01, create or open a world and press **F5** twice to see your player
   from the front.
   **Expected:** the player wears your skin, with slim arms if you ticked slim. `launcher_latest.log` has the line
   "Using offline skin server on port …".
5. Turn on airplane mode and repeat step 4. **Expected:** the skin still shows, because nothing leaves the
   phone.

### P2-3: Microsoft sign-in (only if the build has `MS_CLIENT_ID`)
Without the secret, the button reads **"Microsoft sign-in isn't set up in this build"** and is
disabled. That is the expected result for builds without the secret.
1. Tap **Sign in with Microsoft**. **Expected:** within a few seconds a card shows an 8–9 character
   code.
2. Tap **Copy code & open page**, paste the code on the Microsoft page and sign in with an account that owns
   Minecraft: Java Edition.
   **Expected:** within about 10 s of approving, the account appears with the **Microsoft** badge and
   your real Minecraft name.
   - If the Azure app isn't approved for Minecraft yet, you get the error "Minecraft refused this app's
     sign-in (the client ID isn't approved…)". That is the documented limitation in D-018.
   - An account without the game shows "This Microsoft account doesn't own Minecraft…".
3. Launch 1.21.x with the Microsoft account. **Expected:** the title screen has no "Demo" text, and
   your real skin shows in game (F5). **Multiplayer** is enabled.
4. Tap **Cancel** during step 1 on another try. **Expected:** the code card disappears and no account is added.

### P2-4: Microsoft account offline relaunch
1. After P2-3, launch once online, then turn on airplane mode and launch again within 24 h.
   **Expected:** the game starts. The launcher reuses the still-valid token, and singleplayer works.
2. If it says the sign-in expired, record that, with the time since the last online launch.

### P2-5: Play time and exit handling
1. Launch any version, stay in the game for at least 2 minutes, then **Quit Game**.
   **Expected:** the launcher reopens by itself with no error dialog.
   `Android/data/dev.verdant.launcher/files/instances/debug-<version>/instance.json` now has
   `"playTimeMs"` of at least 120000. You can read it with a file manager or `adb shell cat`.
2. Launch again, and while in game, force-stop the app from Android Settings → Apps.
   **Expected:** nothing is corrupted, and the next launch works. Play time for the killed session may be lost.

### P2-6: Settings persist
1. Set memory to 3072 MB, choose a non-default renderer and launch.
2. Close the app fully, reopen it and look at the screen.
   **Expected:** memory and renderer show the values you set, because they are saved in the instance and in the global settings.

authlib-injector (LittleSkin and similar) and nide8auth sign-in are finished in the core layer and
unit-tested. Their screens arrive with the Phase 3 accounts page, and the device test for them is in
the Phase 3 steps.

---

## Phase 3 manual test steps

**Status: Deferred — no device.**

Phase 3 replaces the debug screen with the full launcher UI. Install the APK from the Phase 3 Build
run **over** the Phase 2 app. Accounts, settings and downloaded game files are kept.

### P3-1: Welcome screen (first start)
1. Open the app.
   **Expected:** a screen titled "Welcome to Verdant Launcher" with three steps (Add an account,
   Create an instance, Press Play), the unofficial-build notice, an **Add an account** button and
   **Skip for now**. On an arm64 phone there is **no** "Unsupported processor" card.
2. Tap **Skip for now**. **Expected:** Home opens.
3. Close the app fully (swipe it away in Recents) and reopen it.
   **Expected:** Home opens directly and the welcome screen doesn't come back.

### P3-2: Navigation shell
1. Phone in portrait. **Expected:** a bottom bar with Home, Library, Browse, Accounts and Settings,
   and a top bar with the app name, a tasks button and an account avatar.
2. Tap each tab. **Expected:** each page opens. Browse says it's coming in Phase 4.
3. On a tablet or foldable (or with the phone in landscape if it's at least 600 dp wide), check the layout.
   **Expected:** a navigation rail on the left instead of the bottom bar.

### P3-3: Accounts
1. **Accounts → Add account → Offline**, type `ab`.
   **Expected:** "3–16 characters: letters, numbers and _" and **Add** disabled.
2. Type `Tester_03`, optionally pick a skin PNG under **Skin (optional)**, tap **Add**.
   **Expected:** the sheet closes, Tester_03 is listed with the **Offline** badge, and its head shows the
   skin's face (or a letter tile without a skin).
3. On Tester_03, open **⋮ → Add cape (PNG)** and pick a 64×32 cape PNG.
   **Expected:** the row shows "Cape". A 64×64 image instead gives "Capes must be 64×32 pixels…".
4. **⋮ → Use by default** on another account. **Expected:** the star moves to it. The avatar in the top
   bar changes too.
5. Tap the avatar in the top bar. **Expected:** a dropdown lists every account with its badge.
   Choosing one makes it the default.
6. Launch a game with Tester_03 (P3-5) and press **F5** twice.
   **Expected:** the skin and, from behind, the cape are visible.

### P3-4: authlib-injector and nide8auth (optional, needs an account on such a server)
1. **Add account → authlib-injector**. Under **Server address or ID** enter
   `https://littleskin.cn/api/yggdrasil` (or your server's URL), then your email and password, and tap
   **Sign in**.
   **Expected:** the account appears with the **authlib-injector** badge and the server's name. If
   the account has several characters, a "Choose a character" dialog comes first. A wrong password
   shows the server's own error message.
2. Launch a game with it. **Expected:** the server's skin shows in game (F5), and no "Demo" text.
3. nide8auth: enter the 32-character server ID instead of a URL.
   **Expected:** the same flow, and `launcher_latest.log` has `nide8auth` in the `-javaagent` line.

### P3-5: Create an instance and play
1. Home → **Create an instance** (or the **+** button in Library). Name it `Test 1.21`, keep
   **Vanilla** and the newest release, tap **Create**.
   **Expected:** the instance page opens. Fabric, Forge, NeoForge and Quilt are visible but greyed
   out, with a note that they come in Phase 4.
2. Tap **Play**.
   **Expected:** the button shows progress. The tasks button in the top bar shows a ring, and its
   panel lists "Launching Test 1.21" with the current step (version JSON, libraries n/N, assets
   n/N, …). The game then opens as in T3.
3. In the game, return to the launcher with the Android home or recents button.
   **Expected:** the top bar shows a "Minecraft is running" chip with **Stop**. **Play** on
   the instance is now **Stop**.
4. Tap **Play** on a *different* instance while the game runs.
   **Expected:** a message that a game is already running, and no second launch.
5. Tap **Stop**. **Expected:** the game process ends, the chip disappears, and **Play** is back.
6. Launch again, play normally, and quit from the game's menu.
   **Expected:** the launcher reopens on its own with no error. Home's "Jump back in" shows the
   instance first, with its play time.

### P3-6: Library
1. Create two more instances (for example 1.20.1 and 1.16.5).
2. Library: type part of a name in **Search instances**.
   **Expected:** the list filters as you type. A search with no hits shows "No instances match your search".
3. **Sort** by Name, Last played, Play time, Game version and Date created.
   **Expected:** the order changes accordingly.
4. **Group** by Loader, then by Group after giving an instance a group in its Settings tab.
   **Expected:** a heading per group.
5. Long-press a card → **Pin**. **Expected:** the instance moves to the top, on Home as well.

### P3-7: Instance page: Content
1. Open an instance → **Content** → **Mods** → **Add from file**, and pick any `.jar`.
   **Expected:** it is listed with its size. The file is in the instance's `mods/` folder.
2. Turn its switch off. **Expected:** the switch stays off, and the file is renamed to `….jar.disabled`.
   Switching it back on removes the suffix.
3. Add the same file again. **Expected:** a second entry "name (2).jar" is added, and nothing is overwritten.
4. Delete it. **Expected:** a confirmation dialog, then the entry is gone.
5. Repeat steps 1 and 4 for **Resource packs** (a `.zip`) and **Shader packs**.

### P3-8: Worlds and servers
1. After creating a world in P3-5, open **Worlds**.
   **Expected:** the world's name, game mode, Minecraft version and "last played" time.
2. In the game, add a server under Multiplayer, quit, and open **Worlds** again.
   **Expected:** a **Servers** section lists it by name and address.
3. Delete a test world. **Expected:** a confirmation dialog, then the world folder is removed.

### P3-9: Logs
1. While the game is running, open the instance → **Logs**.
   **Expected:** `latest.log` grows live, about every 1.5 s. Warnings are amber, and errors and
   stack traces are red.
2. Type in **Search log**. **Expected:** only matching lines are shown.
3. **Share**. **Expected:** the Android share sheet opens with the log file attached.

### P3-10: Instance settings
1. **Settings** tab: turn on the **Memory** override and set 3072 MB. Pick another **Renderer**.
   **Expected:** both stick after leaving and reopening the page. Other instances still use the global values.
2. Launch and open F3. **Expected:** max memory is about 3072 MB, and the renderer line matches.
3. Rename the instance and pick an **Icon** from the gallery.
   **Expected:** the new name and icon show on the page, in Library and on Home.
4. **Minecraft version** → choose an older release.
   **Expected:** the version changes, and the next Play installs it.
5. **Verify and repair files**. **Expected:** a task in the task panel, ending with "All files verified".
6. **Auto-join server**: enter a server address and launch.
   **Expected:** the game connects to that server straight after loading (1.20+ uses quick play).
7. Page menu **⋮ → Duplicate**, then **⋮ → Delete** on the copy.
   **Expected:** the copy appears with its worlds, and deleting it removes only the copy.

### P3-11: Open folder
1. Instance page **⋮ → Open folder**.
   **Expected:** the system Files app opens inside this instance's game folder. It shows the
   `mods`, `saves` and `logs` folders that exist.
2. In the Files app's side menu, look for "Verdant Launcher".
   **Expected:** it is listed as a storage location you can browse.
3. With storage set to an SD card (P3-14), **Open folder**.
   **Expected:** a message that the path was copied instead.

### P3-12: Appearance
1. **Settings → Appearance → Theme: Light**. **Expected:** the whole app switches to light at once.
   Switch back to **Dark**.
2. Tap each **Accent colour** circle. **Expected:** buttons, the selected tab and the app name change colour.
3. **Background image** → pick a photo.
   **Expected:** the photo shows faintly behind every page. **Image visibility** makes it stronger or
   weaker. On Android 12+, **Blur** softens it. **Remove** restores the plain background.
4. **Fullscreen launcher** on. **Expected:** the status and navigation bars hide. Swiping from an
   edge shows them for a moment.
5. **Language → العربية**.
   **Expected:** the app restarts in Arabic, the layout is mirrored (bottom bar order and back
   arrows reversed), and nothing is cut off. Switch back to **Follow system** or English.

### P3-13: Java
1. **Settings → Java**. **Expected:** the unpacked runtimes, each with its Java version and
   architecture.
2. Under **Bundled runtimes**, tap **Unpack** on Java 17 (or **Reinstall** if it's there).
   **Expected:** a task "Unpacking Java 17", and the runtime is listed afterwards.
3. Delete a bundled runtime, then launch an instance that needs it.
   **Expected:** the launch unpacks it again by itself.

### P3-14: Downloads and storage
1. **Settings → Downloads**: change **Download source** and **Concurrent downloads**.
   **Expected:** both are kept after a restart.
2. With an SD card, choose it under **Storage location**.
   **Expected:** a "Restart to switch storage" dialog. After a full restart, instances are empty
   because the new location is empty. Switching back and restarting shows the old instances again.
3. **Open launcher folder**. **Expected:** the Files app opens at the launcher's folder (internal storage).

### P3-15: Renderer options
1. **Settings → Game defaults → Renderer options**: turn on **Sustained performance mode** and play
   for 10 minutes.
   **Expected:** the game runs normally. Note whether FPS drops less over time than before.
2. **Zink: use the system Vulkan driver** (Adreno only): pick Kopper Zink as the renderer, turn the
   option on, and launch.
   **Expected:** the game starts, and F3 names your phone's Vulkan driver instead of Turnip. Record
   a failure as a result, not a launcher bug.
3. **Fixed-function emulation layer: Off**, then launch 1.12.2 with MobileGlues.
   **Expected:** record whether it still starts. Set it back to **Automatic** afterwards.

### P3-16: Crash screen
1. In an instance's **Settings**, set **JVM arguments** to `-Xmx999999m` and tap **Play**.
   **Expected:** the game process fails, and the launcher shows "Minecraft stopped unexpectedly" with
   the exit code, a hint, the end of the log, **Share log**, **Play again** and **Close**.
2. Tap **Share log**. **Expected:** the share sheet with `launcher_latest.log` and `latest.log`, when
   the game wrote one.
3. Clear the JVM arguments and tap **Play again**. **Expected:** the game starts normally.

### P3-17: Diagnostics and About
1. **Settings → Diagnostics → Launcher logs**.
   **Expected:** the share sheet with up to three `launcher-<date>_<time>.log` files. The newest
   begins with the app version, phone model, Android version and ABIs.
2. **Keep launcher logs for**: set 1 day, restart the next day.
   **Expected:** older launcher logs are gone. The Files app shows `logs/` under the launcher folder.
3. **Engine test screen** opens the Phase 1 screen, which still works as in T3.
4. **Settings → About**.
   **Expected:** app version and commit, the GPL-3.0 notice, the unofficial-build notice and the
   **Built on** list (Zalith Launcher 2, PojavLauncher, the renderers, LWJGL, authlib-injector and
   others). Tapping an entry opens its project page.

Reply with pass or fail for each P3 test, plus the device details listed under "What to send back".
Launch rows in the matrix stay **Not verified** until you report them.

## Phase 4 manual test steps

**Status: Deferred — no device.**

Install the `apk-arm64-v8a` APK from the Phase 4 Build run over the Phase 3 one; your accounts and
instances stay. A loader (Fabric, Forge and the rest) downloads the first time you press **Play** or
**Repair**, so the first start of a modded instance takes longer. Forge and NeoForge then run their
installer, which can take several minutes on a phone. The task panel (top bar) shows each step.

Use **MobileGlues** for the loader rows unless a step says otherwise, then repeat a row with the other
renderers if you have time. Matrix rows L1–L10 cover these tests.

### P4-1: Fabric + Sodium (matrix L1)
1. **Library → Create instance**: latest 1.21.x, loader **Fabric**, newest loader version. Leave
   **Install Fabric API** on. Tap **Create**.
   **Expected:** the instance appears at once. The task panel shows "Installing Fabric API" and
   finishes. The instance's **Content → Mods** lists Fabric API with its icon and version.
2. Tap **Browse** in the Content tab. **Expected:** Browse opens on **Mods**, with a bar saying it installs to
   this instance and only shows content for its version and loader.
3. Search `Sodium` and tap **Install** on Sodium, then **Install** in the dialog.
   **Expected:** the dialog names Sodium's version. Once the task ends, the button reads
   **Installed**, and the instance lists Sodium.
4. Go back to the instance and tap **Play**.
   **Expected:** the task panel shows the Fabric loader downloading, then the game starts. F3 shows
   `fabric` next to the version (top left). **Options → Video Settings** opens Sodium's settings
   screen.

### P4-2: Forge 1.20.1 with 50+ mods (matrix L2)
1. If the phone has 8 GB of RAM or more, set **Settings → Java → Memory** (or the instance's
   memory) to 4096 MB first.
2. **Browse → Modpacks**. Open **Filters** and pick game version **1.20.1** and loader **Forge**.
   Choose a pack with 50–150 mods. The pack page's description usually gives the count. Avoid
   packs with several hundred mods on a phone.
3. Tap **Install**. **Expected:** "Installs as a new instance". The task panel shows the pack's
   files downloading, then "Installing Minecraft 1.20.1", then the Forge installer steps. A new
   instance named after the pack appears in **Library**.
4. Tap **Play**. **Expected:** Forge's loading screen with a progress bar, then the main menu. The
   **Mods** button lists all the pack's mods (50+). Write down how long the first start took.

### P4-3: NeoForge (matrix L3)
1. Create an instance: **1.21.1**, loader **NeoForge**, newest version. Tap **Create**, then **Play**.
   **Expected:** the NeoForge installer steps run in the task panel, then the game starts. The main
   menu's bottom-left corner names NeoForge and its version, and there's a **Mods** button.

### P4-4: Iris + shader pack (matrix L4)
1. Create a Fabric instance for latest 1.21.x (Fabric API on). **Browse** (Content tab), search `Iris`
   and tap **Install**.
   **Expected:** the dialog says Sodium is installed with it as a required dependency, unless it's
   already there.
2. Switch the type pill to **Shaders**, search `Complementary` (or `BSL`) and tap **Install**.
   **Expected:** the pack goes to the instance's **Content → Shader packs**.
3. **Play**, then **Options → Video Settings → Shader Packs**, and pick the pack.
   **Expected:** the world renders with shadows and the shader's lighting. Note the FPS (F3) and the
   renderer. A renderer that can't run shaders is a result to record, not a launcher bug.

### P4-5: Quilt, Legacy Fabric, older Forge (matrix L5–L8)
For each row, create the instance, tap **Play**, and check that the main menu appears:
- **L5:** 1.20.1 **Quilt** with **Install Fabric API** on. **Expected:** F3 shows `quilt`.
- **L6:** 1.8.9 **Legacy Fabric**. **Expected:** the main menu appears (Java 8 chosen automatically).
- **L7:** 1.12.2 **Forge**, the recommended build. **Expected:** the installer runs, then Forge's
  1.12.2 loading screen, then the menu with **Mods**.
- **L8:** 1.16.5 **Forge**. **Expected:** as L7.

### P4-6: OptiFine (matrix L9, L10)
1. **L9, OptiFine on its own:** create a **1.20.1** instance with loader **OptiFine** and the newest
   build, then **Play**.
   **Expected:** the task panel shows OptiFine downloading from optifine.net, then "Running OptiFine's
   patcher", then the game starts. **Options → Video Settings** has OptiFine's pages (**Shaders…**,
   **Quality…**, **Performance…**).
2. **L10, OptiFine with Forge:** open a **Forge 1.20.1** instance. In **Content → Mods** tap
   **Add OptiFine** and pick a build.
   **Expected:** the OptiFine jar appears in the mod list. The picker says which Forge version the
   build needs. On **Play**, Forge's **Mods** list shows OptiFine and the OptiFine video settings
   appear. If the Forge version doesn't suit the build, the game stops with a crash screen. Record
   that, and the Forge version, as the result.

### P4-7: Browse
1. Open **Browse** from the navigation. Tap each type pill (**Modpacks**, **Mods**, **Resource
   packs**, **Data packs**, **Shaders**).
   **Expected:** each shows popular projects with icon, name, author, summary, downloads and
   follows.
2. Search `map`, change **Sort** (Relevance, Downloads, Follows, Newest, Updated), and set
   **Filters** (game version, loader, two categories).
   **Expected:** results change to match and the filter button shows a count. **Clear all** resets
   it.
3. Scroll to the bottom. **Expected:** more results load until there are no more.
4. Open a project. **Expected:** header with icon, author, downloads, followers and links. The
   **Description** tab shows the formatted text with images. **Versions** lists versions with
   Release/Beta/Alpha badges and game versions. **Gallery** shows images, when there are any.
5. Turn on airplane mode and search.
   **Expected:** an error message with **Retry** instead of an empty list. Retry works once you're
   back online.

### P4-8: Dependencies
1. Create a Fabric 1.21.x instance with **Install Fabric API** off. **Browse** (Content tab), search
   `Mod Menu`, tap **Install**.
   **Expected:** the dialog lists Fabric API as installed with it. Both appear in the instance.
2. Install Mod Menu again. **Expected:** the button reads **Installed**. The dialog says this version
   is already installed.

### P4-9: CurseForge
1. Without a key, **Browse → CurseForge**. **Expected:** a short setup guide, not an empty page.
2. **Enter key**, type something wrong, **Save**. **Expected:** "CurseForge key missing or invalid".
3. Save your real key. **Expected:** "CurseForge accepts this key." Back in Browse, results appear.
4. Try each type (modpacks, mods, resource packs, shaders, data packs, worlds), a search, each sorting,
   and the version, loader and category filters. Open a project: description, versions, gallery.
5. Install `Just Enough Items` to a Forge 1.20.1 instance. **Expected:** it appears in the instance.
6. Install a mod whose author blocks other apps. **Expected:** **Open page** opens CurseForge in the
   browser; after downloading, **Import file** adds it. Another file is refused with a reason.
7. Close and reopen the app. **Expected:** Browse is still on CurseForge.
8. **Settings → CurseForge → Remove**. **Expected:** Browse shows the guide again; installed mods stay.

9. With your key saved, install **Better MC [FORGE] BMC4** from the Modrinth side of Browse. **Expected:** it also
   gets the pack's CurseForge files; the ones that block other apps are listed on the instance's **Content** tab.
   **Play** offers to get what is missing instead of freezing. Do the same with **Better MC [FABRIC] BMC2**.

### P4-10: Import a modpack from a file
For each file you can get, tap the **upload** icon at the top of **Library** and choose it:
1. A `.mrpack` downloaded from modrinth.com in your browser.
2. A CurseForge modpack `.zip` downloaded from curseforge.com.
3. A MultiMC or Prism Launcher instance `.zip`, exported from a computer.
4. An MCBBS modpack `.zip` (has `mcbbs.packmeta` inside), if you have one.

**Expected:** the task panel shows the import. A new instance appears with the pack's name, version
and loader, and **Play** starts it. A file that isn't a modpack shows "This file isn't a modpack
the launcher can read."

### P4-11: Export and re-import
1. On a modded instance, open the **⋮** menu → **Export** → **Modrinth pack (.mrpack)**. Enter a version,
   leave **Include worlds** off, and save.
   **Expected:** a `.mrpack` file where you saved it. Importing it (P4-10) gives an instance with the
   same mods and config.
2. Do the same with **Full backup (.zip)** and **Include worlds** on.
   **Expected:** the import includes the worlds as well.

### P4-12: Worlds, data packs and screenshots
1. **Worlds → Import world**, choose a `.zip` of a world.
   **Expected:** the world appears in the list. A name that's already taken gets a number added.
2. On a world, tap the **data packs** button. Add a data pack `.zip`, turn it off and on, then delete
   it. **Expected:** the list follows each change.
3. **Browse → Data packs**, install one from an instance.
   **Expected:** you're asked which world, and it appears in that world's data packs.
4. In game, press F2 (or the screenshot key) a few times, then quit.
   **Expected:** **Screenshots** shows them in a grid. **Share** opens the share sheet with the image
   and **Delete** removes it.

### P4-13: Content details
1. Add a Fabric or Forge mod `.jar` from your phone with **Content → Add from file**.
   **Expected:** the row shows the mod's own name, version and icon, not only the file name.
2. Delete a mod installed from Browse, then find it in **Browse** (Content tab).
   **Expected:** the button reads **Install** again.

### P4-14: Favourites and open by ID
1. On a mod's page, tap the **heart** (top bar). **Expected:** it fills. In **Browse → Mods**, the
   **Favourites** pill lists the mod. Tapping the heart again removes it from the list.
2. **Browse → ⋮ → Open by ID or link**, enter `AANobbMI`.
   **Expected:** Sodium's page opens. `https://modrinth.com/mod/iris` opens Iris. With a CurseForge
   key, `238222` with **CurseForge** opens Just Enough Items.
3. Enter `not a project`. **Expected:** "No project with that ID or link".

Reply with pass or fail for each P4 test and fill in matrix rows L1–L10 for each renderer you tried.
Include the device details listed under "What to send back".

## What to send back

For each test: **pass/fail**, phone model, Android version, the renderer used, and on failure:
- a screenshot, and
- the log files: on the crash screen, or the instance's **Logs** tab, tap **Share log**. They are
  `launcher_latest.log` and `latest.log` in the instance's `logs/` folder. For a loader that fails
  to install, also send **Settings → Diagnostics → Launcher logs**. Over USB:
  `adb pull /sdcard/Android/data/dev.verdant.launcher/files/instances/ ./verdant-logs`.

Results are recorded in the tables above. A launch stays **Not verified** until you report it.

## Phase 5 manual test steps

**Status: Deferred — no device.**

Install the `apk-arm64-v8a` APK from the Phase 5 Build run over the Phase 4 one. Use any instance
that already starts (for example vanilla 1.20.1 from T6 or Fabric from P4-1). Control settings are
under **Settings → Controls → Settings**, and the same pages are in the game's menu.

### P5-1: Default layout in game
1. Start the instance and enter a world.
   **Expected:** the default on-screen layout (Zalith's) appears: joystick or movement pad, jump,
   sneak, inventory, chat and the other buttons, at full opacity.
2. Move, jump, open the inventory, then close it.
   **Expected:** each button does what its label says; buttons vibrate briefly when pressed
   (if **Vibrate** is on).
3. In the inventory, drag a finger on empty space.
   **Expected:** the mouse pointer follows the drag (slide mode); a tap clicks; a long press holds
   the left button so an item can be dragged.

### P5-2: Camera, gestures and hotbar
1. In the world, drag on empty screen.
   **Expected:** the camera turns smoothly; buttons under other fingers keep working.
2. Turn on **Gestures** (tap = right, long press = left). Tap, then long-press a block.
   **Expected:** tap places or uses; long press breaks the block.
3. Tap each hotbar slot, slide along the hotbar, double-tap it, long-press it.
   **Expected:** the tapped slot is selected; sliding changes slot; double tap swaps hands;
   long press drops the item. Change **GUI scale** in Minecraft's video settings; the touch zone
   still lines up with the hotbar.
4. Set **Ignore mouse touches** to **Left half**, open a chest.
   **Expected:** touches on the left half don't move the pointer; the right half does.

### P5-3: Menu ball and in-game menu
1. Tap the round menu button; drag it to another place and restart the game.
   **Expected:** the menu opens; the button stays where you left it.
2. In the menu: **Keyboard**, type `hello`, **Enter** in chat.
   **Expected:** the keyboard opens and the text reaches the chat.
3. **Send text** with `/time set day`, with chat open.
   **Expected:** the text appears in the chat line.
4. **Send key** → F3.
   **Expected:** the debug screen toggles.
5. Turn on **FPS** and **Memory**.
   **Expected:** both appear at the top centre and update every second.
6. **Force close** → confirm.
   **Expected:** the game ends and the launcher returns, with no crash screen.
7. Press Back in game, step by step.
   **Expected:** the keyboard closes first; then an open menu closes; then Back works as Esc (it
   opens Minecraft's pause menu). Turn off **Menu button** and restart the game: a message says
   Back opens the menu, and Back does.

### P5-4: Keyboard magnifier
1. Open chat and the keyboard on a phone where the keyboard covers about half the screen.
   **Expected:** a window above the keyboard shows the chat line at 2×, updating as you type.
2. Drag and pinch inside it; tap its close button.
   **Expected:** it pans and zooms (up to 4×); after closing, a small search button brings it back.

### P5-5: Layout manager and editor
1. **Settings → Controls → Layouts → New layout**, name it `Test`, then **Edit**.
   **Expected:** the editor opens in landscape with an empty layer.
2. Add a button, give it the key `E` and the label `Inv`, resize it, add a joystick, **Save**.
   **Expected:** "Saved". Leaving without saving asks whether to discard.
3. **Use** the layout, start the game.
   **Expected:** only `Inv` and the joystick show; `Inv` opens the inventory.
4. In game, menu → **Change layout** → default.
   **Expected:** the default layout returns without restarting.
5. Export `Test`, delete it, import the exported file. Import a layout made in Zalith Launcher 2.
   **Expected:** both import and show their names; a non-layout JSON file gives an error message.
6. Per instance: instance **Settings → Control layout** → `Test`.
   **Expected:** only that instance uses `Test`.

### P5-6: Physical mouse, keyboard and controller
1. With a Bluetooth or USB mouse and keyboard, play.
   **Expected:** the mouse is captured in game and turns the camera; menus show the system pointer;
   typing works, including Shift and Ctrl shortcuts.
2. With a game controller: move, look, jump (A), sneak (B), menus (A clicks, B goes back).
   **Expected:** Zalith's default mapping; the on-screen layout hides while the controller is used.

### P5-7: Gyroscope
1. Turn on **Gyroscope**, enter a world, hold the phone in landscape with the top to the left.
   **Expected:** turning the phone left looks left; tilting the top towards you looks up.
2. Repeat with the top to the right.
   **Expected:** the same directions.

### P5-8: Narrator, links and folders
1. Press Ctrl+B (physical keyboard) or turn on Minecraft's narrator in Accessibility settings.
   **Expected:** the narrator reads menu items aloud through the phone's text-to-speech.
2. **Options → Resource Packs → Open Pack Folder**.
   **Expected:** the Files app opens at the instance's `resourcepacks` folder.
3. Click a link in chat (for example from `/tellraw`), confirm.
   **Expected:** the browser opens it.

### P5-9: File manager
1. Instance page → menu → **Files**. Open `options.txt`, change a value, **Save**.
   **Expected:** the change is saved; in game, the option changed.
2. Delete a mod, open the trash, **Restore**.
   **Expected:** the mod is back in `mods/`.
3. Create a folder, rename it, delete it, **Empty trash**.
   **Expected:** each step works; the trash is empty.

### P5-10: Microsoft skin and cape (only with a Microsoft account)
1. Accounts → the Microsoft account's menu → **Skin and cape** → **Upload classic** with a 64×64 PNG.
   **Expected:** the skin uploads and shows in game after the next start.
2. Choose a cape you own, then **No cape**.
   **Expected:** the cape changes in game after the next start; a picture that isn't 64×64 or
   64×32 is refused with a message.

### P5-11: Resolution and refresh rate
1. **Settings → Game → Custom resolution**, set `1280x720`, start the game.
   **Expected:** the game is visibly softer; touches and the pointer still land where you touch.
2. On a 90 or 120 Hz screen, with **Highest refresh rate** on, turn on FPS.
   **Expected:** the frame rate can go above 60 if the renderer allows.

### P5-12: TouchController mod (optional)
1. Install the TouchController mod for the instance's loader from Browse. Turn on
   **TouchController mod support** in the instance's settings. Start the game.
   **Expected:** the mod's own touch controls appear and respond; the mod's vibration works.

Reply with pass or fail for each P5 test. Launch rows in the matrix stay **Not verified** until you
report them.

## Phase 6 manual test steps

**Status: Deferred — no device.**

**Installing:** the repository has no signing secrets, so every build up to Phase 6 was signed with a
different throw-away key. Android refuses to install such a build over another one ("App not
installed" or "package conflicts"). Uninstall the old app first; this deletes its instances and
downloaded files. Or add the signing secrets (`docs/BUILD.md`, steps 1–2) first. From the Phase 7
build on, branch builds share one key and install over each other (D-075).

Use the `apk-arm64-v8a` APK from the Phase 7 Build run; it contains everything below. Most steps
use a Fabric instance with a few mods (for example the one from P4-1).

### P6-1: Pre-launch checker
1. In the instance's settings set memory to more than the device has (for example 12 GB on an
   8 GB phone), then press **Play**.
   **Expected:** before anything downloads, a **Before you play** dialog lists the memory
   problem first with a **Use <n> MB** button. Pressing it fixes the setting; **Play anyway**
   starts the game without the fix.
2. Copy a Forge mod jar into the Fabric instance's `mods/` (Content → Add from file), press **Play**.
   **Expected:** the dialog names the mod as made for another loader, with **Disable 1 mod**.
   After pressing it the mod shows as disabled on the Content tab.
3. Turn on battery saver, press **Play**.
   **Expected:** a warning with **Open battery saver**, which opens Android's battery saver settings.

### P6-2: Device auto-tuning
1. Clear the app's data (or install fresh), open the app.
   **Expected:** **Settings → Game** shows memory and resolution already set for this device
   (not 2048 MB / 100 % on a high-end phone).
2. **Settings → Tune for this device**.
   **Expected:** a dialog shows the device tier, the memory and resolution it suggests and why.
   **Apply** sets them.

### P6-3: Performance overlay
1. **Settings → Controls → Settings → Overlay → Performance overlay** on. Start a game.
   **Expected:** a panel in the top right shows FPS with average and minimum, a moving chart,
   frame time, memory, battery level and temperature, and the thermal status. It updates every
   second and doesn't block touches beneath it.

### P6-4: Crash causes and fixes
1. In a Fabric instance, add a mod that needs another mod (for example Sodium Extra without
   Sodium) and play.
   **Expected:** the game stops; the crash screen shows **Likely cause** with a missing-mod card
   for sodium and **Find sodium**, which opens Browse for that instance searching "sodium".
2. Set memory to 512 MB in a modded instance and play until it crashes.
   **Expected:** the crash screen names out of memory with **Use <n> MB**; pressing it changes
   the setting, opens the instance and starts the game again.

### P6-5: Backups
1. Instance menu (⋮) → **Backups** → **Back up now** with a note.
   **Expected:** a task runs with a progress bar; the backup is listed with date, size and note.
2. Delete a world, then **Restore** the backup → **Replace this instance**.
   **Expected:** the world is back; files added after the backup are gone.
3. **Restore** again → **Restore as a new instance**, name it.
   **Expected:** a second instance appears with the same mods and worlds.
4. **Share** a backup to Files, then on another device (or after deleting the instance)
   **Backups → Import a backup file…**.
   **Expected:** the instance is restored as a new instance.

### P6-6: Update checker
1. Install an old version of a mod from its project page (pick an older version), open the
   instance's Content tab.
   **Expected:** after a moment **Check for updates** reads "1 updates available" and the mod's
   row has an update button.
2. Press **Check for updates**.
   **Expected:** the dialog lists the mod with "old → new" version and Modrinth; **Update all**
   with **Back up first** on runs a task, a backup appears in Backups, and the new version replaces
   the old jar. A disabled mod stays disabled after updating.

### P6-7: Home-screen shortcuts
1. Instance menu → **Add to home screen**, accept the home screen's prompt.
   **Expected:** an icon with the instance's picture or letter appears. Tapping it with the app
   closed opens the instance page and starts the game with the selected account.
2. Long-press the app icon.
   **Expected:** the most recently played instances are listed; each starts that instance.
3. Delete the instance, tap its pinned shortcut.
   **Expected:** the shortcut is greyed out with "This instance no longer exists."

### P6-8: Clean up game files
1. Install a version, start it once, delete its instance and the version folder, then
   **Settings → Storage → Clean up game files → Clean up**.
   **Expected:** a task reports how many files and how much space it removed. Every remaining
   instance still starts without re-downloading assets.

Reply with pass or fail for each P6 test. Launch rows in the matrix stay **Not verified** until you
report them.

## Phase 7 manual test steps

**Status: Deferred — no device.**

Phase 7 is hardening: no new screens. These steps check the changes that only show on a device.

### P7-1: Updating the app keeps your data
1. Uninstall any earlier build. Install the `apk-arm64-v8a` APK from the Phase 7 Build run, create an
   offline account and an instance, and start it once.
2. Install the APK from any later Build run of the same branch over it.
   **Expected:** Android installs it as an update (no "App not installed"); the account, instance
   and downloaded files are still there.

### P7-2: Release build starts the game (R8)
1. With the Phase 7 APK (a shrunk release build), start vanilla 1.20.1 and a Fabric instance.
   **Expected:** both reach the title screen. A crash before the game window appears, with
   `ClassNotFoundException` or `NoSuchMethodError` for a launcher class in the log, would mean the
   shrinker removed something; report the log.

### P7-3: Shortcut from another app is checked
1. Only if you use adb: `adb shell am start -a dev.verdant.launcher.action.LAUNCH_INSTANCE
   --es dev.verdant.launcher.extra.INSTANCE_ID ../x`
   **Expected:** the launcher opens normally and starts nothing.

Reply with pass or fail for each P7 test. Launch rows in the matrix stay **Not verified** until you
report them.

## "Minecraft home" (Hub) — what is tested automatically, and phone test steps

**Automated (every push):**

| What | How |
|---|---|
| Skin/cape editing, model mapping, skin library, PNG import/normalize | `studio-kit` unit tests |
| Mojang lookup, MineSkin client, Minecraft services cape calls | `core` unit tests against a mock server |
| Pack format from the jar (every era), pack project, export, `options.txt` enabling | `ResourcePacksTest` |
| World details, seed, play time, map from 1.18+/1.13–1.17/pre-1.13 chunks, backup/restore, seed world, server ping (modern and legacy), news parsing | `HomeTest` |
| Phone defaults kept when `options.txt` exists before the first start | `OptionsTest` (engine) |
| Play stats sums, widget picks (last played, favourites, skin of the day) | `StatsTest`, `HomeWidgetsTest` |
| Studio on the emulator: skin/cape apply to an offline account, skin library, a seed world read back, backed up and restored, widgets redrawn; Mojang lookup, MineSkin gallery and Mojang news feeds as reported (not failing) checks | Launch test, **P6 checks (studio)** |
| A resource pack built from the version's jar, installed, turned on: the game's log must list it | Launch test, **Resource pack** rows |
| A world made from a saved seed, game started straight into it: the game's log must show it preparing that world | Launch test, **Seed world** rows |

**Not testable on the emulator, to check on a phone:**

1. **Skin Studio**: draw on the 3D model with a finger; pinch-zoom and rotate feel; apply a skin to a
   Microsoft account (needs a real account) and see it in game.
2. **Cape Studio**: with a Microsoft account that owns capes, **Apply** lists them; pick one and
   check it in game; **Hide** removes it.
3. **Skin & Cape Search**: look up a player, **Use this skin** → opens in Skin Studio.
4. **Resource Pack Creator**: **Test in game** opens the game with the pack; a changed texture shows
   in the world.
5. **Worlds**: **Play this world** on a 1.20+ instance opens the world directly; **Map** shows the
   explored area; **Export** shares a .zip that another launcher can import.
6. **Servers**: add a public server; it shows players and ping; tapping it joins the server.
7. **Screenshots**: take one in game (F2 or the screenshot key), it appears; **Set as launcher
   background** changes the background.
8. **Widgets**: add all three from **Hub → Widgets**; **Continue playing** starts the last instance;
   **Skin of the day** opens Skin Studio. Turn Widgets off in Settings → Features: the widgets
   say so.
9. **News**: **Create instance** on a patch note opens the new-instance sheet on that version.
