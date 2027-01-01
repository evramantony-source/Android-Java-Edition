#!/usr/bin/env bash
# Runs one emulator test inside reactivecircus/android-emulator-runner and collects artifacts.
#   scripts/ci/emulator-run.sh <apk> <out-dir> <timeout-minutes> <scenario> [am-start extras...]
# For scenario "launch", passes when latest.log shows the game reached the title screen, and fails
# on a launcher error, a crash report, the game process ending, or the timeout. Other scenarios
# (P6 checks) pass when every "RESULT <name>" line logged by the CI hook is PASS.
#
# LIMIT=renderer (environment): for versions the emulator's GPU can't draw (26.x needs GLES 3.2
# texture buffers, or Vulkan 1.2 with dynamic rendering, push descriptors and vertex attribute
# divisors, which no emulator GPU mode offers), the row also passes with status "renderer" when the
# game got through Java, its arguments, LWJGL and window/context creation, and the only failure is
# one of those known GPU limits. Any other error, crash or stall still fails. API=vulkan rows must
# also show that the game tried its Vulkan renderer, and every such row must show that the
# instance's Graphics API was written to options.txt.
#
# With PACK set, the CI hook first makes a resource pack from the version's jar and turns it on
# (the Resource Pack Creator's "Test in game" path); the row then also needs latest.log to show
# the game loaded "Verdant CI pack".
# LOADER_VERSION (environment): a loader build for the instance; without it the CI hook takes the one
# the launcher picks. The build used is written to loader-version.txt.
# Scenario "crash" also reads the crash screen at two font sizes (scripts/ci/crash-ui-check.py).
# Scenario "curseforge" also drives the key settings and Browse (scripts/ci/curseforge-ui.py).
# RENDERER (environment): a renderer id or name for the instance (else the launcher's choice).
#
# DISPLAY_SCALE (environment, a resolution scale in percent): the display test. The emulator starts
# in portrait with rotation locked; after the title screen, scripts/ci/display-check.py checks the
# game turned landscape, its framebuffer is the surface size times the scale (GLFW and SDL), the
# picture fills the screen, there is one control overlay with no overlapping buttons, and touches
# reach the game at the right coordinates (virtual mouse: drag and tap; direct touch: tap and drag;
# mouse wheel). With LIMIT=renderer (26.x, which the emulator can't draw) only the orientation and
# sizes are checked, from the last record the game wrote.
#
# Versions before 1.7 write no logs/latest.log. For those the row passes with status "screen" when
# the game process has run for two minutes, the game's output (launcher_latest.log) shows no crash,
# and a screenshot shows a drawn screen in the middle of the display (scripts/ci/screen-check.py).
set -uo pipefail
APK="$1"; OUT="$2"; TIMEOUT_MIN="$3"; SCENARIO="$4"; shift 4
PKG=dev.verdant.launcher.debug
mkdir -p "$OUT"
log() { echo "[$(date +%H:%M:%S)] $*" | tee -a "$OUT/runner.txt"; }

adb root >/dev/null 2>&1 || true
adb wait-for-device
sleep 3
adb shell settings put global package_verifier_user_consent -1 >/dev/null 2>&1 || true
log "Device: $(adb shell getprop ro.product.model) API $(adb shell getprop ro.build.version.sdk) $(adb shell getprop ro.product.cpu.abi)"
log "Vulkan: $(adb shell getprop ro.hardware.vulkan) / GLES: $(adb shell dumpsys SurfaceFlinger | grep -m1 GLES)"
# The cached AVD can hold an older debug build signed with another runner's key; remove it so the
# APK under test is the one that runs, and stop if it doesn't install.
adb uninstall "$PKG" >/dev/null 2>&1 || true
inst=$(adb install -r -g "$APK" 2>&1); echo "$inst" >> "$OUT/runner.txt"
if ! echo "$inst" | grep -q '^Success'; then
  echo "install failed" > "$OUT/status.txt"; echo "::error title=Install failed::$(basename "$OUT"): the APK under test did not install"
  kill "${LOGCAT_PID:-0}" 2>/dev/null; exit 1
fi
DISPLAY_SCALE="${DISPLAY_SCALE:-}"
if [ -n "$DISPLAY_SCALE" ]; then
  # As on the phone that showed the bug: portrait, rotation lock on.
  adb shell settings put system accelerometer_rotation 0
  adb shell settings put system user_rotation 0
  log "Display test: portrait with rotation locked, resolution scale ${DISPLAY_SCALE}%"
