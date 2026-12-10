#!/usr/bin/env python3
"""Stage the x64 TSF installer using the same assets as the Android APK."""
import argparse
from pathlib import Path
import shutil
from dictionary_version import manifest

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    for option in ("native", "native32", "desktop", "runtime", "hanja", "readings", "stage"):
        parser.add_argument(f"--{option}", type=Path, required=True)
    args = parser.parse_args()
    source = Path(__file__).resolve().parents[1]
    args.stage.mkdir(parents=True, exist_ok=True)
    for name in ("KoreanRomanTIP.dll", "KoreanRomanSettings.exe", "KoreanRomanSearchBroker.exe"):
        shutil.copy2(args.native / name, args.stage)
    (args.stage / "x86").mkdir(exist_ok=True)
    shutil.copy2(args.native32 / "KoreanRomanTIP.dll", args.stage / "x86" / "KoreanRomanTIP.dll")
    shutil.copytree(args.desktop / "lib", args.stage / "engine" / "lib", dirs_exist_ok=True)
    shutil.copytree(args.runtime, args.stage / "runtime", dirs_exist_ok=True)
    assets = args.stage / "assets"
    assets.mkdir(exist_ok=True)
    shutil.copy2(source / "windows/ime.png", assets / "ime.png")
    shutil.copy2(args.hanja, assets / "builtin-hanja.zip")
    for name in ("japanese-exact.tsv", "japanese-folded.tsv"):
        shutil.copy2(args.readings / name, assets / name)
    for file in (source / "app/src/main/assets").iterdir():
        if file.name.startswith(("unihan-", "UNICODE-", "EDRDG-")):
            shutil.copy2(file, assets / file.name)
    shutil.copy2(source / "third_party/OpenCC-LICENSE.txt", assets)
    shutil.copy2(source / "engine/VERSION", assets / "engine.version")
    license_dir = args.stage / "licenses" / "libIME2"
    license_dir.mkdir(parents=True, exist_ok=True)
    for name in ("LICENSE.txt", "README.KoreanRomanIME.md"):
        shutil.copy2(source / "windows/third_party/libIME2" / name, license_dir)
    (assets / "dictionary-release.version").write_text(manifest(args.hanja, args.readings), encoding="ascii")

if __name__ == "__main__":
    main()
