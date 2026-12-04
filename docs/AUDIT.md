# Phase 0 — Audit

Date: 2026-12-04. What I studied, what I found, and what it means for this project.

## 1. Sources studied

| Project | Revision studied | License | How |
|---|---|---|---|
| Zalith Launcher 2 (`ZalithLauncher/ZalithLauncher2`) | `8a199613428f31df36acbe15b9b0474a46f38c55` (2026-12-04, launcher 2.9 / code 200050) | GPL-3.0 + §7 additional terms | Full source clone, read build scripts, native tree, launch pipeline, settings, screens |
| PojavLauncher (`PojavLauncherTeam/PojavLauncher`, branch `v3_openjdk`) | from knowledge of the upstream tree; Zalith's JNI is a direct descendant (`pojavexec`, `egl_bridge.c`, `input_bridge_v3.c`, `jre_launcher.c`) | LGPL-3.0 | Compared through Zalith's derived files |
| Modrinth App (desktop, Tauri + Vue) | current public design | GPL-3.0 (we take layout/UX ideas only, no code or assets) | UI/UX reference only |

The GitHub releases API for Zalith was not reachable from this session (repository scope). Release-note items are taken from the source tree itself: every feature listed in the matrix exists in code at the pinned commit.

## 2. Zalith Launcher 2 — structure

Gradle modules at the pinned commit:

| Module | Role | Reused? |
|---|---|---|
| `:ZalithLauncher` | App: UI (Compose + M3), launch pipeline, JNI (`src/main/jni`), prebuilt natives (`src/main/jniLibs`), JREs and LWJGL in `assets/` | Engine parts only |
| `:LWJGL`, `:LWJGL:patches`, `:LWJGL:lwjgl-3.3.3`, `:LWJGL:lwjgl-3.4.1` | Android-patched LWJGL (GLFW emulation through `CallbackBridge`); merged jars are **already prebuilt** in `assets/app_runtime/lwjgl/<ver>/` | Yes (prebuilt jars) |
| `:Terracotta` | LAN tunnelling (EasyTier-based Terracotta core, prebuilt `.so`) | Yes (Phase 5) |
| `:InputMap` | Gamepad/keyboard mapping data | Possibly (Phase 5) |
| `:LayerController` | Control-layout data model and renderer | Reference only; our editor is Compose-native |
| `:ColorPicker`, `:CardGrid`, `:Guide`, `:PetLib` | UI widgets, onboarding, a desktop pet | No |

### 2.1 Launch engine anatomy (what "the engine" really is)

| Layer | Files at pinned commit | Notes |
|---|---|---|
| JNI core `libpojavexec.so` | `jni/egl_bridge.c`, `ctxbridges/*`, `input_bridge_v3.c`, `jre_launcher.c`, `java_exec_hooks.c`, `lwjgl_dlopen_hook.c`, `glfw/*`, `environ/*`, `logger/*`, `stdio_is.c` | Creates the EGL/OSMesa context on the Android `Surface`, emulates GLFW for LWJGL, loads `libjvm.so` and calls `JLI_Launch` in-process |
| `libexithook.so` | `exit_hook.c`, `sdl_hook.c` | Uses ByteHook (prefab) to catch `exit()` from the JVM |
| `libdriver_helper.so`, `liblinkerhook.so` | `driver_helper/*`, `linkerhook/*` | Linker-namespace bypass so custom Vulkan drivers (Turnip) and GL wrappers load |
| AWT / sound | `awt_bridge.c`, `awt_xawt/`, `jsound/` | Caciocavallo AWT (installers with Swing UI) and javax.sound |
| Prebuilt renderers | `jniLibs/<abi>/libgl4es_114.so`, `libOSMesa_*.so`, `libEGL_angle.so`/`libGLESv2_angle.so`, `libvulkan_freedreno.so`, plus AARs in `libs/`: `NG-GL4ES`, `MobileGlues`, `kopper-zink`, `SimpleFPEWrapper`, `openal-soft`, `SDL`, `spirv-cross-natives`, `lwjgl-*-natives` | Not reproducible from scratch in a reasonable time |
| Java runtimes | `assets/runtimes/jre-{8,17,21,25}/{bin-<arch>,universal}.tar.xz` | Android-built OpenJDK (21.0.13.1 for 21) |
| JVM-side helpers | `assets/components/{launcher,auth_libs,caciocavallo,caciocavallo17}` | Forge installer wrapper, authlib-injector, nide8auth, Cacio |
| Kotlin/Java glue | `bridge/ZLBridge.java`, `bridge/LoggerBridge.java`, `bridge/ZLNativeInvoker.kt`, `game/launch/*` (≈3.2k lines), `game/renderer/*`, `game/multirt/*`, `components/*`, `game/input/*` | JNI symbol names are bound to these package/class names (`Java_com_movtery_zalithlauncher_bridge_ZLBridge_*`, `org.lwjgl.glfw.CallbackBridge`) |