fi
adb logcat -c
adb logcat -v threadtime > "$OUT/logcat.txt" 2>&1 &
LOGCAT_PID=$!

# An empty extra value would be dropped by the shell, so PACK is only passed when set.
adb shell am start -W -n "$PKG/dev.verdant.launcher.ci.CiActivity" --es scenario "$SCENARIO" "$@" ${PACK:+--es pack "$PACK"} ${SEED:+--es seed "$SEED"} ${RENDERER:+--es renderer "$RENDERER"} ${DISPLAY_SCALE:+--es scale "$DISPLAY_SCALE"} ${MODPACK:+--es modpack "$MODPACK"} ${QUICK:+--es quick "$QUICK"} ${PROFILE:+--es profile "$PROFILE"} ${LOADER_VERSION:+--es loaderVersion "$LOADER_VERSION"} 2>&1 | tee -a "$OUT/runner.txt"
# A rejected start (bad arguments, missing activity) would otherwise wait out the whole timeout.
if grep -qE "^(Error|Exception occurred)" "$OUT/runner.txt"; then
  log "The test activity did not start"; echo "STATUS: start-failed" >> "$OUT/runner.txt"
  kill "${LOGCAT_PID:-0}" 2>/dev/null; exit 1
fi

ci_lines() { grep -a " VerdantCI: " "$OUT/logcat.txt" | sed 's/.* VerdantCI: //'; }
# The launcher logs GAMEDIR; logcat has dropped that line once (Legacy Fabric 1.12.2 waited 50 minutes for a
# latest.log it could not find), so fall back to the one ci-* instance on the emulator.
gamedir() {
  local d; d=$(ci_lines | sed -n 's/^GAMEDIR //p' | tail -1 | tr -d '\r')
  [ -n "$d" ] || d=$(timeout 15 adb shell "ls -d /storage/emulated/0/Android/data/$PKG/files/instances/ci-*" 2>/dev/null | tr -d '\r' | grep -v "No such" | tail -1)
  echo "$d"
}

device_ok() { [ "$(timeout 15 adb get-state 2>/dev/null)" = device ]; }

# adb pull with a retry; failures are written to runner.txt instead of being hidden.
pull() {
  local i
  for i in 1 2 3; do
    timeout 120 adb pull "$1" "$2" >> "$OUT/pull.txt" 2>&1 && return 0
    device_ok || return 1; sleep 2
  done
  echo "pull failed: $1" >> "$OUT/runner.txt"; return 1
}

collect() {
  log "Collecting artifacts"
  kill "$LOGCAT_PID" 2>/dev/null || true
  ci_lines > "$OUT/ci.txt" || true
  if ! device_ok; then log "The emulator is gone; only the logcat and runner log are kept"; return; fi
  timeout 30 adb exec-out screencap -p > "$OUT/screenshot.png" 2>/dev/null || true
  local gd; gd=$(gamedir)
  if [ -n "$gd" ]; then
    pull "$gd/logs/latest.log" "$OUT/latest.log" || true
    pull "$gd/logs/launcher_latest.log" "$OUT/game-launcher.log" || true
    pull "$gd/crash-reports" "$OUT/crash-reports" || true
    timeout 15 adb shell "ls $gd/hs_err*.log" 2>/dev/null | tr -d '\r' | while read -r f; do timeout 60 adb pull "$f" "$OUT/" >/dev/null 2>&1; done
    pull "$gd/options.txt" "$OUT/options.txt" || true
    pull "$gd/.verdant/bridge" "$OUT/quick-settings-bridge" || true
    if [[ "$SCENARIO" = server* ]]; then pull "$gd/server/logs" "$OUT/server-logs" || true; fi
  fi
  for d in /sdcard/Android/data/$PKG/files /data/data/$PKG/files; do
    timeout 60 adb pull "$d/logs" "$OUT/launcher-logs" >/dev/null 2>&1 || true
    timeout 60 adb pull "$d/ci/results.txt" "$OUT/results.txt" >/dev/null 2>&1 || true
  done
}

