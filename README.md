# Verdant Launcher

An unofficial Minecraft: Java Edition launcher for Android (arm64). It uses the launch engine of
[Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2), pinned as a submodule, with
a Modrinth-style interface written in Kotlin and Jetpack Compose.

> **Status: feature-complete for 1.0 (Phases 0–7), not yet verified on a device.** Every launch in
> [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md) is **Not verified** until it has been tested on a real
> phone. Nothing is claimed to work until it is verified there.

What it does: vanilla, Fabric, Quilt, Legacy Fabric, Forge, NeoForge and OptiFine instances; offline,
Microsoft and authlib-injector accounts; Modrinth and CurseForge browsing with dependency
resolution; modpack import and export; Zalith-compatible control layouts with an editor; gamepad,
mouse and gyroscope input. Beyond Zalith: a pre-launch checker, device auto-tuning, a performance
overlay, instance backups, a crash-cause mapper with one-tap fixes, an update checker with
**Update all**, and home-screen shortcuts. See [`CHANGELOG.md`](CHANGELOG.md) and
[`docs/FEATURE_MATRIX.md`](docs/FEATURE_MATRIX.md).

| Document | What it covers |
|---|---|
| [`docs/MAINTENANCE.md`](docs/MAINTENANCE.md) | **start here**: keeping the app working without a programmer (engine updates, tests, overrides, installing) |
| [`docs/VULKAN.md`](docs/VULKAN.md) | Vulkan support: what works, what depends on the phone |
| [`docs/BUILD.md`](docs/BUILD.md) | CI builds, signing secrets, downloading the APK, releases |
| [`docs/ENGINE_DECISION.md`](docs/ENGINE_DECISION.md) | why the engine is reused, what is taken, how to update it |
| [`docs/AUDIT.md`](docs/AUDIT.md) · [`docs/FEATURE_MATRIX.md`](docs/FEATURE_MATRIX.md) · [`docs/UI_SPEC.md`](docs/UI_SPEC.md) | research and plan |
| [`docs/DECISIONS.md`](docs/DECISIONS.md) | decision log |
| [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md) | launch matrix and manual test steps |

## Modules

```
:app                  activities, DI, navigation, game screen and overlays, launch coordinator
:core                 models, paths, networking (timeouts, retry, mirror fallback, SHA-1), installers,
                      content (Modrinth, CurseForge, modpacks, updates), backups, diagnostics
:engine               LaunchEngine API + Zalith Launcher 2 engine (natives, runtimes, renderers)
:controls, :inputmap  on-screen controls (Zalith's LayerController), touch, gamepad and gyroscope
:ui                   theme and shared components
:feature-accounts, :feature-instances, :feature-browse, :feature-controls, :feature-settings,
:feature-diagnostics  the screens
```

## License

GPL-3.0-or-later. See [`LICENSE`](LICENSE) and [`NOTICE.md`](NOTICE.md) for third-party components.
Minecraft is a trademark of Mojang Synergies AB. This project is not affiliated with Mojang, Microsoft,
the Zalith Launcher team or Modrinth.
