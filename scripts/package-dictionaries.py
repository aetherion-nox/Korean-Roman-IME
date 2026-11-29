#!/usr/bin/env python3
"""Assemble a deterministic APK from its compiled app and pinned data assets."""
import argparse
from pathlib import Path
import shutil
from zipfile import ZipFile, ZipInfo, ZIP_STORED
from dictionary_version import manifest

SIGNATURE_SUFFIXES = (".SF", ".RSA", ".DSA", ".EC")


def signature(name):
    upper = name.upper()
    return upper.startswith("META-INF/") and (
        upper == "META-INF/MANIFEST.MF" or upper.endswith(SIGNATURE_SUFFIXES)
    )


def add(output, name, read):
    info = ZipInfo(name)
    info.compress_type = ZIP_STORED
    info.external_attr = 0o644 << 16
    with output.open(info, "w") as out:
        shutil.copyfileobj(read, out, 1024 * 1024)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("base", type=Path)
    parser.add_argument("hanja", type=Path)
    parser.add_argument("readings", type=Path)
    parser.add_argument("destination", type=Path)
    args = parser.parse_args()
    root = Path(__file__).resolve().parents[1]
    assets = {
        "assets/OpenCC-LICENSE.txt": root / "third_party/OpenCC-LICENSE.txt",
        "assets/engine.version": root / "engine/VERSION",
    }
    if str(args.hanja) != "-":
        assets["assets/builtin-hanja.zip"] = args.hanja
    for name in ("japanese-exact.tsv", "japanese-folded.tsv"):
        assets["assets/" + name] = args.readings / name
    with ZipFile(args.base) as base, ZipFile(args.destination, "w") as output:
        for name in sorted(base.namelist()):
            if not name.endswith("/") and name not in assets and not signature(name):
                with base.open(name) as read:
                    add(output, name, read)
        output.writestr("assets/dictionary-release.version",
                        manifest(None if str(args.hanja) == "-" else args.hanja, args.readings))
        for name, source in sorted(assets.items()):
            with source.open("rb") as read:
                add(output, name, read)


if __name__ == "__main__":
    main()
