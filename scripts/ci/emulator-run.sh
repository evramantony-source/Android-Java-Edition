#!/usr/bin/env bash
# Runs one emulator test inside reactivecircus/android-emulator-runner and collects artifacts.
#   scripts/ci/emulator-run.sh <apk> <out-dir> <timeout-minutes> <scenario> [am-start extras...]
# For scenario "launch", passes when latest.log shows the game reached the title screen, and fails
# on a launcher error, a crash report, the game process ending, or the timeout. Other scenarios
# (P6 checks) pass when every "RESULT <name>" line logged by the CI hook is PASS.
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
adb install -r -g "$APK" 2>&1 | tee -a "$OUT/runner.txt"
adb logcat -c
adb logcat -v threadtime > "$OUT/logcat.txt" 2>&1 &
LOGCAT_PID=$!

adb shell am start -W -n "$PKG/dev.verdant.launcher.ci.CiActivity" --es scenario "$SCENARIO" "$@" | tee -a "$OUT/runner.txt"

ci_lines() { grep -a " VerdantCI: " "$OUT/logcat.txt" | sed 's/.* VerdantCI: //'; }
gamedir() { ci_lines | sed -n 's/^GAMEDIR //p' | tail -1 | tr -d '\r'; }

collect() {
  log "Collecting artifacts"
  adb exec-out screencap -p > "$OUT/screenshot.png" 2>/dev/null || true
  local gd; gd=$(gamedir)
  if [ -n "$gd" ]; then
    adb pull "$gd/logs/latest.log" "$OUT/latest.log" >/dev/null 2>&1 || true
    adb pull "$gd/crash-reports" "$OUT/crash-reports" >/dev/null 2>&1 || true
    adb shell "ls $gd/hs_err*.log" 2>/dev/null | tr -d '\r' | while read -r f; do adb pull "$f" "$OUT/" >/dev/null 2>&1; done
    adb pull "$gd/options.txt" "$OUT/options.txt" >/dev/null 2>&1 || true
  fi
  for d in /sdcard/Android/data/$PKG/files /data/data/$PKG/files; do
    adb pull "$d/logs" "$OUT/launcher-logs" >/dev/null 2>&1 || true
    adb pull "$d/ci/results.txt" "$OUT/results.txt" >/dev/null 2>&1 || true
  done
  kill "$LOGCAT_PID" 2>/dev/null || true
  ci_lines > "$OUT/ci.txt" || true
}

deadline=$(( $(date +%s) + TIMEOUT_MIN * 60 ))
seen_game=0; status=""
while [ "$(date +%s)" -lt "$deadline" ]; do
  sleep 10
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
    latest=$(adb shell "cat '$gd/logs/latest.log' 2>/dev/null" | tr -d '\r')
    if echo "$latest" | grep -qE "Sound engine started|Created: [0-9]+x[0-9]+x[0-9]+ minecraft:textures/atlas/(blocks|gui)"; then
      log "Title screen reached: $(echo "$latest" | grep -E 'Sound engine started|Created: ' | head -1)"
      status=pass; sleep 20; break
    fi
    if [ "$(adb shell "ls '$gd/crash-reports' 2>/dev/null | wc -l" | tr -d '\r ')" != "0" ]; then log "Crash report written"; status=fail; break; fi
  fi
  if adb shell pidof "$PKG:game" >/dev/null 2>&1; then seen_game=1
  elif [ "$seen_game" = 1 ]; then log "The game process ended before the title screen"; status=fail; break; fi
  echo "$lines" | tail -1 | sed 's/^/  last: /'
done
[ -n "$status" ] || { log "Timed out after $TIMEOUT_MIN minutes"; status=timeout; }
collect
echo "$status" > "$OUT/status.txt"
log "STATUS: $status"
[ "$status" = pass ]
