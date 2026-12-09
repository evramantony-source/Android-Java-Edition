# Launch engine decision

## 1. Can a reliable engine be written from scratch?

**No — not to the "as reliable as Zalith Launcher 2" bar.** Honest assessment:

| Piece | From-scratch effort | Why it is hard |
|---|---|---|
| Android-built OpenJDK 8/17/21/25 (aarch64, bionic) | Months | Requires the patched OpenJDK-Android build tree, per-version patches for bionic, signal handling, `libawt` stubs; then months of crash triage |
| In-process JVM launcher (`JLI_Launch` from an app process, stdio redirection, exit hooking) | Weeks | `exit()` from the JVM kills the app process unless hooked (ByteHook); linker-namespace restrictions on Android 7+ |
| LWJGL 3 for Android (GLFW emulation, patched jars, natives for 3.3.3 and 3.4.1) | Months | LWJGL has no Android/bionic target; GLFW must be emulated through a JNI callback bridge |
| GL translation (desktop GL 2.1–4.x → GLES 2/3 or Vulkan): GL4ES, MobileGlues, Zink/Kopper, ANGLE, OSMesa, Freedreno/Panfrost | Years (these are separate multi-year projects) | Only reusable as prebuilt libraries anyway |
| EGL/Surface bridge, swap control, resolution scaling | Weeks | Many vendor-specific EGL quirks (Mali, Adreno, PowerVR) |
| Input bridge (GLFW key/mouse/scroll/char, cursor capture, AWT events) | Weeks | Needs to be bit-compatible with the patched LWJGL |

Writing the app layer from scratch is realistic; writing the engine from scratch would at best reproduce PojavLauncher's design years later, with none of its field testing. Policy step 2 applies.

## 2. Choice: reuse the Zalith Launcher 2 engine (preferred option)

Why Zalith over PojavLauncher / Fold Craft Launcher:

* Most actively maintained (commit on 2026-12-04), ships JRE 25 for current Minecraft, LWJGL 3.3.3 **and** 3.4.1, MobileGlues, Kopper Zink, NG-GL4ES, Freedreno/Panfrost.
* It is itself PojavLauncher-derived, so it carries Pojav's field-tested JNI.
* Already Kotlin + Compose + M3, so the glue code matches our stack.
* License GPL-3.0 — compatible with private use; our app therefore is GPL-3.0 as a whole.

## 3. What is taken, and how

**Pin:** git submodule `third_party/zalith` → `https://github.com/ZalithLauncher/ZalithLauncher2` at commit
`ea0a8a64cc2127be605c49117eeb33fbaaf9a49b`.

Only the `:engine` module and one dependency line in `:app` reference the submodule:

| Taken | How it is used | Modified? |
|---|---|---|
| `ZalithLauncher/src/main/jni/**` (pojavexec, exithook, driver_helper, linkerhook, awt, jsound, vulkan_check…) | `:engine` builds it with `ndkBuild` straight from the submodule path (NDK 25.2.9519653, same as upstream) | No |
| `ZalithLauncher/src/main/jniLibs/<abi>/*.so` | `:engine` `jniLibs.srcDir` | No |
| `ZalithLauncher/libs/*.aar` (NG-GL4ES, MobileGlues, kopper-zink, SimpleFPEWrapper, openal-soft, SDL, spirv-cross, LWJGL natives) | `:app` `fileTree` dependency. These AARs hold only `.so` files and assets, and an Android library module can't re-bundle local AARs | No |
| `assets/runtimes/**`, `assets/app_runtime/lwjgl/**`, `assets/components/**`, `assets/game/options.txt` | `:engine` copies them into a generated assets directory with the AGP variant API | No. As upstream does, `:app` writes `manifest.json` (SHA-1) and prunes other ABIs in the arm64 APK at build time |
| 36 JNI-bound or bridge classes (`bridge.*`, `game.input.*`, `game.sdl.*`, `org.lwjgl.glfw.*`, `org.libsdl.app.*`, `com.oracle.dalvik.VMLauncher`, `VulkanCapabilities`, …) | copied into `engine/src/main/java/` with their **original package names** (the JNI symbols depend on them) and original GPL headers | No |
| 7 of those copies | `ZLNativeInvoker`, `Logger`, `Contexts`, `ControlSettings`, `UrlManager`, `NativeThemeUtils`, `VulkanCapabilities` | Yes. They are reduced to what the engine needs and marked "Compatibility shim" or "Verdant:" |
| Launch pipeline, runtime manager, components installer, renderers, paths | ported to Kotlin under `engine/src/main/java/dev/verdant/engine/**`. JVM arguments, environment variables, library-path and dlopen order are kept line-for-line where possible | Yes. Inputs come from `LaunchRequest` instead of Zalith's settings singletons. Each file starts with "Port of Zalith Launcher 2 …" plus the original copyright |
| ByteHook (prefab) | Maven `com.bytedance:bytehook:1.0.10` | No |

