# Decision log

| ID | Date | Decision | Reason |
|---|---|---|---|
| D-001 | 2026-12-04 | Working app name **"Verdant Launcher"**, package `dev.verdant.launcher`, configurable in `gradle.properties` (`app_name`, `app_id`) | Brief left `[APP_NAME]` open; must not contain "Zalith"/"ZL" (Zalith GPL §7). Rename = one property change. |
| D-002 | 2026-12-04 | Engine = Zalith Launcher 2 engine, git submodule pinned at `8a19961`; glue classes vendored with original package names | See ENGINE_DECISION.md. Brief's preferred option. |
| D-003 | 2026-12-04 | Toolchain mirrors Zalith: AGP 9.x, Kotlin 2.4, compileSdk 37, minSdk 26, targetSdk 34, NDK 25.2.9519653 | Known-good with the engine's native build; targetSdk 34 kept so the app runs with the same platform behaviour the engine is field-tested with. |
| D-004 | 2026-12-04 | Repository is **public** (brief asked private) | Visibility not changed by me — it is your setting. GPL permits public source; secrets are never committed. |
| D-005 | 2026-12-04 | CI also runs on pushes to `claude/**` branches | The agent may only push to its working branch; CI must go green there before you merge to `main`. |
| D-006 | 2026-12-04 | Festival effects, sponsor screens, desktop pet, self-updater not ported | Decorative/self-promotional Zalith features; GitHub Releases replaces the self-updater (D-007). |
| D-007 | 2026-12-04 | Updates via `release.yml` GitHub Releases | Brief. |
| D-008 | 2026-12-04 | Settings storage: DataStore (global), Room (accounts, instances index); per-instance config as JSON in the instance folder | Brief allows Room/DataStore; instance JSON keeps instances portable for backup/share. |
| D-009 | 2026-12-04 | Release signing falls back to the debug key when the keystore secrets are absent, and the APK name gets `-unsigned-release` | Keeps CI green for forks/branches without secrets, while making it obvious the APK isn't release-signed. |
