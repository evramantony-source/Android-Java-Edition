# Feature matrix — Zalith Launcher 2 parity + enhancements

Zalith references are paths under `ZalithLauncher/src/main/java/com/movtery/zalithlauncher/` at commit `8a19961`.
Status: `Planned (Pn)` → `Implemented` (code in the build; launch-related items are **not verified**) → `Verified` (only after you confirm on device). Test method: **U** unit test in CI, **I** instrumented/CI build check, **M** manual on device (steps in TEST_REPORT.md).

## A. Launch engine
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| In-process JVM launch (JLI) with exit hook | `game/launch/Launcher.kt`, `jni/jre_launcher.c`, `jni/exit_hook.c` | engine | Implemented (P1) | M |
| Bundled Java 8 / 17 / 21 / 25 runtimes, unpack on first run | `components/`, `assets/runtimes` | engine | Implemented (P1) | M |
| LWJGL 3.3.3 and 3.4.1 selected by game version | `game/launch/Launcher.kt#initLwjglComponent` | engine | Implemented (P1) | M |
| Renderer: GL4ES | `game/renderer/renderers/GL4ESRenderer.kt` | engine | Implemented (P1) | M |
| Renderer: NG-GL4ES / Krypton Wrapper | `NGGL4ESRenderer.kt` | engine | Implemented (P1) | M |
| Renderer: MobileGlues | `MobileGluesRenderer.kt` | engine | Implemented (P1) | M |
| Renderer: Kopper Zink (Vulkan) | `KopperZinkRenderer.kt` | engine | Implemented (P1) | M |
| Renderer: VirGL | `VirGLRenderer.kt` | engine | Implemented (P1) | M |
| Renderer: Freedreno (Adreno) / Panfrost (Mali) | `FreedrenoRenderer.kt`, `PanfrostRenderer.kt` | engine | Implemented (P1) | M |
| Renderer config (per-renderer options DSL) | `game/renderer/config/*` | engine/settings | Partly (P3): global renderer options, D-030. Per-renderer option pages come with plugins in P5 | U+M |
| SimpleFPEWrapper layer, relaxed context | `RendererSettings.sfpew*` | engine | Implemented (P3): automatic, on or off | M |
| Renderer / driver / native-lib / FFmpeg APK plugins | `game/plugin/**` | engine | Waiting for your approval (D-060) | M |
| Vulkan driver selection (Turnip etc.), prefer system driver for Zink | `RendererSettings.vulkanDriver`, `zinkPreferSystemDriver` | engine | Zink system driver implemented (P3). Driver selection comes with driver plugins (P5) | M |
| Graphics API choice (OpenGL / Vulkan for Vulkan-capable MC) | `RendererSettings.graphicsApi` | engine | Implemented (P2 engine, P3 global and per-instance setting) | M |
| Vulkan capability checker | `utils/device/VulkanCapabilities.kt`, `jni/vulkan_checker.c` | engine | Implemented (P1) | M |
| Caciocavallo AWT (Forge/OptiFine installer GUIs, mod AWT windows) | `jni/awt_bridge.c`, `components/caciocavallo*` | engine | Implemented in the engine (P1): Caciocavallo is on every game's classpath, so mods can open AWT windows. Loader installers run headless instead of showing their GUI (D-032) | M |
| javax.sound via OpenAL | `jni/jsound` | engine | Implemented (P1) | M |
| Narrator (flite TTS) | `bridge/FliteTts.kt` | engine | Implemented (P5), D-057 | M |
| Run arbitrary JAR (installers) | `ui/activities/runJar`, `JvmLauncher.kt` | engine | Headless only (P4): loader installers run in the `:jvm` process. Running any JAR with a window is not in v1.0 (D-064) | M |
| DNS config for JVM, big-core affinity, sustained performance mode | `Launcher.kt#ensureDNSConfig`, `jni/bigcoreaffinity.c`, `sustainedPerformance` | engine | Implemented (P1: DNS, affinity; P3: sustained mode) | M |
| Max refresh-rate request | `requestMaxRefreshRate` | app | Implemented (P5), D-063 | M |
| lwjgl3ify support (Java 21 for 1.7.10 GTNH) | `game/support/lwjgl3ify` | engine | Partial: the data folder lwjgl3ify needs is set. Upstream's patching of the version from the mod's own manifest is not in v1.0 (D-064) | M |
| Arch mismatch screen | `ArchMismatchScreen.kt` | app | Implemented (P3) as a banner, D-027 | M |