LIMIT="${LIMIT:-}"; API="${API:-}"
GPU_LIMIT_RE="GL_EXT_texture_buffer' : extension is not supported|array indexes for fragment outputs must be constant|does not support required (features|extensions) from FeatureSet"
why_not=""
limit_reached() { # $1 = latest.log text, $2 = crash report text
  [ "$LIMIT" = renderer ] || return 1
  echo "$1" | grep -q "Using graphics backend" || { why_not="the game never created its graphics backend"; return 1; }
  echo "$1" | grep -qE "$GPU_LIMIT_RE" || [ "$froze" = 1 ] || { why_not="no known emulator GPU limit in latest.log"; return 1; }
  # The Graphics API chosen for the row must have reached the game's options.txt.
  if [ -n "$API" ] && ! timeout 30 adb shell "cat '$gd/logs/launcher_latest.log' 2>/dev/null" | grep -q "Graphics API: $API; options.txt preferredGraphicsBackend:\"$API\""; then why_not="options.txt didn't get the row's Graphics API ($API)"; return 1; fi
  if [ "$API" = vulkan ] && ! echo "$1" | grep -q "from FeatureSet \[Minecraft base required\]"; then why_not="the game didn't try its Vulkan renderer"; return 1; fi
  # A crash is allowed only when it is the shader failure the GPU limit causes.
  if [ -n "$2" ] && ! echo "$2" | grep -q "Failed to load required shader programs"; then why_not="the crash has another cause"; return 1; fi
  return 0
}
limit_pass() {
  log "Reached the renderer; stopped at the emulator's GPU limit: $( { echo "$1" | grep -oE "$GPU_LIMIT_RE"; [ "$froze" = 1 ] && echo "unimplemented OpenGL ES call, then no progress"; } | sort -u | tr '\n' ';')"
  echo "::warning title=Emulator GPU limit::$(basename "$OUT"): the game started (Java, arguments, LWJGL, window) but the emulator's GPU can't draw this version. Title screen not checked; see docs/TEST_REPORT.md."
  status=renderer
}
limit_seen_at=0
# 26.2 on ANGLE: the emulator's EGL reports "called unimplemented OpenGL ES API" while the game
# loads its resources, then the game stops (no error, no crash, latest.log no longer grows). That
# counts as the GPU limit only after five minutes without a new log line.
froze=0; log_size=0; log_still_since=0
frozen_at_limit() { # $1 = latest.log text
  [ "$LIMIT" = renderer ] || return 1
  local n=${#1}
  if [ "$n" != "$log_size" ]; then log_size=$n; log_still_since=$(date +%s); return 1; fi
  [ $(( $(date +%s) - log_still_since )) -ge 300 ] || return 1
  echo "$1" | grep -q "Reloading ResourceManager" || return 1
  grep -q "called unimplemented OpenGL ES API" "$OUT/logcat.txt" || return 1
  froze=1
}

# ------------------------------------------------------------------ display test (DISPLAY_SCALE)
DCHECK="python3 $(dirname "$0")/display-check.py"
diag() { # $1 = name: saves the game's display record as display-<name>.txt
  sleep "${2:-2}"
  timeout 20 adb shell "cat /data/data/$PKG/files/ci/display.txt" 2>/dev/null | tr -d '\r' > "$OUT/display-$1.txt"
  [ -s "$OUT/display-$1.txt" ]
}
ci_game() { timeout 20 adb shell am broadcast -a dev.verdant.launcher.CI_GAME -p "$PKG" "$@" >/dev/null 2>&1; }
display_ok=1
dstep() { # $1 = title, rest = check
  local t="$1"; shift
  log "Display check: $t"
  local rc
  "$@" > "$OUT/.dstep" 2>&1; rc=$?
  tee -a "$OUT/runner.txt" "$OUT/display-checks.txt" < "$OUT/.dstep"; rm -f "$OUT/.dstep"
  [ "$rc" = 0 ] || { display_ok=0; log "  FAILED: $t"; }
}
display_test() { # after the title screen, on versions the emulator draws
  diag start 3 || { log "Display check: the game wrote no display record"; display_ok=0; return; }
  dstep "orientation, sizes, controls" $DCHECK layout "$OUT/display-start.txt" "$DISPLAY_SCALE"
  timeout 30 adb exec-out screencap -p > "$OUT/display-screen.png" 2>/dev/null
  dstep "picture fills the screen" $DCHECK fill "$OUT/display-screen.png"
  read -r W H < <($DCHECK size "$OUT/display-start.txt")
  [ "${W:-0}" -gt 0 ] || { display_ok=0; return; }
  # Virtual mouse (slide): drag in the free middle of the screen, then tap anywhere free.
  ci_game --es mouseMode SLIDE --ez clear true; diag slide0 2
  local x1=$((W*40/100)) y1=$((H*55/100)) x2=$((W*70/100)) y2=$((H*65/100))
  adb shell input swipe $x1 $y1 $x2 $y2 600; sleep 1
  adb shell input tap $((W*50/100)) $((H*45/100))
  diag slide 2
  dstep "virtual mouse: drag moves the pointer, tap clicks there" $DCHECK slide "$OUT/display-slide0.txt" "$OUT/display-slide.txt" $((x2-x1)) $((y2-y1))
  # Direct touch (click): tap left of the title buttons, then drag there.
  ci_game --es mouseMode CLICK --ez clear true; sleep 2
  local tx=$((W*15/100)) ty=$((H*75/100)) ax=$((W*20/100)) ay=$((H*80/100)) ex=$((W*30/100)) ey=$((H*90/100))
  adb shell input tap $tx $ty; sleep 1
  adb shell input swipe $ax $ay $ex $ey 800
  diag click 2
  dstep "direct touch: tap clicks under the finger, drag holds and releases there" $DCHECK click "$OUT/display-click.txt" $tx $ty $ex $ey
  # A default layout button where it is drawn: F3 (pressed twice, so the debug screen goes away again).
  ci_game --es mouseMode SLIDE --ez clear true; sleep 1
  read -r bx by < <($DCHECK boxcentre "$OUT/display-start.txt" F3)
  adb shell input tap "$bx" "$by"; sleep 1; adb shell input tap "$bx" "$by"
  diag button 2
  dstep "default button F3 works where it is drawn" $DCHECK key "$OUT/display-button.txt" 292
  # Scrolling: Android 14's adb "input" has no scroll command and only one finger, so the debug
  # build sends these through the activity's own touch and mouse handlers (GameActivity.ciGesture).
  ci_game --ez clear true --es gesture scroll2
  diag scroll2 3
  dstep "two-finger scroll reaches the game" $DCHECK scroll "$OUT/display-scroll2.txt"
  ci_game --ez clear true --es gesture wheel
  diag wheel 2
  dstep "mouse wheel reaches the game" $DCHECK scroll "$OUT/display-wheel.txt"
  # Controller presets: the emulator has no controller, so the debug build simulates one connecting
  # (GameActivity.ciPad) and sends its buttons through the activity's key handler. On the title
  # screen: B goes back (Escape, harmless there), L1 scrolls; on the Switch layout A and B swap.
  ci_game --ez clear true --es pad connect:XBOX
  diag pad-xbox 2
  dstep "controller connects: Xbox layout, touch controls hidden, prompts shown" $DCHECK pad "$OUT/display-pad-xbox.txt" XBOX hidden true
  ci_game --ez clear true --es pad press:BUTTON_B
  diag pad-xbox-b 2
  dstep "Xbox B goes back (Escape)" $DCHECK key "$OUT/display-pad-xbox-b.txt" 256
  ci_game --ez clear true --es pad press:BUTTON_L1
  diag pad-xbox-l1 2
  dstep "Xbox LB scrolls in menus, without clicking" $DCHECK scrollonly "$OUT/display-pad-xbox-l1.txt"
  ci_game --ez clear true --es pad connect:SWITCH
  diag pad-switch 2
  dstep "second controller: Switch layout" $DCHECK pad "$OUT/display-pad-switch.txt" SWITCH hidden
  ci_game --ez clear true --es pad press:BUTTON_A
  diag pad-switch-a 2
  dstep "Switch: the bottom button (printed B) goes back" $DCHECK key "$OUT/display-pad-switch-a.txt" 256
  ci_game --ez clear true --es pad disconnect
  diag pad-gone 2
  dstep "controller disconnects: touch controls come back" $DCHECK pad "$OUT/display-pad-gone.txt" none shown
  ci_game --es mouseMode SLIDE --ez clear true
}
display_test_sdl() { # 26.x rows the emulator can't draw: orientation and sizes from the last record
  timeout 20 adb shell "cat /data/data/$PKG/files/ci/display.txt" 2>/dev/null | tr -d '\r' > "$OUT/display-sdl.txt"
  [ -s "$OUT/display-sdl.txt" ] || { log "Display check: the game wrote no display record"; display_ok=0; return; }
  dstep "orientation and sizes with an SDL window" $DCHECK layout "$OUT/display-sdl.txt" "$DISPLAY_SCALE" sdl
}

# A game that stops logging: asks the in-game helper (OptionsBridge, threads=1) what every Java thread
# is doing, keeps the answer as threads-<n>.txt and prints the main thread's stack.
dump_threads() {
  local b="$1/.verdant/bridge" f="$OUT/threads-$2.txt" i
  adb shell "rm -f '$b/threads.txt'; echo threads=1 > '$b/ci.tmp' && mv '$b/ci.tmp' '$b/cmd-90000$2.properties'" >> "$OUT/pull.txt" 2>&1
  for i in 1 2 3 4 5 6 7 8 9 10; do
    sleep 2; timeout 20 adb shell "cat '$b/threads.txt' 2>/dev/null" | tr -d '\r' > "$f"
    [ -s "$f" ] && break
  done
  if [ -s "$f" ]; then log "Main thread (threads-$2.txt):"; awk '/^"main"/{p=1} p&&/^$/{exit} p' "$f" | head -25 | sed 's/^/  /' | tee -a "$OUT/runner.txt"
  else log "The game didn't answer with its threads (no Java code runs, or quick settings is off)"; fi
}

deadline=$(( $(date +%s) + TIMEOUT_MIN * 60 ))
quiet_since=0; quiet_size=-1; dumps=0
seen_game=0; game_seen_at=0; status=""; lost=0
while [ "$(date +%s)" -lt "$deadline" ]; do
  sleep 10
  # The emulator itself can die (its GLES pipe aborts on some loads); that is not the app's crash.
  if ! device_ok; then
    lost=$((lost+1))
    if [ "$lost" -ge 3 ]; then log "The emulator stopped responding (see the job log for the emulator's own error)"; status=emulator-lost; break; fi
    continue
  fi
  lost=0
  lines=$(ci_lines)
  if [ "$SCENARIO" != "launch" ]; then
    if echo "$lines" | grep -q "^RESULT $SCENARIO "; then
      if echo "$lines" | grep -q "^RESULT .* FAIL "; then status=fail; else status=pass; fi
      break
    fi
    continue
  fi
  if echo "$lines" | grep -q "^RESULT launch FAIL"; then log "Launcher reported a failure: $(echo "$lines" | grep '^RESULT launch FAIL' | tail -1)"; status=fail; break; fi
  gd=$(gamedir)
  if [ -n "$gd" ]; then
    latest=$(timeout 30 adb shell "cat '$gd/logs/latest.log' 2>/dev/null" | tr -d '\r')
    if echo "$latest" | grep -qE "Sound engine started|Created: [0-9]+x[0-9]+x[0-9]+ minecraft:textures/atlas/(blocks|gui)"; then
      log "Title screen reached: $(echo "$latest" | grep -E 'Sound engine started|Created: ' | head -1)"
      status=pass
      first=$latest
      sleep 20
      # Information only: the log line proves the game got there, not that the emulator showed it.
      timeout 30 adb exec-out screencap -p > "$OUT/screen-check.png" 2>/dev/null || true
      log "Screen check (information only): $(python3 "$(dirname "$0")/screen-check.py" "$OUT/screen-check.png")"
      # PACK rows: the pack the CI hook made must be among the packs the game loaded.
      if [ -n "${PACK:-}" ]; then
        # The game logs its pack list before the sound engine starts, so the read that saw the
        # title screen already holds it; a later read only helps when it worked (the emulator can drop).
        again=$(timeout 30 adb shell "cat '$gd/logs/latest.log' 2>/dev/null" | tr -d '\r')
        [ -n "$again" ] && latest=$again || latest=$first
        if echo "$latest" | grep -E "ResourceManager|resource pack|Reloading" | grep -q "Verdant CI pack"; then
          log "Resource pack loaded: $(echo "$latest" | grep -E 'ResourceManager|Reloading' | grep 'Verdant CI pack' | head -1)"
        else
          log "The game reached the title screen but its log doesn't show the CI resource pack loaded"
          echo "$latest" | grep -iE "pack|ResourceManager" | head -20 | tee -a "$OUT/runner.txt"
          status=fail
        fi
      fi
      # MODPACK rows: the pack was installed by the launcher's own modpack installer and every
      # file it lists is in the instance (checked by the CI hook); the loader must have loaded mods.
      if [ -n "${MODPACK:-}" ]; then
        if ! echo "$lines" | grep -q "^RESULT modpack-install PASS"; then
          log "The modpack install was not confirmed: $(echo "$lines" | grep '^RESULT modpack' | tr '\n' ' ')"; status=fail
        else
          log "Modpack: $(echo "$lines" | grep '^MODPACK installed' | tail -1)"
          loaded=$(echo "$latest" | grep -m1 -oE "Loading [0-9]+ mods|Found [0-9]+ mods?|[0-9]+ mods? (loaded|found)|Mod list:|ModLauncher running" || true)
          log "Mods loaded (from latest.log): ${loaded:-no mod count line}"
        fi
      fi
      # PROFILE rows: the game started with a generated mod profile (Performance etc.).
      if [ -n "${PROFILE:-}" ]; then
        if echo "$lines" | grep -q "^RESULT mod-profile PASS"; then
          log "Mod profile: $(echo "$lines" | grep -E '^(PROFILES|PROFILE) ' | tr '\n' ' ')"
        else
          log "The mod profile switch was not confirmed: $(echo "$lines" | grep '^RESULT mod-profile' | tr '\n' ' ')"; status=fail
        fi
      fi
      # QUICK rows: the CI hook changes options live through the quick settings bridge.
      if [ -n "${QUICK:-}" ] && [ "$status" = pass ]; then
        status=fail
        for _ in $(seq 1 60); do
          q=$(ci_lines | grep "^RESULT quick-live " | tail -1)
          if [ -n "$q" ]; then
            log "Quick settings: $q"
            ci_lines | grep "^QUICK" | tee -a "$OUT/runner.txt"
            echo "$q" | grep -q " PASS " && status=pass
            break
          fi
          sleep 10
        done
        [ -n "${q:-}" ] || { log "Quick settings: no result from the CI hook"; ci_lines | grep "^QUICK" | tee -a "$OUT/runner.txt"; }
      fi
      # SEED rows: the game was started straight into the seed world; its server must load it.
      if [ -n "${SEED:-}" ] && [ "$status" = pass ]; then
        status=fail
        for _ in $(seq 1 40); do
          latest=$(timeout 30 adb shell "cat '$gd/logs/latest.log' 2>/dev/null" | tr -d '\r')
          if echo "$latest" | grep -qE "Preparing (start region|spawn area|level)"; then
            log "Seed world loading: $(echo "$latest" | grep -E 'Preparing (start region|spawn area|level)' | head -1)"
            status=pass; break
          fi
          if echo "$latest" | grep -qiE "Failed to (load|start) (the )?(level|integrated server|world)|Couldn't load"; then break; fi
          sleep 15
        done
        [ "$status" = pass ] || { log "The game didn't open the seed world"; echo "$latest" | grep -iE "server|level|world|quick" | head -30 | tee -a "$OUT/runner.txt"; }
      fi
      break
    fi
    # Silence: two thread dumps, after 5 and 10 minutes, then give up after 15.
    if [ -n "$latest" ] && [ "$seen_game" = 1 ]; then
      if [ "${#latest}" != "$quiet_size" ]; then quiet_size=${#latest}; quiet_since=$(date +%s); fi
      quiet=$(( $(date +%s) - quiet_since ))
      if [ $quiet -ge $(( (dumps + 1) * 300 )) ] && [ "$dumps" -lt 2 ]; then
        dumps=$((dumps+1)); log "latest.log hasn't grown for $((quiet/60)) minutes"; dump_threads "$gd" "$dumps"
      fi
      if [ $quiet -ge 900 ] && [ -z "$LIMIT" ]; then log "The game stopped for 15 minutes (see threads-*.txt)"; status=stalled; break; fi
    fi
    crashes=$(timeout 15 adb shell "ls '$gd/crash-reports' 2>/dev/null | wc -l" 2>/dev/null | tr -d '\r ')
    if [[ "$crashes" =~ ^[1-9][0-9]*$ ]]; then
      crash=$(timeout 30 adb shell "cat '$gd'/crash-reports/*.txt 2>/dev/null" | tr -d '\r')
      if limit_reached "$latest" "$crash"; then limit_pass "$latest"; break; fi
      log "Crash report written${why_not:+ (not the emulator GPU limit: $why_not)}"
      echo "$crash" | grep -m1 -E "^Description:" | sed 's/^/  /' | tee -a "$OUT/runner.txt"
      echo "$crash" | grep -m3 -E "Exception|Error" | sed 's/^/  /' | tee -a "$OUT/runner.txt"
      echo "$crash" > "$OUT/crash-report.txt"
      status=fail; break
    fi
    # Before 1.7 there is no latest.log: check the game's output for a crash, then the screen.
    if [ -z "$latest" ] && [ "$game_seen_at" != 0 ]; then
      legacy=$(timeout 30 adb shell "cat '$gd/logs/launcher_latest.log' 2>/dev/null" | tr -d '\r')
      if echo "$legacy" | grep -qE "Minecraft Crash Report|Minecraft has crashed|Unexpected error|Exception in thread \"(main|Minecraft main thread|Thread-[0-9]+)\""; then
        log "The game reported a crash in its output (launcher_latest.log)"
        echo "$legacy" | grep -m3 -E "Exception|Error|crashed" | sed 's/^/  /' | tee -a "$OUT/runner.txt"
        status=fail; break
      fi
      if [ $(( $(date +%s) - game_seen_at )) -ge 120 ]; then
        timeout 30 adb exec-out screencap -p > "$OUT/screen-check.png" 2>/dev/null || true
        verdict=$(python3 "$(dirname "$0")/screen-check.py" "$OUT/screen-check.png")
        if [ "${verdict%% *}" = drawn ]; then
          log "No latest.log (before 1.7): game running for 2 minutes, no crash in its output, screen drawn ($verdict)"
          status=screen; sleep 10; break
        fi
        log "  screen not drawn yet ($verdict)"
      fi
    fi
    # Without a crash the game may sit on a black screen after the shader errors: give it two
    # minutes to reach the title screen anyway, then accept the GPU limit.
    if [ -n "$latest" ] && frozen_at_limit "$latest" && limit_reached "$latest" ""; then
      log "The game stopped logging for five minutes after the emulator's EGL reported an unimplemented OpenGL ES call"
      limit_pass "$latest"; break
    fi
    if limit_reached "$latest" ""; then
      [ "$limit_seen_at" = 0 ] && limit_seen_at=$(date +%s)
      if [ $(( $(date +%s) - limit_seen_at )) -ge 120 ]; then limit_pass "$latest"; break; fi
    fi
  fi
  if timeout 30 adb shell pidof "$PKG:game" >/dev/null 2>&1; then seen_game=1; [ "$game_seen_at" != 0 ] || game_seen_at=$(date +%s)
  elif [ "$seen_game" = 1 ] && device_ok; then
    if [ -n "${latest:-}" ] && limit_reached "$latest" "$(timeout 30 adb shell "cat '$gd'/crash-reports/*.txt 2>/dev/null" | tr -d '\r')"; then limit_pass "$latest"; break; fi
    log "The game process ended before the title screen"; status=fail; break
  fi
  echo "$lines" | tail -1 | sed 's/^/  last: /'
done
[ -n "$status" ] || { log "Timed out after $TIMEOUT_MIN minutes"; status=timeout; }
if [ -n "$DISPLAY_SCALE" ] && device_ok; then
  if [ "$status" = pass ] && [ "$LIMIT" != renderer ]; then display_test
  elif [ "$status" = pass ] || [ "$status" = renderer ]; then display_test_sdl
  fi
  if [ "$display_ok" = 1 ]; then log "Display test passed"; else log "Display test failed (display-checks.txt)"; status=fail; fi
fi
if [ "$SCENARIO" = crash ] && [ "$status" = pass ] && device_ok; then
  adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 0
  for scale in 1.0 1.6; do
    adb shell settings put system font_scale $scale; sleep 6
    rm -rf "$OUT/ui-$scale"; mkdir -p "$OUT/ui-$scale"
    for i in 1 2 3 4 5 6; do # from the top down, one part of the page at a time
      timeout 60 adb shell uiautomator dump /sdcard/ui.xml >> "$OUT/pull.txt" 2>&1
      timeout 30 adb pull /sdcard/ui.xml "$OUT/ui-$scale/$i.xml" >> "$OUT/pull.txt" 2>&1
      timeout 30 adb exec-out screencap -p > "$OUT/ui-$scale/$i.png" 2>/dev/null
      read -r W H < <(adb shell wm size | tail -1 | grep -oE "[0-9]+x[0-9]+" | tr x ' ')
      adb shell input swipe $((W/2)) $((H*70/100)) $((W/2)) $((H*40/100)) 800; sleep 2
    done
    python3 "$(dirname "$0")/crash-ui-check.py" "$OUT/ui-$scale" > "$OUT/.ui" 2>&1 || status=fail
    log "Crash screen, font size $scale:"; tee -a "$OUT/runner.txt" < "$OUT/.ui"; rm -f "$OUT/.ui"
    for i in 1 2 3 4 5 6 7; do adb shell input swipe $((W/2)) $((H*30/100)) $((W/2)) $((H*85/100)) 200; done; sleep 1
  done
  adb shell settings put system font_scale 1.0
fi
if [ "$SCENARIO" = curseforge ] && [ "$status" = pass ] && device_ok; then
  python3 "$(dirname "$0")/curseforge-ui.py" "$OUT/ui" > "$OUT/.ui" 2>&1 || status=fail
  log "CurseForge screens:"; tee -a "$OUT/runner.txt" < "$OUT/.ui"; rm -f "$OUT/.ui"
  # The mock key (FakeCurseForge.KEY) must not show up in the phone's log either.
  if grep -qaF "0123456789abcdefghijklmnopqrstuvwxyzABCDEF" "$OUT/logcat.txt"; then log "The CurseForge key is in logcat"; status=fail; fi
fi
collect
ci_lines | sed -n 's/^INSTANCE [^ ]* [^ ]* [A-Z_]* \([^ ]*\) api=.*/\1/p' | tail -1 | tr -d '\r' > "$OUT/loader-version.txt"
[ -s "$OUT/loader-version.txt" ] && log "Loader build: $(cat "$OUT/loader-version.txt")"
# Checks on the logs of every row that started the game (D-111, D-112):
#  - MioLibPatcher's OSHI stub must load (Fabric's and Quilt's Knot refused it before: no CPU or
#    memory in the system report);
#  - Java must not warn about the launcher's own --add-exports (an unknown module, or
#    sun.security.action on Java 24+);
#  - when the game picked a graphics backend, the launcher must have logged the Vulkan driver it
#    chose and the backend result ("Graphics backend: ...").
# The launcher's own exports only: a version's JSON may export from modules an Android Java lacks.
EXPORT_WARN_RE="Unknown module: (net\.fabricmc|org\.quiltmc|net\.minecraft|net\.neoforged|cpw\.mods|com\.mojang)[^ ]* specified to --add-exports|package sun.security.action not in java.base"
if [ "$status" = pass ] || [ "$status" = renderer ]; then
  if grep -q "OshiLibcFunctionsStub" "$OUT/latest.log" "$OUT/game-launcher.log" 2>/dev/null; then
    log "MioLibPatcher's OSHI stub didn't load: $(grep -h -m1 "OshiLibcFunctionsStub" "$OUT/latest.log" "$OUT/game-launcher.log" 2>/dev/null | head -1 | cut -c1-200)"; status=fail
  fi
  if grep -qE "$EXPORT_WARN_RE" "$OUT/game-launcher.log" "$OUT/logcat.txt" 2>/dev/null; then
    log "Java warned about the launcher's --add-exports: $(grep -h -m1 -E "$EXPORT_WARN_RE" "$OUT/game-launcher.log" "$OUT/logcat.txt" 2>/dev/null | head -1 | cut -c1-200)"; status=fail
  fi
  if grep -q "Using graphics backend" "$OUT/latest.log" 2>/dev/null; then
    # Prefer OpenGL must start on OpenGL (--graphicsBackend opengl), not try Vulkan first.
    if [ "$API" = opengl ] && grep -q "Failed to create backend Vulkan" "$OUT/latest.log"; then
      log "Graphics API OpenGL, but the game tried Vulkan first"; status=fail
    fi
    if ! grep -q "Vulkan driver: " "$OUT/game-launcher.log" 2>/dev/null; then log "The launch log doesn't say which Vulkan driver was chosen"; status=fail
    else log "$(grep -h -m1 -o "Vulkan driver: .*" "$OUT/game-launcher.log" | cut -c1-240)"; fi
    if ! grep -q "Graphics backend: " "$OUT/game-launcher.log" 2>/dev/null; then log "The launch log has no \"Graphics backend:\" result"; status=fail
    else log "$(grep -h -m1 -o "Graphics backend: .*" "$OUT/game-launcher.log" | cut -c1-240)"; fi
  fi
  oshi_warn=$(grep -c "Failed retrieving info for group" "$OUT/latest.log" 2>/dev/null || true)
  log "System report: ${oshi_warn:-0} \"Failed retrieving info for group\" warnings in latest.log ($(grep -h -m3 -oE "Failed retrieving info for group [a-z]+" "$OUT/latest.log" 2>/dev/null | sort -u | tr '\n' ' '))"
fi
echo "$status" > "$OUT/status.txt"
log "STATUS: $status"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  case "$status" in
    pass) echo "✅ $(basename "$OUT"): title screen reached" ;;
    renderer) echo "⚠️ $(basename "$OUT"): started, stopped at the emulator's GPU limit (title screen not checked)" ;;
    screen) echo "✅ $(basename "$OUT"): running 2 minutes with no crash, screen drawn (no latest.log before 1.7)" ;;
    *) echo "❌ $(basename "$OUT"): $status" ;;
  esac >> "$GITHUB_STEP_SUMMARY"
fi
[ "$status" = pass ] || [ "$status" = renderer ] || [ "$status" = screen ]
