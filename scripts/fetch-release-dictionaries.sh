#!/usr/bin/env bash
set -euo pipefail

output=${1:?Usage: bash scripts/fetch-release-dictionaries.sh OUTPUT_DIRECTORY}
mkdir -p "$output"
curl -fsSL --retry 3 -o "$output/hanja_dict.zip" \
  'https://github.com/aetherion-nox/korean-web-annotator/releases/download/v1.1.24/hanja_dict.zip'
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
