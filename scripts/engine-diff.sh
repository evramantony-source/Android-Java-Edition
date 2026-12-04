#!/usr/bin/env bash
# Shows what changed upstream (Zalith Launcher 2) between two engine commits in every file
# Verdant Launcher builds from, copies or ports. Use it when bumping third_party/zalith.
#
#   scripts/engine-diff.sh <old-sha> <new-sha> [--stat]
#
# 1. Native code, prebuilt libraries and assets are built straight from the submodule:
#    the diff only needs review, not porting.
# 2. Vendored classes (engine/src/main/java/{com,org}/**) are copies. Unchanged copies are
#    re-synced automatically with --sync; copies we modified are listed for manual merge.
# 3. Ported files (engine/src/main/java/dev/verdant/**) name their upstream sources in their
#    header; the diff of those sources is shown so each change can be ported by hand.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
Z="$ROOT/third_party/zalith"
OLD="${1:?old sha}"; NEW="${2:?new sha}"; MODE="${3:-}"
git -C "$Z" cat-file -e "$OLD^{commit}" && git -C "$Z" cat-file -e "$NEW^{commit}"
APP=ZalithLauncher/src/main
DIFF=(git -C "$Z" --no-pager diff "$OLD" "$NEW")
[ "$MODE" = "--stat" ] && DIFF+=(--stat)

echo "== 1. Built from submodule (review) =="
"${DIFF[@]}" --stat -- "$APP/jni" "$APP/jniLibs" ZalithLauncher/libs "$APP/assets/runtimes" \
  "$APP/assets/app_runtime" "$APP/assets/components" "$APP/assets/game/options.txt" || true

echo; echo "== 2. Vendored copies =="
cd "$ROOT/engine/src/main/java"
find com org -type f | sort | while read -r f; do
  up="$APP/java/$f"
  [ "$f" = "com/movtery/inputmap/keycodes/LwjglGlfwKeycode.java" ] && up="InputMap/src/main/java/$f"
  if ! git -C "$Z" cat-file -e "$NEW:$up" 2>/dev/null; then
    git -C "$Z" cat-file -e "$OLD:$up" 2>/dev/null && echo "REMOVED UPSTREAM: $f" || echo "shim (no upstream): $f"
    continue
  fi
  if git -C "$Z" diff --quiet "$OLD" "$NEW" -- "$up"; then continue; fi
  if git -C "$Z" show "$OLD:$up" | cmp -s - "$f"; then
    if [ "$MODE" = "--sync" ]; then git -C "$Z" show "$NEW:$up" > "$f"; echo "synced: $f"; else echo "changed (unmodified copy, use --sync): $f"; fi
  else
    echo "changed (LOCALLY MODIFIED, merge by hand): $f"; "${DIFF[@]}" -- "$up" || true
  fi
done

echo; echo "== 3. Ported sources =="
"${DIFF[@]}" -- \
  "$APP/java/com/movtery/zalithlauncher/game/launch" \
  "$APP/java/com/movtery/zalithlauncher/game/renderer" \
  "$APP/java/com/movtery/zalithlauncher/game/multirt" \
  "$APP/java/com/movtery/zalithlauncher/components" \
  "$APP/java/com/movtery/zalithlauncher/path/PathManager.kt" \
  "$APP/java/com/movtery/zalithlauncher/path/LibPath.kt" \
  "$APP/java/com/movtery/zalithlauncher/game/version/download/_LibraryReplacement.kt" \
  ZalithLauncher/build.gradle.kts || true
