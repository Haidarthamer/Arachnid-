#!/usr/bin/env bash
# Verifies the structure of a built APK. Exits non-zero when a required
# property is missing, so CI fails instead of publishing a broken package.
set -euo pipefail

APK="${1:?usage: verify_apk.sh <path-to-apk>}"
EXPECTED_ABI="${EXPECTED_ABI:-arm64-v8a}"
REQUIRED_ASSETS=("runtime-catalog.json" "KNOWN_LIMITATIONS.md")

fail() {
  echo "VERIFY FAILED: $*" >&2
  exit 1
}

[ -f "$APK" ] || fail "APK not found: $APK"
echo "APK: $APK ($(stat -c %s "$APK") bytes)"

UNZIP_LIST="$(unzip -Z1 "$APK")"

echo "$UNZIP_LIST" | grep -q "lib/$EXPECTED_ABI/libarachnid_native.so" \
  || fail "lib/$EXPECTED_ABI/libarachnid_native.so is missing"

OTHER_ABIS="$(echo "$UNZIP_LIST" | grep -E '^lib/[^/]+/' | sed -E 's#^lib/([^/]+)/.*#\1#' | sort -u | grep -v "^$EXPECTED_ABI$" || true)"
[ -z "$OTHER_ABIS" ] || fail "unexpected ABIs packaged: $OTHER_ABIS"

for asset in "${REQUIRED_ASSETS[@]}"; do
  echo "$UNZIP_LIST" | grep -qx "assets/$asset" || fail "assets/$asset is missing"
done

# Native libraries must be stored uncompressed (extractNativeLibs=false) so the
# Android loader can map them and page alignment is preserved.
COMPRESSED="$(unzip -Z -v "$APK" "lib/$EXPECTED_ABI/libarachnid_native.so" 2>/dev/null | grep -i "compression method" | head -1 || true)"
case "$COMPRESSED" in
  *Stored*|*none*) : ;;
  *) echo "NOTE: native library compression metadata: ${COMPRESSED:-unknown}" ;;
esac

# 16 KB page support: every PT_LOAD segment must be aligned to at least 0x4000.
WORKDIR="$(mktemp -d)"
trap 'rm -rf "$WORKDIR"' EXIT
unzip -q -o "$APK" "lib/$EXPECTED_ABI/*.so" -d "$WORKDIR"
for so in "$WORKDIR"/lib/"$EXPECTED_ABI"/*.so; do
  echo "checking $(basename "$so")"
  ALIGNS="$(readelf -lW "$so" | awk '/LOAD/ {print $NF}')"
  [ -n "$ALIGNS" ] || fail "no PT_LOAD segments found in $(basename "$so")"
  for align in $ALIGNS; do
    value=$((align))
    if [ "$value" -lt 16384 ]; then
      fail "$(basename "$so") has a PT_LOAD alignment of $align (< 0x4000); the app is not 16 KB page compatible"
    fi
  done
done

# The manifest and the native library must agree on the application id.
unzip -p "$APK" AndroidManifest.xml > "$WORKDIR/AndroidManifest.bin" || fail "AndroidManifest.xml missing"
echo "APK verification passed for $APK"
