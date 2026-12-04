# UI specification (Modrinth-App-style, adapted for Android)

## Visual language
* Dark default. Surfaces: background `#111315`, surface `#1A1D21`, raised `#22262B`, outline `#2E333A`. Text `#E6E8EB` / muted `#9AA1AB`.
* Accent green `#2BD67B` (primary), on-primary `#06210F`; secondary teal `#3FC1B0`; error `#FF5C5C`; warning `#F5B83D`.
* Light theme mirrors the same roles (`#F6F7F8` background, accent `#14A35A`).
* Shapes: 16 dp cards, 12 dp inputs, fully rounded pill buttons. 8 dp grid.
* Icons: Material Symbols (Apache-2.0) + our own vector app icon (stylised leaf-cube). No Modrinth logo or artwork.
* Motion: 200–300 ms emphasised easing, shared-element-like expand from instance card to instance page, tab content cross-fade.
* RTL: every layout uses start/end; icons with direction (back, chevrons) auto-mirror. Arabic strings in `values-ar`.

## Navigation shell
* **Width ≥ 600 dp (tablet / landscape phone):** `NavigationRail` on the start edge: Home, Library, Browse, Accounts, Settings (Settings pinned to bottom). Top bar shows: running-game chip (instance icon + "Playing" + Stop), task-queue button with progress ring, account avatar.
* **Width < 600 dp portrait:** `NavigationBar` at the bottom with the same 5 destinations; top bar as above (compact).
* **Task queue panel:** bottom sheet (phone) / end-side sheet (tablet) listing downloads and installs with per-item progress, speed, cancel, retry.
* **Toasts:** snackbars anchored above the nav bar; errors have "Details" action.

## Screens

### S1 Home
```
[Top bar: avatar · tasks · running chip]
Jump back in                                   (horizontal list)
 ┌──────────────┐ ┌──────────────┐
 │ icon  Name   │ │ icon  Name   │   each card: MC ver · loader badge · last played
 │ [ ▶  Play ]  │ │ [ ▶  Play ]  │   large green Play button
 └──────────────┘ └──────────────┘
Recent worlds & servers                        (list rows: world icon, name, instance → Play)
Featured on Modrinth                            (horizontal cards → project page)
```
Empty state: "Create your first instance" button.

### S2 Library
* Toolbar: search field, Sort (Name, Last played, Date created, Play time, Game version), Group (None, Loader, Game version, Group tag), view toggle grid/list, "+ New instance".
* Grid card: icon, name, `1.21.4`, loader badge (Fabric/Forge/NeoForge/Quilt/Vanilla/OptiFine/Cleanroom coloured chip), play time, last played; hover/press overlay Play button; long-press menu: Play, Open, Duplicate, Pin, Export, Backup, Add shortcut, Delete.

### S3 Instance page
```
[←] icon  Name                                 [ ▶ Play ] / [■ Stop] (progress ring while preparing)
     1.21.4 · Fabric 0.16.x · 12 h played · last played 2 d ago   [⋮]
Tabs:  Content | Worlds | Logs | Settings
```
* **Content**: segmented filter (All, Mods, Resource packs, Shaders, Datapacks), search, "Add content" (Browse in instance context / From file), "Check updates" / "Update all". Rows: icon, name, version, filename, update indicator dot, enable switch, overflow (open page, delete, show file).
* **Worlds**: worlds (icon, name, mode, last played, size; actions: play, backup, export, delete) + servers (from servers.dat; join on launch).
* **Logs**: live log while running (monospace, level colours, auto-scroll toggle, search, copy, share); list of previous logs and crash reports.
* **Settings** (sections as in Modrinth's modal, rendered as a scrolling page): General (name, icon, group), Installation (MC version, loader + version, repair, reinstall), Java & memory (runtime auto/override, RAM slider with device max, JVM args), Graphics (renderer with recommendation badge, driver, graphics API, resolution scale, fullscreen), Controls (layout, vibration), Advanced (game dir isolation, custom path, game args, auto-join server, skip integrity check). Every field has "Use global" toggle.

### S4 Browse
* Project-type tabs: Modpacks, Mods, Resource packs, Data packs, Shaders, Worlds.
* Source switch: Modrinth / CurseForge.
* Filters (side panel on tablet, bottom sheet on phone): categories, loader, game version (with "show snapshots"), environment (client/server), sort (relevance, downloads, follows, newest, updated).
* "Installing to: <instance>" banner when opened from an instance; filters auto-locked to its version/loader.
* Result card: icon, title, author, summary, downloads, follows, updated, category chips, Install button.
* Project page: header (icon, title, author, stats, Install), tabs Description (markdown), Gallery (pager, full-screen), Versions (filter by version/loader, changelog, file size), Dependencies (required/optional with install toggles). "Install to instance" picker dialog lists compatible instances, greys out incompatible ones, offers "Create new instance".

### S5 Create instance dialog
Tabs: **Custom** (icon picker, name, MC version dropdown with release/snapshot/old filters, loader chips Vanilla/Fabric/Quilt/Forge/NeoForge/OptiFine/Cleanroom + loader version), **Import** (.mrpack, CurseForge zip, MultiMC zip, folder; shows detected pack info), **From backup**.

### S6 Accounts
* List of all accounts with type badge (Offline / Microsoft / authlib-injector), skin head, default star, overflow (set default, change skin/cape, refresh, remove).
* "Add account" sheet: Offline (username field with live validation 3–16 chars `[A-Za-z0-9_]`; optional skin/cape file; "slim arms" toggle) · Microsoft (device code shown large with copy + "Open microsoft.com/link") · authlib-injector (server URL → validate → email/password).
* Account switcher also reachable from the avatar in the top bar.

### S7 Settings (global)
Sections: Appearance (theme mode, accent colour, background image + opacity + blur, language, animations), Game defaults (Java, RAM, JVM args, renderer, resolution, isolation), Controls (mouse, gestures, gyroscope, gamepad, layouts manager → editor), Downloads (source, mirrors, concurrency, storage location), Java runtimes (manage/import), Multiplayer (Terracotta), Diagnostics (log auto-show, text size, retention days, performance overlay), About (version, licenses, credits incl. Zalith Launcher 2 / PojavLauncher, "unofficial build" notice).

### S8 Game screen
Full-screen `SurfaceView`, control layer overlay, floating menu ball (opens game menu: keyboard, controls edit, send key, log, performance overlay toggle, force close). Pre-launch checker results appear before this screen as a bottom sheet with fixes.

### S9 Control layout editor
Canvas with grid + snapping, widget palette (button, joystick, hotbar area, text), layer list, property sheet (key binding, size, style, visibility per layer, label translation), undo/redo, save, import/export/share.

### S10 Crash screen
Title "Minecraft crashed", detected cause card (signature, plain-language explanation, one-tap fix button), exit code, log tail, Share log, Restart.

### Debug launch screen (Phase 1 only)
Single screen: username field, "Install & launch 1.21.x" button, renderer dropdown, progress text, log view. Removed/hidden behind developer option after Phase 3.
