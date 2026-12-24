# Minecraft versions tested

Every Minecraft: Java Edition version in Mojang's version list was launched by the **Launch test**
workflow on an Android emulator (API 34, x86_64, software GPU). Mod loaders were tested on the
versions they are mostly used with. Results are from 2026-12-08: coverage run
[48121240172](https://github.com/evramantony-source/Android-Java-Edition/actions/runs/48121240172).
Rows that failed because of the build machines (rate limits, downloads, emulator setup) or because
of launcher bugs were run again after the fixes in D-107: runs
[48155235811](https://github.com/evramantony-source/Android-Java-Edition/actions/runs/48155235811) and
[48159953258](https://github.com/evramantony-source/Android-Java-Edition/actions/runs/48159953258).
Those rows show "retest" or "passed on retest".

## Summary

- **162 of 165 Minecraft versions reach the game's screen**: every release from 1.0 to 26.1.2,
  every beta and alpha, and the Classic, Indev, Infdev and pre-Classic versions in Mojang's list.
- **26.2, 26.3 and 26.4** start, load and reach the renderer. Then they stop because the emulator's
  GPU lacks features these versions need. They need a real phone to confirm.
- **Which loader version was tested:** the exact builds are in [TEST_REPORT.md](TEST_REPORT.md), "Loader
  builds". Quilt on 26.4.1 needs 0.30.0 or newer; the launcher picks 0.30.2.
- **Mod loaders: 21 of 22 rows reach the title screen**: Fabric, Quilt, Forge (1.7.10 to 1.21.11),
  NeoForge (1.21.1, 1.21.11), OptiFine and Legacy Fabric. Fabric 26.4 stops at the same GPU limit.
- A resource pack turned on and a world opened from a seed were also tested (feature rows).
- Cleanroom is not offered in this version (D-048), so it is not tested.

**Real device.** The "Real device" column shows results on real phones in Firebase Test Lab: one Adreno
and one Mali phone (`.github/workflows/device-test.yml`, weekly). It covers 1.20.1, Fabric 1.21.11,
26.1.2 and the newest release with Prefer OpenGL and Prefer Vulkan. Each entry names the GPU the phone
reported. "not run yet" means the device test hasn't produced results yet; "—" means the version isn't
in the device test.

## What the results mean

| Result | How it was checked |
|---|---|
| ✅ title screen | The game's own log reached the title screen (its sound engine started), with no crash. "Screen drawn" means a screenshot also showed a drawn screen. |
| ✅ running, screen drawn | Versions before 1.7 write no log file. The game ran two minutes with no crash in its output, and a screenshot showed a drawn screen (`scripts/ci/screen-check.py`). This is a weaker check than the log. |
| ⚠️ started, emulator GPU limit | The game started and created its renderer, then stopped at a GPU feature the emulator lacks (named in the detail). Not a launcher fault, but not proven to work either. |

**Limits.** This is an emulator with a software GPU, not a phone. A pass here shows that the
launcher downloads, verifies and starts each version correctly, and that the game reaches its
screen. It does not guarantee the same on every phone. Real Adreno and Mali GPUs, and their
drivers, behave differently (see TEST_REPORT.md for the steps to check on a phone). The emulator
showed a blank screen once for a row that passed by its log: Seed world 1.21.11, a world view
opened straight away.

The coverage run repeats every Saturday, and can be started by hand (Actions → Launch test →
**coverage**). To retry single rows, start it with **versions**, for example
`1.12.2,forge:1.20.1,legacy_fabric:1.12.2`.

## Every row

| Version | Loader | Result | Real device | Detail |
|---|---|---|---|---|
| 26.4 | vanilla | ⚠️ started, emulator GPU limit | not run yet |  |
| 26.3 | vanilla | ⚠️ started, emulator GPU limit | — |  |
| 26.2 | vanilla | ⚠️ started, emulator GPU limit | — | retest: Reached the renderer; stopped at the emulator's GPU limit: unimplemented OpenGL ES call, then no progress; |
| 26.1.2 | vanilla | ✅ title screen, screen drawn | not run yet |  |
| 26.1.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 26.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.11 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.10 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.9 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.8 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.7 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.6 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.5 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.21 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.20.6 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.20.5 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.20.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.20.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.20.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.20.1 | vanilla | ✅ title screen, screen drawn | not run yet |  |
| 1.20 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.19.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.19.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.19.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.19.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.19 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.18.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.18.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.18 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.17.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.17 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.16.5 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.16.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.16.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.16.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.16.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.16 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.15.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.15.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.15 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.14.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.14.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.14.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.14.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.14 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.13.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.13.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.13 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.12.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.12.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.12 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.11.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.11.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.11 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.10.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.10.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.10 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.9.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.9.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.9.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.9.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.9 | vanilla | ✅ title screen, screen drawn | — | retest: Title screen reached: [20:45:16] [Sound Library Loader/INFO]: Sound engine started |
| 1.8.9 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.8 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.7 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.6 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.5 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8.1 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.8 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.10 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.9 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.8 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.7 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.6 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.5 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.4 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.3 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.7.2 | vanilla | ✅ title screen, screen drawn | — |  |
| 1.6.4 | vanilla | ✅ running, screen drawn | — |  |
| 1.6.2 | vanilla | ✅ running, screen drawn | — |  |
| 1.6.1 | vanilla | ✅ running, screen drawn | — |  |
| 1.5.2 | vanilla | ✅ running, screen drawn | — |  |
| 1.5.1 | vanilla | ✅ running, screen drawn | — |  |
| 1.4.7 | vanilla | ✅ running, screen drawn | — |  |
| 1.4.6 | vanilla | ✅ running, screen drawn | — |  |
| 1.4.5 | vanilla | ✅ running, screen drawn | — |  |
| 1.4.4 | vanilla | ✅ running, screen drawn | — |  |
| 1.4.2 | vanilla | ✅ running, screen drawn | — |  |
| 1.3.2 | vanilla | ✅ running, screen drawn | — |  |
| 1.3.1 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.054 94 0.22) |
| 1.2.5 | vanilla | ✅ running, screen drawn | — |  |
| 1.2.4 | vanilla | ✅ running, screen drawn | — |  |
| 1.2.3 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.054 93 0.22) |
| 1.2.2 | vanilla | ✅ running, screen drawn | — |  |
| 1.2.1 | vanilla | ✅ running, screen drawn | — |  |
| 1.1 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.054 103 0.22) |
| 1.0 | vanilla | ✅ running, screen drawn | — |  |
| b1.8.1 | vanilla | ✅ running, screen drawn | — |  |
| b1.8 | vanilla | ✅ running, screen drawn | — |  |
| b1.7.3 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.7.2 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.7 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6.6 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6.5 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6.4 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6.3 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6.2 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6.1 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.6 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.5_01 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.5 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.4_01 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.4 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.3_01 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.3b | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.080 16 0.22) |
| b1.2_02 | vanilla | ✅ running, screen drawn | — |  |
| b1.2_01 | vanilla | ✅ running, screen drawn | — |  |
| b1.2 | vanilla | ✅ running, screen drawn | — |  |
| b1.1_02 | vanilla | ✅ running, screen drawn | — |  |
| b1.1_01 | vanilla | ✅ running, screen drawn | — |  |
| b1.0.2 | vanilla | ✅ running, screen drawn | — |  |
| b1.0_01 | vanilla | ✅ running, screen drawn | — |  |
| b1.0 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.6 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.073 16 0.22) |
| a1.2.5 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.4_01 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.3_04 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.3_02 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.3_01 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.3 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.2b | vanilla | ✅ running, screen drawn | — |  |
| a1.2.2a | vanilla | ✅ running, screen drawn | — |  |
| a1.2.1_01 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.1 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.0_02 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.0_01 | vanilla | ✅ running, screen drawn | — |  |
| a1.2.0 | vanilla | ✅ running, screen drawn | — |  |
| a1.1.2_01 | vanilla | ✅ running, screen drawn | — |  |
| a1.1.2 | vanilla | ✅ running, screen drawn | — |  |
| a1.1.0 | vanilla | ✅ running, screen drawn | — |  |
| a1.0.17_04 | vanilla | ✅ running, screen drawn | — |  |
| a1.0.17_02 | vanilla | ✅ running, screen drawn | — |  |
| a1.0.16 | vanilla | ✅ running, screen drawn | — |  |
| a1.0.15 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.066 17 0.22) |
| a1.0.14 | vanilla | ✅ running, screen drawn | — |  |
| a1.0.11 | vanilla | ✅ running, screen drawn | — |  |
| a1.0.5_01 | vanilla | ✅ running, screen drawn | — | retest: No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn (drawn 0.064 17 0.22) |
| a1.0.4 | vanilla | ✅ running, screen drawn | — |  |
| inf-20100618 | vanilla | ✅ running, screen drawn | — |  |
| c0.30_01c | vanilla | ✅ running, screen drawn | — |  |
| c0.0.13a | vanilla | ✅ running, screen drawn | — |  |
| c0.0.13a_03 | vanilla | ✅ running, screen drawn | — |  |
| c0.0.11a | vanilla | ✅ running, screen drawn | — |  |
| rd-161348 | vanilla | ✅ running, screen drawn | — |  |
| rd-160052 | vanilla | ✅ running, screen drawn | — |  |
| rd-20090515 | vanilla | ✅ running, screen drawn | — |  |
| rd-132328 | vanilla | ✅ running, screen drawn | — |  |
| rd-132211 | vanilla | ✅ running, screen drawn | — |  |
| 1.14.4 | fabric | ✅ title screen, screen drawn | — |  |
| 1.16.5 | fabric | ✅ title screen, screen drawn | — |  |
| 1.20.1 | fabric | ✅ title screen, screen drawn | — |  |
| 1.21.11 | fabric | ✅ title screen, screen drawn | not run yet |  |
| 26.4 | fabric | ⚠️ started, emulator GPU limit | — | Reached the renderer; stopped at the emulator's GPU limit: GL_EXT_texture_buffer' : extension is not supported;does not support required extensions from FeatureSet;does not support |
| 1.20.1 | quilt | ✅ title screen, screen drawn | — |  |
| 1.21.11 | quilt | ✅ title screen, screen drawn | — |  |
| 1.7.10 | forge | ✅ title screen, screen drawn | — |  |
| 1.8.9 | forge | ✅ title screen, screen drawn | — |  |
| 1.12.2 | forge | ✅ title screen, screen drawn | — |  |
| 1.16.5 | forge | ✅ title screen, screen drawn | — |  |
| 1.18.2 | forge | ✅ title screen, screen drawn | — | retest: Title screen reached: [20:47:16] [Render thread/INFO]: Sound engine started |
| 1.20.1 | forge | ✅ title screen, screen drawn | — | retest: Title screen reached: [21:08:17] [Render thread/INFO]: Sound engine started |
| 1.21.11 | forge | ✅ title screen, screen drawn | — |  |
| 1.21.1 | neoforge | ✅ title screen, screen drawn | — | retest: Title screen reached: [08Dec2026 20:44:00.184] [Render thread/INFO] [net.minecraft.client.sounds.SoundEngine/SOUNDS]: Sound engine started |
| 1.21.11 | neoforge | ✅ title screen, screen drawn | — | retest: Title screen reached: [20:44:22] [Render thread/INFO]: Sound engine started |
| 1.8.9 | optifine | ✅ title screen, screen drawn | — |  |
| 1.12.2 | optifine | ✅ title screen, screen drawn | — |  |
| 1.16.5 | optifine | ✅ title screen, screen drawn | — |  |
| 1.20.1 | optifine | ✅ title screen, screen drawn | — |  |
| 1.8.9 | legacy_fabric | ✅ title screen, screen drawn | — |  |
| 1.12.2 | legacy_fabric | ✅ title screen, screen drawn | — | retest: Title screen reached: [21:06:56] [Sound Library Loader/INFO]: Sound engine started |
| 1.8.9 | vanilla + resource pack | ✅ title screen, screen drawn | — |  |
| 1.12.2 | vanilla + resource pack | ✅ title screen, screen drawn | — |  |
| 1.16.5 | vanilla + resource pack | ✅ title screen, screen drawn | — |  |
| 1.20.1 | vanilla + resource pack | ✅ title screen, screen drawn | — |  |
| 1.21.11 | vanilla + resource pack | ✅ title screen, screen drawn | — |  |
| 1.20.1 | vanilla + seed world | ✅ title screen, screen drawn | — |  |
| 1.21.11 | vanilla + seed world | ✅ title screen, emulator screen blank | — |  |
