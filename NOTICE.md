# Third-party notices

Verdant Launcher is free software licensed under the **GNU General Public License v3.0 or later**
(see `LICENSE`). It is an **unofficial** launcher and is not affiliated with Mojang, Microsoft,
the Zalith Launcher team, the PojavLauncher team or Modrinth.

## Launch engine

The launch engine (`engine/`, `third_party/zalith`) comes from
**[Zalith Launcher 2](https://github.com/ZalithLauncher/ZalithLauncher2)**,
Copyright (C) 2025-2026 MovTery and contributors, GPL-3.0. The project is pinned to the commit recorded in
`.gitmodules` and `docs/ENGINE_DECISION.md`. Files under `engine/src/main/java/com/movtery/**`,
`org/lwjgl/**`, `org/libsdl/**` and `com/oracle/dalvik/**` are copied from that commit unchanged,
apart from the import shims marked "Compatibility shim". Files marked "Port of Zalith Launcher 2"
are modified versions. Zalith Launcher 2 is itself built on
**[PojavLauncher](https://github.com/PojavLauncherTeam/PojavLauncher)** (LGPL-3.0 / GPL-3.0) and
Boardwalk by zhuowei.

Zalith Launcher 2 has additional terms under GPLv3 §7, which this project follows:

1. A modified version must have a different name or version: this project is named "Verdant Launcher".
2. Copyright notices that the program displays must not be removed: they appear on the About screen.
3. Zalith's User Agreement and Privacy Policy are not bundled, copied or imitated.

## Native components shipped inside the engine

| Component | License |
|---|---|
| OpenJDK 8/17/21/25 builds (bundled JREs) | GPL-2.0 with Classpath Exception |
| LWJGL 3 | BSD-3-Clause |
| GL4ES / gl4es_extra_extra | MIT |
| NG-GL4ES (Krypton Wrapper) | MIT |
| MobileGlues | LGPL-2.1 |
| SimpleFPEWrapper | LGPL-3.0 |
| Mesa (Zink, VirGL, Freedreno, Panfrost, OSMesa) | MIT |
| ANGLE | BSD-3-Clause |
| SDL3 / sdl2-compat | Zlib |
| OpenAL Soft | LGPL-2.0 |
| ByteHook | MIT |
| Caciocavallo | GPL-2.0 with Classpath Exception |
| authlib-injector | AGPL-3.0 (separate jar, run unmodified) |

## Libraries

| Library | License |
|---|---|
| AndroidX / Jetpack Compose / Material 3 / Hilt / Room / DataStore | Apache-2.0 |
| Kotlin, kotlinx.coroutines, kotlinx.serialization | Apache-2.0 |
| OkHttp, Okio | Apache-2.0 |
| Coil | Apache-2.0 |
| Gson | Apache-2.0 |
| Apache Commons Compress / IO | Apache-2.0 |
| XZ for Java | 0BSD |

Minecraft is a trademark of Mojang Synergies AB. The game files are downloaded from Mojang's official
servers at run time and are never redistributed.
