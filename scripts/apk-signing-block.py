#!/usr/bin/env python3
"""Transfer only the public APK v2/v3 signing block for a reproducible release."""
import argparse
import hashlib
import shutil
import struct
from pathlib import Path

EOCD = b"PK\x05\x06"


def layout(apk):
    apk.seek(0, 2)
    size = apk.tell()
    apk.seek(max(0, size - 65557))
    base = apk.tell()
    tail = apk.read()
    offset = tail.rfind(EOCD)
    if offset < 0 or offset + 22 > len(tail):
        raise ValueError("Missing ZIP end record")
    directory = struct.unpack_from("<I", tail, offset + 16)[0]
    if directory >= base + offset:
        raise ValueError("Invalid central directory")
    return directory, base + offset


def copy_part(src, dst, size):
    while size:
        block = src.read(min(size, 1024 * 1024))
        if not block:
            raise ValueError("Truncated APK")
        dst.write(block)
        size -= len(block)


def patch(unsigned, block, output):
    with unsigned.open("rb") as src, output.open("wb") as dst:
        directory, end = layout(src)
        src.seek(0)
        copy_part(src, dst, directory)
        dst.write(block)
        copy_part(src, dst, end + 16 - directory)
        src.seek(4, 1)
        dst.write(struct.pack("<I", directory + len(block)))
        shutil.copyfileobj(src, dst)


def digest(path):
    check = hashlib.sha256()
    with path.open("rb") as src:
        for block in iter(lambda: src.read(1024 * 1024), b""):
            check.update(block)
    return check.hexdigest()


def main():
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest="command", required=True)
    for action in ("extract", "apply"):
        sub = commands.add_parser(action)
        sub.add_argument("unsigned", type=Path)
        sub.add_argument("block", type=Path)
        sub.add_argument("apk", type=Path)
    args = parser.parse_args()
    if args.command == "apply":
        patch(args.unsigned, args.block.read_bytes(), args.apk)
        return
    with args.unsigned.open("rb") as src, args.apk.open("rb") as signed:
        original, _ = layout(src)
        directory, _ = layout(signed)
        if directory <= original or directory - original > 1024 * 1024:
            raise ValueError("Unexpected signed directory offset")
        signed.seek(original)
        block = signed.read(directory - original)
        if not block.endswith(b"APK Sig Block 42"):
            raise ValueError("Missing APK signing block")
    import tempfile
    with tempfile.TemporaryDirectory() as folder:
        copy = Path(folder) / "verified.apk"
        patch(args.unsigned, block, copy)
        if digest(copy) != digest(args.apk):
            raise ValueError("Signing changed bytes beyond the ZIP directory pointer and signing block")
    args.block.write_bytes(block)


if __name__ == "__main__":
    main()
