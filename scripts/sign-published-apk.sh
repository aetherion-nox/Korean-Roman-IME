#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 4 ]; then
    echo "Usage: $0 INPUT_APK OUTPUT_APK KEYSTORE PASSWORD_FILE" >&2
    exit 2
fi

sdk_root=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
signer="$sdk_root/build-tools/35.0.0/apksigner"
expected=015d1b1617ad05efbc0cc3c2d8b9bc922790581ac712a8c55c577eadcedfa983
if [ "$1" = "$2" ]; then
    echo "Provide a separate output APK path." >&2
    exit 2
fi
temporary=$(mktemp -d)
trap 'rm -rf "$temporary"' EXIT
"$signer" sign --ks "$3" --ks-key-alias korean-roman-ime \
    --ks-pass "file:$4" --out "$temporary/signed.apk" "$1"

cert=$("$signer" verify --print-certs "$temporary/signed.apk" |
    awk '/certificate SHA-256 digest:/ {print $NF}')
if [ "$cert" != "$expected" ]; then
    echo "The APK does not use the pinned publication certificate." >&2
    exit 1
fi
mv -- "$temporary/signed.apk" "$2"
