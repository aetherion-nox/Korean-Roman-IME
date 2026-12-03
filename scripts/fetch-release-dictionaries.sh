#!/usr/bin/env bash
set -euo pipefail

output=${1:?Usage: bash scripts/fetch-release-dictionaries.sh OUTPUT_DIRECTORY}
mkdir -p "$output"
if ! curl -fsSL --retry 3 -o "$output/hanja_dict.zip" \
  'https://github.com/aetherion-nox/Korean-Annotator/releases/download/web-v2.0.2/hanja_dict.zip'; then
  if [[ "${KOREAN_IME_CI_APK_DICTIONARY_FALLBACK:-0}" != 1 ]]; then
    echo 'Pinned Hanja dictionary could not be downloaded from Korean-Annotator.' >&2
    exit 1
  fi
  # CI only: the previous public APK embeds the exact pinned ZIP. Extract just
  # that entry and verify its bytes below, using the same hash as official builds.
  apk=$(mktemp)
  trap 'rm -f "$apk"' EXIT
  curl -fsSL --retry 3 -o "$apk" \
    'https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/v1.0.27/Korean-Roman-IME-v1.0.27-with-dictionary.apk'
  python3 - "$apk" "$output/hanja_dict.zip" <<'PYTHON'
from pathlib import Path
import shutil
import sys
from zipfile import ZipFile
with ZipFile(sys.argv[1]) as apk, apk.open('assets/builtin-hanja.zip') as source:
    with Path(sys.argv[2]).open('wb') as destination:
        shutil.copyfileobj(source, destination)
PYTHON
fi
curl -fsSL --retry 3 -o "$output/jmdict.tgz" \
  'https://github.com/scriptin/jmdict-simplified/releases/download/3.6.2%2B20261123231529/jmdict-eng-3.6.2%2B20261123231529.json.tgz'
(
  cd "$output"
  sha256sum -c <<'HASHES'
d41b9ac1fb9119d9fe5cd2db7c7e6bf77a4563240e75c2f5ea0ccf85c490fb6d  hanja_dict.zip
fbeabd2f9dce8d5b2c831e1ee6f859f8f200dd6c96d7a16f0f0004dd5bc9c786  jmdict.tgz
HASHES
)
python3 "$(dirname "$0")/build-japanese-readings.py" "$output/jmdict.tgz" "$output/japanese"