Renderers registered in code: GL4ES (`opengles2`), NG-GL4ES / Krypton Wrapper (`opengles3`), MobileGlues (`opengles3_mobileglues`), Kopper Zink (`opengles3_desktopgl_zink_kopper`), VirGL (`gallium_virgl`), Freedreno (`gallium_freedreno`, Adreno), Panfrost (`gallium_panfrost`, Mali); plus external renderer plugins (APK plugins v1/v2) and Vulkan driver plugins.

Native build: `ndkBuild` with `Android.mk`, **NDK 25.2.9519653**, prefab enabled for ByteHook, `useLegacyPackaging = true` (native libs must be extracted to disk because the JVM `dlopen`s them by path).

### 2.2 Coupling found

The Kotlin launch pipeline reaches into Zalith's settings (MMKV singletons `GameSettings`, `RendererSettings`, `ControlSettings`), `PathManager`, `GlobalContext`, the version model, account model, and two UI calls (dialogs). 17 imports from `game.version`, 12 from `game.account`, 10 from `game.renderer`. It cannot be lifted unchanged; it needs thin shims (see ENGINE_DECISION.md).

### 2.3 Build-system facts that affect CI

* AGP 9.3, Kotlin 2.4.21, KSP, Hilt 2.60, compileSdk 37.2, minSdk 26, targetSdk 34.
* Zalith uses JitPack for `BuildKeys`, `noteweaver` — we will not need those.
* Zalith also fetches private legal documents in a Gradle task and uses StringFog — not reused.
* Total engine payload for arm64 only: ≈78 MB jniLibs + ≈150 MB JREs (arm64 + universal parts) + 22 MB LWJGL. A universal APK (all ABIs) is ~400 MB. arm64-only APK is the realistic target; a "universal" APK is built too, as requested.

## 3. Modrinth App — UX reference notes

* Persistent left sidebar: Home, Library, Browse/Discover, (Skins), then Settings at the bottom; running-instance indicator and download progress in the top bar.
* Home: "Jump back in" (recent instances/worlds/servers), then featured content rows.
* Library: grid of instance cards (icon, name, loader + version), group by, sort, search; "+" to create.
* Instance page: header with icon, name, loader/version, play time, big Play/Stop; tabs Content / Worlds / Logs; settings as a modal with sections General, Installation, Java and memory, Window, Hooks.
* Browse: project-type tabs (Modpacks, Mods, Resource packs, Data packs, Shaders); left filter panel (categories, loaders, game versions, environment, open-source); result cards with downloads/follows; project page with description, gallery, versions, dependencies, and an install button that asks which instance.
* Visual: very dark greys (#16181C-ish), brand green accent, rounded 16 px cards, pill buttons.

We copy layout and interaction only. Branding, icons, logo and colours are our own (dark, green accent "inspired by", not equal to, Modrinth's).

## 4. Risks

| Risk | Impact | Mitigation |
|---|---|---|
| Engine glue is coupled to Zalith app code | Porting bugs could break launches | Port the glue nearly verbatim, keep package names, isolate behind shims, compare behaviour with Zalith on the same device |
| APK size (~250 MB arm64) | Slow CI artifact upload, slow install | arm64 split is the primary artifact; JREs stay compressed `.tar.xz` assets |
| NDK 25 + AGP 9 on GitHub runners | Build failures | Install exact NDK via `sdkmanager` in CI; build locally first in this session |
| GPL-3.0 §7 terms of Zalith | Name restrictions, "unofficial" notice | Our app has its own name, never "Zalith"/"ZL"; About screen states it contains engine code from Zalith Launcher 2 and is not an official build; notices preserved |
| Repository is currently **public** | GPL code is fine to publish, but you asked for a private repo | Flagged to you; changing visibility is your decision (Settings → General → Danger zone) |
| I cannot run the APK on a device | Launch success unverifiable by me | Manual test steps in TEST_REPORT.md; nothing marked passed without your results |
