#!/usr/bin/env bash
# Checks that R8 kept every launcher-side class the native libraries reach by name:
# FindClass strings and exported Java_* functions in lib/arm64-v8a/*.so must name classes that
# exist in the APK's dex files. Classes that live in the game's own JVM (LWJGL, AWT, the JRE,
# Caciocavallo) are not in the dex and are skipped.
# Usage: scripts/check-jni-classes.sh path/to/app.apk
set -euo pipefail
apk="${1:?usage: $0 app.apk}"
sdk="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
dexdump="$(ls -d "$sdk"/build-tools/*/dexdump 2>/dev/null | sort -V | tail -1 || true)"
nm="$(ls "$sdk"/ndk/*/toolchains/llvm/prebuilt/linux-x86_64/bin/llvm-nm 2>/dev/null | sort -V | tail -1 || true)"
[ -x "$dexdump" ] || { echo "dexdump not found under $sdk/build-tools" >&2; exit 2; }

work="$(mktemp -d)"; trap 'rm -rf "$work"' EXIT
unzip -q "$apk" 'classes*.dex' 'lib/arm64-v8a/*' -d "$work"

for d in "$work"/classes*.dex; do
  "$dexdump" "$d" 2>/dev/null | sed -nE "s/^  Class descriptor  : 'L([^;]+);'/\1/p"
done | sort -u > "$work/dex.txt"

# Packages that belong to the launcher process (not the game JVM).
ours='^(org/libsdl/|org/lwjgl/glfw/CallbackBridge|com/movtery/|com/oracle/dalvik/|net/kdt/|dev/verdant/|top/fifthlight/)'

{
  for so in "$work"/lib/arm64-v8a/*.so; do
    strings -n 6 "$so" | grep -oE '(org/libsdl|org/lwjgl/glfw|com/movtery|com/oracle/dalvik|net/kdt|dev/verdant|top/fifthlight)[A-Za-z0-9_/$]*' || true
    if [ -n "$nm" ]; then
      "$nm" -D --defined-only "$so" 2>/dev/null | awk '{print $3}' | grep '^Java_' \
        | sed -E 's/^Java_//; s/__.*$//; s/_[^_]+$//; s/_1/\x01/g; s/_/\//g; s/\x01/_/g' || true
    fi
  done
} | grep -E "$ours" | sort -u > "$work/jni.txt"

missing=0
while read -r cls; do
  if ! grep -qx "$cls" "$work/dex.txt"; then echo "Missing from dex: $cls"; missing=1; fi
done < "$work/jni.txt"
echo "Checked $(wc -l < "$work/jni.txt") JNI-bound classes against $(wc -l < "$work/dex.txt") dex classes."
exit $missing
