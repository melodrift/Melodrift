#!/usr/bin/env bash
set -euo pipefail

# Rebuilds, zipaligns (16 KiB for .so, 4-byte for other STORED entries), and signs decoded/.
# Expects:
#   - tools/apktool (e.g. Apktool v3.0.3)
#   - aapt2 and apksigner on PATH
#   - keystore/aura-release.jks, keystore/.kspass, keystore/.keypass (or override via env vars)

PROJ_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DECODED_DIR="${DECODED_DIR:-$PROJ_DIR/decoded}"
BUILD_DIR="${BUILD_DIR:-$PROJ_DIR/build}"
OUT_APK="${OUT_APK:-$PROJ_DIR/outputs/AURA.apk}"
KS_PATH="${KS_PATH:-$PROJ_DIR/keystore/aura-release.jks}"
KS_ALIAS="${KS_ALIAS:-aura-key}"
KS_PASS_FILE="${KS_PASS_FILE:-$PROJ_DIR/keystore/.kspass}"
KEY_PASS_FILE="${KEY_PASS_FILE:-$PROJ_DIR/keystore/.keypass}"

AAPT2_BIN="${AAPT2_BIN:-$(command -v aapt2)}"
UNSIGNED_APK="$BUILD_DIR/AURA-unsigned.apk"
ALIGNED_APK="$BUILD_DIR/AURA-aligned.apk"

if [ ! -d "$DECODED_DIR" ]; then
  echo "Missing decoded workspace at: $DECODED_DIR" >&2
  exit 1
fi
if [ ! -f "$KS_PATH" ] || [ ! -f "$KS_PASS_FILE" ] || [ ! -f "$KEY_PASS_FILE" ]; then
  echo "Missing local keystore or password files. Generate/supply your own keystore first." >&2
  exit 1
fi

mkdir -p "$BUILD_DIR" "$(dirname "$OUT_APK")"

"$PROJ_DIR/tools/apktool" b "$DECODED_DIR" -o "$UNSIGNED_APK" -p "$PROJ_DIR/framework" --aapt "$AAPT2_BIN"
python3 "$PROJ_DIR/scripts/zipalign_apk.py" "$UNSIGNED_APK" "$ALIGNED_APK"

apksigner sign \
  --ks "$KS_PATH" \
  --ks-key-alias "$KS_ALIAS" \
  --ks-pass "file:$KS_PASS_FILE" \
  --key-pass "file:$KEY_PASS_FILE" \
  --v4-signing-enabled false \
  --out "$OUT_APK" \
  "$ALIGNED_APK"

apksigner verify --verbose --print-certs "$OUT_APK"
python3 "$PROJ_DIR/scripts/zipalign_apk.py" --verify "$OUT_APK"
unzip -tq "$OUT_APK"
