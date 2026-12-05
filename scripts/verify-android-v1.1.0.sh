#!/usr/bin/env bash
set -euo pipefail

version=${RELEASE_TAG:?}
[[ "$version" == v1.1.0 ]]
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}
pkg=io.github.aetherionnox.koreanroman
build_tools="$sdk/build-tools/35.0.0"
with="dist/Korean-Roman-IME-$version-with-dictionary.apk"
small="dist/Korean-Roman-IME-$version-without-dictionary.apk"
for apk in "$with" "$small"; do
  "$build_tools/apksigner" verify --print-certs "$apk" |
    grep -F 'certificate SHA-256 digest: 0688922a2916214cf5808430fa15182c0105ab6c2b053f21fa82319aea585337'
  "$build_tools/aapt" dump badging "$apk" | sed -n '1p' |
    grep -F "package: name='$pkg' versionCode='43' versionName='1.1.0'"
done
python3 - "$with" "$small" <<'PY'
import hashlib, sys
from zipfile import ZipFile
entry = "assets/builtin-hanja.zip"
with ZipFile(sys.argv[1]) as bundled, ZipFile(sys.argv[2]) as small:
    with bundled.open(entry) as stream:
        assert hashlib.file_digest(stream, "sha256").hexdigest() == "d41b9ac1fb9119d9fe5cd2db7c7e6bf77a4563240e75c2f5ea0ccf85c490fb6d"
    assert entry not in small.namelist()
    for asset in ("japanese-exact.tsv", "japanese-folded.tsv"):
        assert bundled.read("assets/" + asset) == small.read("assets/" + asset)
PY

old="$RUNNER_TEMP/android-upgrade-v1.0.27.apk"
curl -fsSL --retry 3 -o "$old" \
  'https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/v1.0.27/Korean-Roman-IME-v1.0.27-with-dictionary.apk'
echo "545859f5b59247093b3263e0aa8d89f6872619be6ab14adab25aed3916a44ed5  $old" | sha256sum -c -
tools=$(find "$sdk/cmdline-tools" -path '*/bin/sdkmanager' | sort -V | tail -n 1)
export ANDROID_USER_HOME="$RUNNER_TEMP/ime-release-avd-user"
export ANDROID_EMULATOR_HOME="$ANDROID_USER_HOME"
export ANDROID_AVD_HOME="$ANDROID_USER_HOME/avd"
export PATH="$sdk/platform-tools:$PATH"
mkdir -p "$ANDROID_AVD_HOME"
sudo chmod a+rw /dev/kvm
"$tools" 'system-images;android-34;google_apis;x86_64' 'emulator' 'platform-tools'
echo no | "$(dirname "$tools")/avdmanager" create avd --force --name ime-release-upgrade \
  --path "$ANDROID_AVD_HOME/ime-release-upgrade.avd" --package 'system-images;android-34;google_apis;x86_64'
"$sdk/emulator/emulator" -avd ime-release-upgrade -no-window -no-audio -no-boot-anim -no-snapshot \
  -gpu swiftshader_indirect -accel on > "$RUNNER_TEMP/android-release-emulator.log" 2>&1 &
pid=$!
trap 'tail -30 "$RUNNER_TEMP/android-release-emulator.log" || true; kill "$pid" 2>/dev/null || true' EXIT
for _ in $(seq 1 100); do
  kill -0 "$pid"
  if [[ "$(timeout 3s adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then break; fi
  sleep 2
done
[[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
adb install "$old"
adb shell ime enable "$pkg/.ime.RomanImeService"
adb shell ime set "$pkg/.ime.RomanImeService"
adb install -r "$with"
adb shell dumpsys package "$pkg" | grep -F 'versionName=1.1.0'
adb shell settings get secure default_input_method | grep -Fx "$pkg/.ime.RomanImeService"
adb install -r "$small"
adb shell dumpsys package "$pkg" | grep -F 'versionName=1.1.0'
echo 'ANDROID UPGRADE PASS: signed v1.0.27 -> signed v1.1.0, both flavors; IME selection retained'
