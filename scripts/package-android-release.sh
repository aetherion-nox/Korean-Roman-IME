#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 5 ]; then
    echo "Usage: $0 COMPILED_APK DICTIONARY_DIRECTORY SIGNING_DIRECTORY OUTPUT_DIRECTORY VERSION" >&2
    exit 2
fi

sdk_root=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
zipalign="$sdk_root/build-tools/35.0.0/zipalign"
project=$(cd "$(dirname "$0")/.." && pwd)
base=$1
dictionaries=$2
keys=$3
output=$4
version=$5
[ "$(cat "$keys/alias.txt")" = korean-roman-ime ]
mkdir -p "$output"
temporary=$(mktemp -d)
trap 'rm -rf "$temporary"' EXIT

for flavor in with-dictionary without-dictionary; do
    hanja=-
    if [ "$flavor" = with-dictionary ]; then
        hanja="$dictionaries/hanja_dict.zip"
    fi
    python3 "$project/scripts/package-dictionaries.py" "$base" "$hanja" \
        "$dictionaries/japanese" "$temporary/unaligned.apk"
    "$zipalign" -P 16 -f 4 "$temporary/unaligned.apk" "$temporary/aligned.apk"
    bash "$project/scripts/sign-published-apk.sh" "$temporary/aligned.apk" \
        "$output/Korean-Roman-IME-v$version-$flavor.apk" "$keys/keystore.p12" "$keys/password.txt"
done
