# Changelog

## 1.0.0 (not yet released)

The first release. It is tagged once the release signing secrets are set (`docs/BUILD.md`), and
no launch has been verified on a device yet: see `docs/TEST_REPORT.md` for the launch matrix.

### Launching
- Zalith Launcher 2's launch engine, pinned and credited, with its bundled Java 8, 17, 21 and 25,
  renderers (MobileGlues, Krypton Wrapper, GL4ES, Kopper Zink, VirGL, Freedreno, Panfrost) and
  automatic choice of Java and renderer per game version.
- Vanilla from Mojang's official servers, every library and asset checked against its SHA-1.
- Fabric, Quilt, Legacy Fabric, Forge, NeoForge and OptiFine (alone or as a Forge mod).

### Accounts
- Offline accounts (UUID from `OfflinePlayer:<name>`), with a local skin server for offline skins.
- Microsoft sign-in by device code (with the `MS_CLIENT_ID` build secret), skin and cape changes.
- authlib-injector and nide8auth servers.

### Content
- Modrinth and CurseForge (with your own key, in Settings → CurseForge) browsing, project pages,
  dependency resolution, favourites and open-by-ID.
- Modpacks: import `.mrpack`, CurseForge, MultiMC/Prism and MCBBS; export `.mrpack`, CurseForge,
  MultiMC/Prism and a full zip.
- Worlds, data packs, resource packs, shader packs, screenshots, logs and a file manager per instance.

### Controls and in-game
- Zalith-compatible control layouts with an editor, touch mouse, gestures, hotbar zone, physical
  mouse and keyboard, gamepads, gyroscope aiming, the input magnifier and TouchController support.
- In-game menu, log, FPS and memory readouts, custom resolution, highest refresh rate.

### Beyond Zalith
- Pre-launch checker with one-tap fixes.
- Device auto-tuning on first start, and **Tune for this device**.
- Performance overlay: FPS chart, frame time, memory, battery and thermal status.
- Instance backups: create, restore over the instance or as a new one, share, import.
- Crash-signature mapper with one-tap fixes on the crash screen.
- Update checker for mods, resource packs and shader packs, with **Update all** and backup first.
- Home-screen shortcuts for instances.

### Known gaps
See `docs/FEATURE_MATRIX.md` and `docs/DECISIONS.md`: renderer/driver/FFmpeg plugins and Terracotta
LAN wait for your approval (D-060); the JAR runner with a window and lwjgl3ify patching (D-064),
whole-modpack updates (D-071) and Cleanroom (D-048) are not in 1.0.
