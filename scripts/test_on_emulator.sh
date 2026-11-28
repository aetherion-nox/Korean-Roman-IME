#!/usr/bin/env bash
set -euo pipefail

cd "$(dirname "$0")/.."
package=io.github.aetherionnox.koreanroman
runner="$package.test/androidx.test.runner.AndroidJUnitRunner"
apk=app/build/outputs/apk
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ]]; then
    printf '%s\n' 'Select an Android test emulator using ANDROID_SERIAL.'
    exit 1
fi

./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r "$apk/debug/app-debug.apk"
adb install -r "$apk/androidTest/debug/app-debug-androidTest.apk"
adb shell ime enable "$package/.ime.RomanImeService"
adb shell ime set "$package/.ime.RomanImeService"
adb shell cmd connectivity airplane-mode enable
adb shell svc wifi disable
adb shell svc data disable

run_tests() {
    local output
    output=$(adb shell am instrument -w "$@" "$runner")
    printf '%s\n' "$output"
    [[ "$output" == *"OK ("* ]] && [[ "$output" != *"FAILURES"* ]]
}

run_tests -e class "$package.KeyboardOnDeviceTest,$package.ime.RubyOnDeviceTest"
run_tests -e class "$package.KeyboardPositionOnDeviceTest"
run_tests -e class "$package.DictionaryOnDeviceTest#zipRoundTripPinyinLoanSensesAndNativeMetadata,$package.DictionaryOnDeviceTest#sqliteMadeByUpstreamAndReplacementAreAtomic"
picker_file="KoreanImePickerTest-$(date +%s)-$$.zip"
picker_path="/sdcard/Download/$picker_file"
adb shell mkdir -p /sdcard/Download
adb push app/src/androidTest/assets/dictionary-test.zip "$picker_path"
run_tests -e class "$package.SettingsOnDeviceTest" -e pickerFile "$picker_file"
adb shell rm "$picker_path"

if (( $# > 0 )); then
    adb shell "run-as $package mkdir -p files"
    for file in "$@"; do
        name=full-source.dic
        adb shell -T "run-as $package sh -c 'cat > files/$name'" < "$file"
        run_tests -e class "$package.DictionaryOnDeviceTest#fullPublishedInputs" -e fullFile "$name"
    done
fi