**Not taken:** any UI (screens, theme, layouts, control editor, Guide, PetLib, ColorPicker, CardGrid), legal documents, StringFog, BuildKeys plugin, sponsor/upgrade code, logos, names.

Our `:engine` exposes only `dev.verdant.engine.api.LaunchEngine`:

```kotlin
interface LaunchEngine {
    suspend fun prepare(request: LaunchRequest, onStatus: (String) -> Unit = {}): PrepareResult
    fun launch(request: LaunchRequest, surface: Surface, width: Int, height: Int, callbacks: GameCallbacks)
    fun sendInput(event: InputEvent)
    fun resize(width: Int, height: Int)
    fun stop()
}
```

`ZalithEngine` implements it. It also has the surface hooks the game activity needs: `attachSurface`, `onSurfaceRecreated`, `onSurfaceDestroyed` and `isGrabbing`. Nothing outside `:engine` imports `com.movtery.*` or `org.lwjgl.*`.

## 4. License compliance

* `third_party/zalith/LICENSE` (GPL-3.0) stays in the submodule; the root `NOTICE.md` lists every reused component and its license (copied from Zalith's README table: LWJGL BSD-3, GL4ES/NG-GL4ES MIT, Mesa MIT, MobileGlues LGPL-2.1, ANGLE BSD-3, ByteHook MIT, SDL zlib, OpenJDK GPL-2.0+CE …).
* The About screen credits Zalith Launcher 2, PojavLauncher and each renderer/runtime, and states: *"Unofficial build. Contains the launch engine of Zalith Launcher 2 (GPL-3.0); not affiliated with or endorsed by the Zalith Launcher team."* (Zalith GPL §7 additional terms).
* The app name never contains "Zalith" or "ZL".
* The whole app is GPL-3.0 (root `LICENSE`).

## 5. How to update the engine

```bash
cd third_party/zalith
git fetch origin
git log --oneline <old-sha>..origin/main -- ZalithLauncher/src/main/jni ZalithLauncher/src/main/jniLibs \
    ZalithLauncher/libs ZalithLauncher/src/main/assets ZalithLauncher/src/main/java/com/movtery/zalithlauncher/{bridge,game/launch,game/renderer,game/multirt,components,game/input}
git checkout <new-sha>
cd ../..
# re-sync the glue copies and re-apply our shims:
scripts/engine-diff.sh <old-sha> <new-sha>   # shows upstream changes to every file we copied
scripts/engine-diff.sh <old-sha> <new-sha> --sync   # re-copies the vendored files we did not modify
# port each remaining change into engine/src/main/java/dev/verdant/engine, keep the "Port of" headers
./gradlew :engine:assembleRelease :app:assembleRelease
git add third_party/zalith engine && git commit -m "build(engine): bump Zalith engine to <new-sha>"
```

Then run the full launch matrix in TEST_REPORT.md before tagging a release. Update the pinned SHA in this file.

## 6. Decision status

Policy step 1 (assessment) and step 2 (reuse, preferred option) followed as written in the brief. The choice of Zalith over the alternatives is logged in DECISIONS.md (D-002). If you would prefer PojavLauncher (LGPL-3.0) for licensing reasons, tell me before Phase 2; the `LaunchEngine` interface keeps that swap contained to `:engine`.
