#!/usr/bin/env python3
"""Emit the shared data revision from the exact packaged dictionary files."""
from pathlib import Path
import hashlib
import sys

def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()

def manifest(hanja, readings):
    entries = {
        "hanja": digest(hanja) if hanja is not None else "-",
        "japanese-exact": digest(readings / "japanese-exact.tsv"),
        "japanese-folded": digest(readings / "japanese-folded.tsv"),
    }
    return "".join(f"{name}={value}\n" for name, value in entries.items())

if __name__ == "__main__":
    hanja, readings = sys.argv[1:]
    print(manifest(None if hanja == "-" else Path(hanja), Path(readings)), end="")
