#!/usr/bin/env bash
# Creates the debug.keystore that app/build.gradle.kts's "debugConfig" signing config expects.
# CI does the same in .github/workflows/android.yml; run this once after a fresh checkout.
set -euo pipefail
ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT_DIR"
if [ -f debug.keystore ]; then
    echo "debug.keystore already exists."
elif [ -f debug.keystore.base64 ]; then
    # Decode to a temp file first so a bad base64 file can't leave a broken debug.keystore behind.
    tmp="$(mktemp debug.keystore.XXXXXX)"
    if base64 -d debug.keystore.base64 > "$tmp"; then
        mv "$tmp" debug.keystore
    else
        rm -f "$tmp"
        echo "debug.keystore.base64 could not be decoded." >&2
        exit 1
    fi
    echo "Restored debug.keystore from debug.keystore.base64."
else
    keytool -genkeypair -v -keystore debug.keystore -storepass android -alias androiddebugkey \
        -keypass android -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Android Debug,O=Android,C=US"
fi