## B. Versions & instances
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Mojang version manifest v2: release / snapshot / old_beta / old_alpha | `game/versioninfo/*` | core | Implemented (P1/P2) | U |
| Version aliases, unlisted versions (April-fools etc.) | `assets/game/version-alias.csv`, `unlist_versions.json` | core | Implemented (P2) | U |
| Install version (client jar, libraries, natives, assets) with SHA-1 | `game/download/game/*` | core | Implemented (P1) | U+M |
| Version isolation (per-instance game dir) global + per instance | `GameSettings.versionIsolation`, `VersionConfig.isolationType` | core | Implemented (P2) | U |
| Skip game integrity check | `skipGameIntegrityCheck` | core | Implemented (P2) | U |
| Multiple game directories (paths) | `game/path/GamePathManager.kt` | core | Implemented (P2 core, P3 picker; app folders only, D-015) | M |
| Per-instance: Java runtime, JVM args, game args, renderer, driver, graphics API, control layout, custom path, custom info, summary, auto-join server IP, RAM, touch vibration | `VersionConfig.kt` | core/instances | Implemented (P3 editor: Java, RAM, JVM and game args, renderer, graphics API, resolution, auto-join server, custom info, isolation, integrity check, Minecraft version). Control layout and touch vibration come in P5, the driver with plugins in P5 | U |
| Pin instance, rename, copy, delete, open folder | `VersionsManageScreen.kt` | instances | Implemented (P3), plus icon, group and repair | M |
| Version custom info string (`[zl_version]`-style placeholder) | `versionCustomInfo` | core | Implemented (P2) | U |
| Game asset cleaner (unused assets/libraries) | `game/version/installed/cleanup` | core | Implemented (P6): **Settings → Clean up game files** removes unused assets; libraries are kept, as upstream does (D-073) | U |
| Export instance (zip / mrpack / CurseForge / MultiMC) | `ui/screens/content/versions/export` | instances | Implemented: zip and .mrpack (P4), CurseForge and MultiMC/Prism (P5) | U+M |

## C. Loaders
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Fabric + Fabric API | `game/addons/modloader/fabriclike/fabric` | core | Implemented (P4). Fabric API offered on create (D-044) | U+M |
| Legacy Fabric | `fabriclike/legacyfabric` | core | Implemented (P4) | M |
| Quilt + QSL | `fabriclike/quilt` | core | Implemented (P4). Quilt instances take Fabric API and Fabric mods (D-044) | M |
| Forge (incl. legacy installers) | `forgelike/forge`, `components/launcher/forge_installer.jar` | core | Implemented (P4): installer processors in the `:jvm` process (D-032), old Maven host rewritten (D-035) | U+M |
| NeoForge | `forgelike/neoforge` | core | Implemented (P4) | U+M |
| OptiFine (standalone or as Forge mod) | `modloader/optifine` | core | Implemented (P4): standalone through OptiFine's patcher, or as a mod with **Add OptiFine** (D-042, D-043) | U+M |
| Cleanroom (Forge 1.12.2 fork) | *not in Zalith — enhancement* | core | Not in v1.0 (D-048) | — |
| Mirror: BMCLAPI for loaders/assets | `game/addons/mirror` | core | Implemented (P1 assets/libraries, P4 loader metadata and OptiFine), opt-in (D-010) | U |

