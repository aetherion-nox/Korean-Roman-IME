#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 4 ]; then
    echo "Usage: $0 INPUT_APK OUTPUT_APK KEYSTORE PASSWORD_FILE" >&2
    exit 2
fi

sdk_root=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
signer="$sdk_root/build-tools/35.0.0/apksigner"
expected=0688922a2916214cf5808430fa15182c0105ab6c2b053f21fa82319aea585337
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
