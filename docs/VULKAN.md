# Vulkan in Verdant Launcher

Minecraft 26.2 snapshots added a Vulkan renderer next to the OpenGL one, and Mojang plans to remove
OpenGL eventually. This page explains what Verdant does about it now, what depends on the phone, and
what will need an engine update later.

## How it works

The game draws through LWJGL, the library Minecraft uses for its window and graphics.
- **OpenGL** goes through one of the bundled renderers (MobileGlues, Krypton Wrapper, GL4ES, Zink,
  and the rest), which turn OpenGL into what the phone offers: OpenGL ES or Vulkan.
- **Vulkan** goes straight to the phone's Vulkan driver. The engine's LWJGL 3.4.1 (from Zalith
  Launcher 2, D-002) creates the Vulkan window surface with Android's own extension,
  `VK_KHR_android_surface`, on the game's screen. No renderer sits in between.
- **Which Vulkan driver** (D-111): the phone's own driver (`libvulkan.so`) first. The bundled
  Turnip is used only when the phone's driver finds no GPU or lacks something Minecraft needs, and
  only on Adreno. Before, upstream's loader gave Turnip to every Adreno phone, and on an Adreno 830
  (Galaxy S25 Ultra) Turnip found no GPU, so Minecraft fell back to OpenGL without saying so. The
  rule is `vulkanDriver` in `compat/overrides.json` and can be changed per GPU or phone
  (docs/MAINTENANCE.md, "Vulkan driver"). The launch log and the Graphics compatibility screen say
  "Vulkan active" or "Vulkan failed → OpenGL fallback (reason)".
- **Prefer Vulkan / Prefer OpenGL** are passed to the game as its launch argument
  `--graphicsBackend` (D-113), which sets the order it tries the two backends in; the other one
  stays the fallback. **Default** leaves it to the game's own option.

Verdant uses upstream Zalith's Vulkan path as it is, as you asked ("use theirs rather than a parallel
implementation", D-084). Verdant adds the parts around it:

| Part | Where |
|---|---|
| **Graphics API** setting: **Auto**, **Prefer Vulkan**, **Prefer OpenGL**; for all instances in Settings → Game, and per instance in the instance's Settings tab | `InstanceSettings.graphicsApi`, `GlobalGameSettings.graphicsApi` |
| The choice is written to the game's `options.txt` as `preferredGraphicsBackend:"vulkan"` or `"opengl"` before every launch | `engine/.../launch/Options.kt` |
| **Auto** picks Vulkan when the phone supports everything Minecraft's Vulkan renderer needs, otherwise OpenGL through the renderers | `engine/.../compat/GraphicsSupport.kt` |
| **Settings → Graphics compatibility** shows the OpenGL ES version, the Vulkan version, the driver, and a ✓ or ✗ for each requirement | `feature-settings/.../GraphicsCompatDialog.kt` |
| The requirements list (Vulkan version, extensions, features) lives in `compat/overrides.json` ("vulkan"), so it can change without an app update | `compat/overrides.json` |
| A `graphicsApi` rule in `compat/overrides.json` can force OpenGL or Vulkan for some versions when the instance is on Auto | docs/MAINTENANCE.md |
| NeoForge's early loading window is switched off when the game isn't on OpenGL, because it can't hand over to Vulkan (same as upstream) | `GameLauncher.disableFmlEarlyWindow` |
| A **Vulkan driver** choice (Settings, and per instance): the phone's own driver, bundled Turnip, or a driver plugin | `Plugins.driver` |

Versions without a Vulkan renderer ignore the `preferredGraphicsBackend` line and use OpenGL.

## What Minecraft's Vulkan renderer needs

From the current `compat/overrides.json`:
- **Vulkan 1.2** or newer
- extensions: `VK_KHR_swapchain`, `VK_KHR_dynamic_rendering`, `VK_KHR_push_descriptor`,
  `VK_KHR_synchronization2`, `VK_EXT_vertex_attribute_divisor`
- features: `dynamicRendering`, `multiDrawIndirect`, `drawIndirectFirstInstance`, `samplerAnisotropy`,
  `shaderDrawParameters`, `timelineSemaphore`, `hostQueryReset`, `synchronization2`,
  `vertexAttributeInstanceRateDivisor`

The checker reads these from the driver with upstream's `libvulkan_check.so`. If Mojang adds a
requirement, add its name to the list in `compat/overrides.json` (docs/MAINTENANCE.md, "vulkan").

## What works now

- Choosing the Graphics API, writing it to `options.txt`, and Auto's choice.
- The Graphics compatibility screen.
- In the **emulator**, the Vulkan rows of the launch tests check that **Prefer Vulkan** reaches the
  game's `options.txt` and that the game then tries its Vulkan renderer. The game can't run on Vulkan
  there: the emulator's Vulkan driver offers no `VK_KHR_dynamic_rendering`, `VK_KHR_push_descriptor`
  or `VK_EXT_vertex_attribute_divisor`, with SwiftShader or with the runner's own Mesa (lavapipe)
  behind it. So Minecraft's Vulkan renderer has **not been seen working anywhere yet**; the first
  phone test will be the first real check (TEST_REPORT, "First real-device checklist").

## What depends on the phone

- **The driver decides.** Many phones from 2020 on have Vulkan 1.1 or 1.3, but not all of them offer
  push descriptors or dynamic rendering. Older Mali drivers often miss push descriptors; Adreno 6xx
  and newer usually have both. The Graphics compatibility screen shows the answer for your phone.
- **Turnip** (bundled, for Adreno 6xx/7xx) sometimes supports more than Qualcomm's own driver, and
  the launcher switches to it by itself when the phone's driver misses a requirement. It doesn't
  support the newest Adreno GPUs (the 830 has no device under it); a `turnip-first` rule in
  `compat/overrides.json` can send particular GPUs to it first.
- **Driver bugs** (black screen, missing textures, a crash on start) are not caught by the check.
  Switch the instance to **Prefer OpenGL**; Auto keeps working for everything else.
- None of this has been tested on a real phone yet (TEST_REPORT, "What the emulator does not prove").

## What will need an engine update

These come with a new Zalith Launcher 2 release. The weekly **Engine update** workflow opens a pull
request with it (docs/MAINTENANCE.md):
- a **newer LWJGL** if Minecraft moves past 3.4.x and needs Vulkan bindings the bundled one lacks;
  until then, a `lwjgl` or `libraries` rule in `compat/overrides.json` can point a version at a
  bundled LWJGL or a replacement jar;
- fixes to the Android **window surface** or input when the game is on Vulkan;
- new **driver** builds (Turnip) and new renderers;
- the day Mojang **removes OpenGL**: OpenGL-only phones will need a translation layer from Vulkan to
  OpenGL ES, which doesn't exist upstream yet. Phones with good Vulkan drivers will keep working.
