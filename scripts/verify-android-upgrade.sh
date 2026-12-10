#!/usr/bin/env bash
set -euo pipefail

version=${RELEASE_TAG:?}
case "$version" in
  v2.0.0)
    previous_version=v2.0.0-beta.1
    previous_hash=b2cbda99a75c3261a6df83b088764c4a8f7e3b1c849e5a9b3712cb5102b94549
    version_code=53 ;;
  v2.0.0-beta.1)
    previous_version=v1.2.2
    previous_hash=cf8343fea9f4e043a28bddbf06bb8828226ba3901066be3d4c2288aa0c6d3117
    version_code=52 ;;
  v1.2.2)
    previous_version=v1.2.2-beta.3
    previous_hash=877493e12095b87b245292998108e92545a08ea1584d0479dd4da87efb83eeda
    version_code=49 ;;
  v1.2.2-beta.3)
    previous_version=v1.2.2-beta.2
    previous_hash=0191913b5a669d13f0521ad4a90941f95a56cacc6e553f36f01ff91e117c7dd2
    version_code=48 ;;
  v1.2.2-beta.2)
    previous_version=v1.2.2-beta.1
    previous_hash=24b247f614dd26cb34759f19788cee2918db43007a08945bfe9bef7d5e1a4223
    version_code=47 ;;
  v1.2.2-beta.1)
    previous_version=v1.2.1
    previous_hash=0426e3be1f9413d307ea5b4d1e17a9480ce6de851d5c8755e90af8b3f63193e9
    version_code=46 ;;
  v1.2.1)
    previous_version=v1.2.0
    previous_hash=3d81484ad70a3366a1a5545c01c42b4c8543008d6490487014f04e97dabc436f
    version_code=45 ;;
  v1.2.0)
    previous_version=v1.1.0
    previous_hash=ee6bec1d925154547c4d264c1d25d9d56827ffd6fb4f06f059dbfcb263b5aa3a
    version_code=44 ;;
  v1.1.0)
    previous_version=v1.0.27
    previous_hash=545859f5b59247093b3263e0aa8d89f6872619be6ab14adab25aed3916a44ed5
    version_code=43 ;;
  *) echo "No upgrade fixture configured for $version" >&2; exit 2 ;;
esac
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?}}
pkg=io.github.aetherionnox.koreanroman
build_tools="$sdk/build-tools/35.0.0"
with="dist/Korean-Roman-IME-$version-with-dictionary.apk"
small="dist/Korean-Roman-IME-$version-without-dictionary.apk"
for apk in "$with" "$small"; do
  "$build_tools/apksigner" verify --print-certs "$apk" |
    grep -F 'certificate SHA-256 digest: 0688922a2916214cf5808430fa15182c0105ab6c2b053f21fa82319aea585337'
  "$build_tools/aapt" dump badging "$apk" | sed -n '1p' |
    grep -F "package: name='$pkg' versionCode='$version_code' versionName='${version#v}'"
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

old="$RUNNER_TEMP/android-upgrade-$previous_version.apk"
curl -fsSL --retry 3 -o "$old" \
  "https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/$previous_version/Korean-Roman-IME-$previous_version-with-dictionary.apk"
echo "$previous_hash  $old" | sha256sum -c -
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
adb shell input keyevent 82
if [[ "$version" == v1.2.2 ]]; then
  stable_old="$RUNNER_TEMP/android-upgrade-v1.2.1.apk"
  curl -fsSL --retry 3 -o "$stable_old" \
    "https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/v1.2.1/Korean-Roman-IME-v1.2.1-with-dictionary.apk"
  echo "0426e3be1f9413d307ea5b4d1e17a9480ce6de851d5c8755e90af8b3f63193e9  $stable_old" | sha256sum -c -
fi

verify_upgrade_from() {
  local old="$1" previous_version="$2"
  adb install "$old"
  user_id=$(adb shell am get-current-user | tr -d '\r')
  service="$pkg/.ime.RomanImeService"
  # Explicitly open newly installed applications before querying the IME list:
  # Android can defer reporting components from a previously unlaunched package.
  adb shell am start -W --user "$user_id" -n "$pkg/.SettingsActivity"
  registered=0
  for _ in $(seq 1 40); do
    if adb shell ime list -a -s --user "$user_id" | tr -d '\r' | grep -Fx "$service"; then registered=1; break; fi
    sleep 1
  done
  if [[ "$registered" != 1 ]]; then
    adb shell ime list -a -s --user "$user_id"
    echo "Installed $previous_version IME did not register for Android user $user_id" >&2
    exit 1
  fi
  adb shell ime enable --user "$user_id" "$service"
  adb shell ime set --user "$user_id" "$service"
  selected() {
    adb shell settings --user "$user_id" get secure default_input_method | tr -d '\r'
  }
  [[ "$(selected)" == "$service" ]]
  adb install -r "$with"
  adb shell dumpsys package "$pkg" | grep -F "versionName=${version#v}"
  # Give Android's package-added broadcast time to finish handling the upgrade.
  for _ in $(seq 1 15); do
    if [[ "$(selected)" == "$service" ]]; then break; fi
    sleep 1
  done
  [[ "$(selected)" == "$service" ]]
  adb install -r "$small"
  adb shell dumpsys package "$pkg" | grep -F "versionName=${version#v}"
  for _ in $(seq 1 15); do
    if [[ "$(selected)" == "$service" ]]; then break; fi
    sleep 1
  done
  [[ "$(selected)" == "$service" ]]
  echo "ANDROID UPGRADE PASS: signed $previous_version -> signed $version, both flavors; IME selection retained"
}

verify_upgrade_from "$old" "$previous_version"
if [[ "$version" == v1.2.2 ]]; then
  adb uninstall "$pkg"
  verify_upgrade_from "$stable_old" v1.2.1
fi

if [[ "$version" == v2.0.0 ]]; then
  stable_old="$RUNNER_TEMP/android-upgrade-v1.2.2.apk"
  curl -fsSL --retry 3 -o "$stable_old" \
    'https://github.com/aetherion-nox/Korean-Roman-IME/releases/download/v1.2.2/Korean-Roman-IME-v1.2.2-with-dictionary.apk'
  echo "cf8343fea9f4e043a28bddbf06bb8828226ba3901066be3d4c2288aa0c6d3117  $stable_old" | sha256sum -c -
  adb uninstall "$pkg"
  verify_upgrade_from "$stable_old" v1.2.2
fi
