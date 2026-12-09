"""Stage a standalone preview without taking ownership of another IME."""
import argparse
from pathlib import Path
import shutil
import sys

root = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(root / "scripts"))
from dictionary_version import manifest


def stage(args):
    payload = args.stage
    payload.mkdir(parents=True, exist_ok=False)
    (payload / "x86").mkdir()
    for src, dst in (
        (args.upstream / "output/weaselx64.dll", "KoreanRomanWeaselTIP.dll"),
        (args.upstream / "output/weasel.dll", "x86/KoreanRomanWeaselTIP.dll"),
        (args.upstream / "output/WeaselServer.exe", "KoreanRomanWeaselServer.exe"),
        (args.native / "KoreanRomanWeaselSettings.exe", "KoreanRomanSettings.exe"),
        (args.native / "KoreanRomanWeaselStart.exe", "KoreanRomanWeaselStart.exe"),
        (root / "windows/ime.ico", "ime.ico"),
        (root / "LICENSE", "LICENSE-Korean-Roman-IME.txt"),
        (args.upstream / "LICENSE.txt", "LICENSE-Weasel.txt"),
    ):
        shutil.copy2(src, payload / dst)

    shutil.copytree(args.desktop / "lib", payload / "engine/lib")
    shutil.copytree(args.runtime, payload / "runtime")
    assets = payload / "assets"
    assets.mkdir()
    shutil.copy2(root / "windows/ime.png", assets / "ime.png")
    shutil.copy2(args.hanja, assets / "builtin-hanja.zip")
    for name in ("japanese-exact.tsv", "japanese-folded.tsv"):
        shutil.copy2(args.readings / name, assets / name)
    for resource in (root / "app/src/main/assets").iterdir():
        if resource.name.startswith(("unihan-", "UNICODE-", "EDRDG-")):
            shutil.copy2(resource, assets)
    shutil.copy2(root / "third_party/OpenCC-LICENSE.txt", assets)
    shutil.copy2(root / "engine/VERSION", assets / "engine.version")
    (assets / "dictionary-release.version").write_text(manifest(args.hanja, args.readings), encoding="ascii")
    (payload / "THIRD-PARTY.txt").write_text(
        "Windows frontend based on Weasel 0.17.4, GPL-3.0.\n"
        "Upstream source: https://github.com/rime/weasel/tree/9cc96e20dc71b80876b12f689bb5863c76c2a7ed\n"
        "Adapter and build scripts: https://github.com/aetherion-nox/Korean-Roman-IME\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("upstream", "native", "desktop", "runtime", "hanja", "readings", "stage"):
        parser.add_argument(f"--{name}", type=Path, required=True)
    stage(parser.parse_args())
