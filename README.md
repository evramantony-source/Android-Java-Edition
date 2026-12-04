# Verdant Launcher

An unofficial Minecraft: Java Edition launcher for Android (arm64). It uses the launch engine of
[Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2), pinned as a submodule, with
a Modrinth-style interface written in Kotlin and Jetpack Compose.

> **Status: Phase 1 (engine integration).** The app opens to a minimal debug screen that installs and
> launches vanilla with an offline account. Launches on real devices are tracked in
> [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md). Nothing is claimed to work until it is verified there.

| Document | What it covers |
|---|---|
| [`docs/BUILD.md`](docs/BUILD.md) | CI builds, signing secrets, downloading the APK, releases |
| [`docs/ENGINE_DECISION.md`](docs/ENGINE_DECISION.md) | why the engine is reused, what is taken, how to update it |
| [`docs/AUDIT.md`](docs/AUDIT.md) · [`docs/FEATURE_MATRIX.md`](docs/FEATURE_MATRIX.md) · [`docs/UI_SPEC.md`](docs/UI_SPEC.md) | research and plan |
| [`docs/DECISIONS.md`](docs/DECISIONS.md) | decision log |
| [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md) | launch matrix and manual test steps |

## Modules

```
:app                 Activities, DI, navigation (Phase 1: debug screen + game activity)
:core                models, paths, networking (timeouts, retry, fallback, SHA-1), vanilla installer
:engine              LaunchEngine API + Zalith Launcher 2 engine (natives, runtimes, renderers)
:ui                  theme and shared components
:feature-accounts, :feature-instances, :feature-browse, :feature-controls, :feature-settings, :feature-diagnostics
```

## License

GPL-3.0-or-later. See [`LICENSE`](LICENSE) and [`NOTICE.md`](NOTICE.md) for third-party components.
Minecraft is a trademark of Mojang Synergies AB. This project is not affiliated with Mojang, Microsoft,
the Zalith Launcher team or Modrinth.
