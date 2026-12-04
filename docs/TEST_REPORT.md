# Test report

**Rule:** a launch is marked ✅ only after it has been run on a real device and the result was
reported back. CI can show that the APK builds and the unit tests pass. It can't show that Minecraft
launches. Until a row has a device result it reads **Not verified**.

Legend: ✅ verified working · ❌ verified failing · ⚠️ works with issues (see notes) · — not applicable · **Not verified**

## Automated (CI)

| Check | Phase 1 | Phase 2 |
|---|---|---|
| `./gradlew lint test assembleRelease` | Passed locally and on GitHub Actions (run 47381694548) | See the Phase 2 report; the Build workflow run for the commit is the record |
| Unit tests: offline UUID/name rules, Maven paths, library rules and replacements, official-only URLs, download retry/fallback/SHA-1 verification, version ordering, argument splitting | 22 tests, all passing | Still passing |
| Unit tests: Microsoft device-code flow (pending, slow_down, XBL→XSTS→Minecraft chain, XErr messages, game not owned, client ID not approved, expired refresh token, no client ID), authlib-injector (ALI header, character choice and binding, wrong password, validate), nide8auth IDs, instances (create, unique ids, fixed id, rename, pin order, duplicate, delete, play time, isolation, corrupt JSON), settings (defaults, persistence, corrupt data), PNG skin size, offline skin server (signed textures verify with the served key, slim/classic metadata, name lookup, unknown players) | — | 54 tests, all passing |
| APK contains every native library and engine asset upstream ships (39 `.so` for arm64, 4 JREs, LWJGL 3.3.3/3.4.1, components with SHA-1 manifests) | Checked by listing the APK | Unchanged |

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

## What to send back

For each test: **pass/fail**, phone model, Android version, the renderer used, and on failure:
- a screenshot, and
- the log files from `Android/data/dev.verdant.launcher/files/instances/debug-<version>/logs/`
  (`launcher_latest.log` and `latest.log`). On Android 11+ the easiest way to get them is the
  **Share log** button on the debug screen. Over USB:
  `adb pull /sdcard/Android/data/dev.verdant.launcher/files/instances/ ./verdant-logs`.

Results are recorded in the tables above. A launch stays **Not verified** until you report it.
