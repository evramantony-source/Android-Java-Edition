# Test report

**Rule:** a launch is marked ✅ only after it has been run on a real device and the result was
reported back. CI can show that the APK builds and the unit tests pass. It can't show that Minecraft
launches. Until a row has a device result it reads **Not verified**.

Legend: ✅ verified working · ❌ verified failing · ⚠️ works with issues (see notes) · — not applicable · **Not verified**

## Automated (CI)

| Check | Phase 1 |
|---|---|
| `./gradlew lint test assembleRelease` | Passed locally. GitHub Actions result: see the Build workflow run for the commit |
| Unit tests: offline UUID/name rules, Maven paths, library rules and replacements, official-only URLs, download retry/fallback/SHA-1 verification, version ordering, argument splitting | 22 tests, all passing |
| APK contains every native library and engine asset upstream ships (39 `.so` for arm64, 4 JREs, LWJGL 3.3.3/3.4.1, components with SHA-1 manifests) | Checked by listing the APK |

## Launch matrix (device)

Fill in device, SoC/GPU and Android version for each run. Phase 1 can only launch **vanilla** from
the debug screen. Loader rows become testable in Phase 4.

| # | Minecraft | Java (auto) | Loader / content | MobileGlues | Krypton Wrapper | GL4ES | Kopper Zink | VirGL | Freedreno | Panfrost |
|---|---|---|---|---|---|---|---|---|---|---|
| M1 | 1.21.x (latest 1.21) | 21 | vanilla | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified (Adreno only) | Not verified (Mali only) |
| M2 | 1.20.1 | 17 | vanilla | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified |
| M3 | 1.16.5 | 8 | vanilla | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified |
| M4 | 1.12.2 | 8 | vanilla | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified | Not verified |
| M5 | latest release | 21+ | vanilla | Not verified | Not verified | — (max 1.21.4) | Not verified | Not verified | Not verified | — (max 1.21.4) |
| L1 | 1.21.x | 21 | Fabric + Sodium | Phase 4 | | | | | | |
| L2 | 1.20.1 | 17 | Forge, 50+ mods | Phase 4 | | | | | | |
| L3 | 1.21.x | 21 | NeoForge | Phase 4 | | | | | | |
| L4 | 1.21.x | 21 | Fabric + Iris + a shader pack | Phase 4 | | | | | | |

Device results:

| Date | Device | SoC / GPU | Android | APK (name) | Tests run | Result |
|---|---|---|---|---|---|---|
| | | | | | | |

---

## Phase 1 manual test steps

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
   "Minecraft 1.21.x" in the bottom-left corner. It must not show "Demo".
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
   **Expected:** the game closes and you return to the launcher. You may need to reopen the app from Recents.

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

## What to send back

For each test: **pass/fail**, phone model, Android version, the renderer used, and on failure:
- a screenshot, and
- the log files from `Android/data/dev.verdant.launcher/files/instances/debug-<version>/logs/`
  (`launcher_latest.log` and `latest.log`). On Android 11+ the easiest way to get them is the
  **Share log** button on the debug screen. Over USB:
  `adb pull /sdcard/Android/data/dev.verdant.launcher/files/instances/ ./verdant-logs`.

Results are recorded in the tables above. A launch stays **Not verified** until you report it.
