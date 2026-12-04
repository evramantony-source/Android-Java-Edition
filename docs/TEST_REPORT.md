# Test report

**Rule:** a launch is marked ✅ only after it has been run on a real device and the result was
reported back. CI can show that the APK builds and the unit tests pass. It can't show that Minecraft
launches. Until a row has a device result it reads **Not verified**.

Legend: ✅ verified working · ❌ verified failing · ⚠️ works with issues (see notes) · — not applicable · **Not verified**

## Automated (CI)

| Check | Phase 1 | Phase 2 | Phase 3 |
|---|---|---|---|
| `./gradlew lint test assembleRelease` | Passed locally and on GitHub Actions (run 47381694548) | Passed locally and on GitHub Actions (run 47386546001) | See the Phase 3 report; the Build workflow run for the commit is the record |
| Unit tests: offline UUID/name rules, Maven paths, library rules and replacements, official-only URLs, download retry/fallback/SHA-1 verification, version ordering, argument splitting | 22 tests, all passing | Still passing | Still passing |
| Unit tests: Microsoft device-code flow (pending, slow_down, XBL→XSTS→Minecraft chain, XErr messages, game not owned, client ID not approved, expired refresh token, no client ID), authlib-injector (ALI header, character choice and binding, wrong password, validate), nide8auth IDs, instances (create, unique ids, fixed id, rename, pin order, duplicate, delete, play time, isolation, corrupt JSON), settings (defaults, persistence, corrupt data), PNG skin size, offline skin server (signed textures verify with the served key, slim/classic metadata, name lookup, unknown players) | — | 54 tests, all passing |
| Unit tests: NBT reader (level.dat, servers.dat, gzip), instance files (enable/disable, import naming, worlds, servers, logs), task queue (progress, failure, cancel before start), library sort and grouping, launcher log (writing, retention), cape sizes | — | — | All passing |
| APK contains every native library and engine asset upstream ships (39 `.so` for arm64, 4 JREs, LWJGL 3.3.3/3.4.1, components with SHA-1 manifests) | Checked by listing the APK | Unchanged | Unchanged |

## Launch matrix (device)

Fill in device, SoC/GPU and Android version for each run. From Phase 3 on, launch vanilla rows from
an instance's **Play** button. The debug screen is still under Settings → Diagnostics. Loader rows
become testable in Phase 4.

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

---

## Phase 3 manual test steps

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

## What to send back

For each test: **pass/fail**, phone model, Android version, the renderer used, and on failure:
- a screenshot, and
- the log files from `Android/data/dev.verdant.launcher/files/instances/debug-<version>/logs/`
  (`launcher_latest.log` and `latest.log`). On Android 11+ the easiest way to get them is the
  **Share log** button on the debug screen. Over USB:
  `adb pull /sdcard/Android/data/dev.verdant.launcher/files/instances/ ./verdant-logs`.

Results are recorded in the tables above. A launch stays **Not verified** until you report it.