## D. Content
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Modrinth search/download (mods, modpacks, RP, shaders, datapacks, worlds) | `game/download/addon/platform/modrinth` | feature-browse | Implemented (P4): search, sort, filters, project page, versions, gallery. Worlds are imported from files (P4-12) | U+M |
| CurseForge search/download (player's own API key) | `platform/curseforge` | feature-browse | Implemented: key in Settings → CurseForge (D-122), modpacks, mods, resource packs, shaders, data packs and worlds. Author-blocked files are downloaded by the player and imported (D-037, D-124) | U+M |
| MCIM mirror for CurseForge/Modrinth | `platform/mcim` | feature-browse | Implemented for Modrinth in the BMCLAPI modes (D-039). Not for CurseForge (D-122) | U |
| Dependency resolution (required deps auto-install) | `addon/utils` | core | Implemented (P4): required dependencies, already-installed and incompatible checks | U+M |
| Favourites | `addon/favorites` | feature-browse | Implemented (P4, D-047) | U+M |
| Search by project ID | `SearchIdScreen.kt` | feature-browse | Implemented (P4): **Open by ID or link** (D-047) | U+M |
| Modpack import: Modrinth `.mrpack`, CurseForge zip, MultiMC, MCBBS | `game/download/modpack/platform/*` | core | Implemented (P4), plus this launcher's own zip export (D-040, D-041, D-046) | U+M |
| Modpack export (`.mrpack`, full zip) | `VersionExportScreen.kt` | core | Implemented (P4) | M |
| Local file import (mods/RP/shaders), saves import with auto-extract | `filemanager`, `SavesManagerScreen.kt` | instances | Implemented (P3 files, P4 world zips) | U+M |
| Mod manager: enable/disable/delete, sort, metadata (fabric.mod.json, mods.toml) | `ModsManagerScreen.kt` | feature-instances | Implemented (P3 manage, P4 metadata and icons, D-045) | U+M |
| Resource pack / shader pack / datapack / world / screenshot managers | `*ManagerScreen.kt` | feature-instances | Implemented (P3 packs and worlds, P4 data packs per world and screenshots) | U+M |
| Server list (servers.dat via NBT) | `ServerListScreen.kt`, OpenNBT | feature-instances | Implemented (P3, read-only, own NBT reader) | U |
| File manager with text editor and trash | `FileManagerRootScreen.kt`, `FmEditorScreen.kt`, `FmTrashScreen.kt` | feature-instances | Implemented (P5), simpler than upstream (D-059) | U+M |

## E. Java
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Runtime manager (list, delete, import custom `.tar.xz`) | `game/multirt/RuntimesManager.kt`, `JavaManageScreen.kt` | engine/settings | Implemented (P2 engine API, P3 screen) | M |
| Auto-pick runtime by `javaVersion.majorVersion` | `autoPickJavaRuntime` | core | Implemented (P1) | U |
| Global + per-instance override | `GameSettings.javaRuntime`, `VersionConfig.javaRuntime` | core | Implemented (P2) | U |

## F. Accounts
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Offline account, `OfflinePlayer:<name>` UUID v3 | `game/account/AccountsManager.kt` | feature-accounts | Implemented (P2) | U |
| Offline local skin/cape via local Yggdrasil server | `account/offline/OfflineYggdrasilServer.kt` | feature-accounts | Implemented (P2 skin, P3 cape) | M |
| Microsoft device-code login, XBL/XSTS/Minecraft token, refresh | `account/microsoft/*` | feature-accounts | Implemented (P2) | M |
| authlib-injector / Yggdrasil third-party servers (add/remove servers) | `account/auth_server/*`, `auth_libs/authlib-injector.jar` | feature-accounts | Implemented (P2 core, P3 screens) | M |
| nide8auth | `auth_libs/nide8auth.jar` | feature-accounts | Implemented (P2 core, P3 screens) | M |
| Skin/cape download & wardrobe | `account/wardrobe/*` | feature-accounts | Implemented: offline skins and capes (P2, P3), Microsoft skin upload and cape choice (P5, D-058) | U+M |
| Encrypted account storage (SQLCipher) | Room + sqlcipher | core | Implemented (P2) as Keystore AES-GCM, see D-014 | U |

## G. Controls & input
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Virtual mouse: slide / click modes, sensitivity, size, hide | `ControlSettings.*mouse*`, `ui/control/mouse` | controls | Implemented (P5). Custom pointer images with per-shape hotspots are not ported: the pointer is drawn by the launcher | M |
| Touch block modes (left / right half), long-press delay | `mouseTouchBlockMode`, `mouseLongPressDelay` | controls | Implemented (P5) | M |
| Gestures: tap / long-press actions, two-finger scroll in menus | `gesture*` | controls | Implemented (P5) | M |
| Gyroscope aiming (sensitivity, sample rate, smoothing, invert) | `gyroscope*`, `ui/control/gyroscope` | controls | Implemented (P5), both landscape directions (D-054) | U+M |
| Physical mouse & keyboard, captured-mouse sensitivity | `physicalMouseMode`, `mouseCaptureSensitivity` | controls/app | Implemented (P5) | M |
| Gamepad: default mapping, dead zone, cursor/camera sensitivity | `ui/control/gamepad/*` | controls | Implemented (P5). Remapper UI and raw SDL mode not in v1.0 (D-051) | U+M |
| Layout editor: buttons, text boxes, joysticks, events, layers, visibility, snap, layout info | `ui/screens/main/control_editor/**` | feature-controls | Implemented (P5) on LayerController's editor canvas (D-053). Style editor not ported: existing styles can be assigned | M |
| Import / export / share / duplicate layouts; default layout; per-instance layout | `ControlManageScreen.kt`, `assets/default_layout.json` | feature-controls | Implemented (P5) | U+M |
| Hotbar touch zone (auto/custom size, double tap, long press) | `hotbarRule`, `hotbar*` | controls | Implemented (P5), D-052 | U+M |
| Controls opacity, touch vibration | `controlsOpacity`, `touchVibrate*` | controls | Implemented (P5) | M |
| TouchController mod support (proxy client) | `game/support/touch_controller`, `proxy-client-android` | controls/app | Implemented (P5) per instance, touch and vibration. The mod's own text-input channel is not used: the launcher keyboard works as usual (D-061) | M |

## H. In-game
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Text input (IME), send text, input magnifier | `ui/control/input/*`, `imeMagnifierAutoShow` | app/controls | Implemented (P5). Magnifier: D-062 | M |
| Clipboard both ways | `ZLNativeInvoker.querySystemClipboard/putClipboardData` | engine | Implemented (P1) | M |
| Open links / open folder from game | `ZLNativeInvoker.openLink`, `OpenFolder.kt` | engine/app | Implemented (P5), D-055 | M |
| Game menu ball overlay (position, opacity, hide) | `GameBall.kt`, `showMenuBall` | app | Implemented (P5) | M |
| Send keycode, replace controls in game, edit layout in game, force close | `SendKeycodeDialog.kt`, `ReplacementControlDialog.kt`, `ForceCloseDialog.kt` | app | Implemented (P5) | M |
| FPS number, memory display | `showFPS`, `fpsDisplayMode`, `showMemory` | app | Implemented (P5). The FPS chart comes with the Phase 6 performance overlay | M |
| Fullscreen game, resolution % or custom width/height | `gameFullScreen`, `resolution*` | engine/app | Implemented: fullscreen and resolution % (P1, P3). Custom width and height (P5) | M |
| Narrator (text to speech) | `bridge/FliteTts.kt` | engine | Implemented (P5), D-057 | M |
| Back button: close keyboard, close menu, open menu, else Esc | `GameScreen` back handling | app | Implemented (P5) | M |

## I. Diagnostics
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Live log box, text size, flush interval, auto-show | `LogBox.kt`, `showLogAutomatic`, `logTextSize`, `logBufferFlushInterval` | feature-diagnostics | Implemented: in-game log box (P1), live Logs tab on the instance page (P3). In-game log options in P5 | M |
| Log parser (colour levels) | `ui/screens/game/elements/log_parser` | feature-diagnostics | Implemented (P3): errors, stack traces and warnings are coloured | U |
| Crash screen with cause analysis | `ErrorScreen.kt`, `crashlogs/*` | feature-diagnostics | Crash screen (P3): exit code, hint, log tail, Share and Play again. Cause analysis with one-tap fixes (P6, D-068) | U+M |
| Share logs | `utils/file/shareFile` | feature-diagnostics | Implemented (P3) | M |
| Launcher log retention days | `launcherLogRetentionDays` | core | Implemented (P3), D-026 | U |
| Shader dump option | `dumpShaders` | engine | Implemented (P3) | M |

## J. Multiplayer
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Terracotta / EasyTier LAN tunnelling (host + guest, custom nodes) | `:Terracotta`, `terracotta/*`, `MultiplayerDialog.kt` | feature-multiplayer (engine-side native) | Waiting for your approval (D-060) | M (two devices) |

## K. Launcher settings
| Feature | Zalith reference | Module | Status | Test method |
|---|---|---|---|---|
| Theme: dark / light / follow system; colour themes + custom colour + palette style | `launcherColorTheme`, `launcherDarkMode`, `PaletteStyle` | feature-settings | Implemented (P3): dark, light or system theme, dynamic colour and six accents. No custom colour or palette style, D-028 | M |
| Background image / video, opacity, blur, video volume | `launcherBackground*`, `backgroundBlur*`, `videoBackgroundVolume` | feature-settings | Image, visibility and blur implemented (P3). No video, D-028 | M |
| Language (follow system + list) | `launcherLanguage` | feature-settings | Implemented (P3): follow system, English, Arabic (RTL) | M |
| Launcher fullscreen, animation speed, swap animation | `launcherFullScreen`, `launcherAnimateSpeedLevel` | feature-settings | Fullscreen implemented (P3). Animation speed follows Android's setting, D-028 | M |
| Festival effects | `launcherFestivalEffects` | — | Won't do (decorative, D-006) | — |
| Download source (official / BMCLAPI / auto) and addon platform source | `gameDownloadSource`, `addonPlatformSource` | core | Game download source implemented (P2, P3 screen). Addon platform source in P4 | U |
| Concurrent download count | `game/download/engine` | core | Implemented (P2, P3 screen) | U |
| Storage location (game directories) | `GamePathManager` | core | Implemented (P2, P3 screen and Open folder) | M |
| Sort preferences per manager | `*SortBy`, `*SortAscending` | feature-instances | Library sort, grouping and grid/list view are remembered (P5). Content lists are sorted by name, without a sort choice | M |
| Welcome / guide flow | `WelcomeScreen.kt`, `:Guide` | app | Implemented (P3, one screen), D-031 | M |
| Launcher self-update | `upgrade/*` | — | Replaced by GitHub Releases (D-007) | — |

## L. Enhancements (beyond Zalith)
| Feature | Module | Status | Test method |
|---|---|---|---|
| Pre-launch checker (storage, connection, memory, Java, renderer, mods for another loader, duplicate mods, battery saver) with plain-language fixes and **Play anyway** | core + app | Implemented (P6), D-066 | U+M |
| First-run device auto-tuning (GPU, CPU clock and RAM → memory and resolution; renderer stays automatic) and **Tune for this device** | core + feature-settings | Implemented (P6), D-067 | U+M |
| Performance overlay: FPS chart, average and minimum, frame time, RAM, battery level and temperature, thermal status | app | Implemented (P6), D-069. CPU/GPU temperatures need root, so not shown | U+M |
| Instance backup / restore (replace or as new), share, import on another device | core + feature-instances | Implemented (P6), D-070 | U+M |
| Crash-signature mapper with one-tap fixes | core + feature-diagnostics | Implemented (P6), D-068 | U+M |
| Mod, resource pack and shader pack update checker, per-file update and **Update all** with backup first | core + feature-instances | Implemented (P6), D-071. Whole-modpack updates not in v1.0 | U+M |
| Home-screen shortcuts: pinned per instance and recent instances in the long-press menu | ui + app | Implemented (P6), D-072 | M |
| Cleanroom loader | core | Not in v1.0 (D-048) | — |
