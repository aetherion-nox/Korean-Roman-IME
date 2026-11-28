#!/usr/bin/env python3
"""Extract offline Mandarin readings and simplified variants from Unicode Unihan 17.0."""
import collections
import re
import sys
import unicodedata
import zipfile
from pathlib import Path

PROPERTIES = ("kMandarin", "kTGHZ2013", "kXHC1983", "kHanyuPinlu", "kHanyuPinyin")
SPLIT = re.compile(r"[ ,]")
PINYIN = re.compile(r"[a-z]+")


def unihan_rows(archive, member):
    for row in archive.read(member).decode("utf-8").splitlines():
        if row.startswith("U+"):
            yield row.split("\t", 2)


def normalize(reading):
    lowered = unicodedata.normalize("NFC", reading.lower())
    lowered = lowered.translate(str.maketrans("üǖǘǚǜ", "vvvvv"))
    return "".join(c for c in unicodedata.normalize("NFD", lowered)
                   if unicodedata.category(c) != "Mn")


def main(source, destination):
    readings = collections.defaultdict(lambda: collections.defaultdict(list))
    variants = collections.defaultdict(list)
    with zipfile.ZipFile(source) as archive:
        for code, prop, values in unihan_rows(archive, "Unihan_Readings.txt"):
            if prop not in PROPERTIES:
                continue
            for field in values.split():
                field = re.sub(r"\(\d+\)$", "", field).split(":")[-1]
                for item in SPLIT.split(field):
                    item = normalize(item)
                    if PINYIN.fullmatch(item):
                        readings[code][prop].append(item)
        for code, prop, values in unihan_rows(archive, "Unihan_Variants.txt"):
            if prop in ("kSimplifiedVariant", "kTraditionalVariant"):
                variants[code].extend(v.split("<")[0][2:] for v in values.split())

    with Path(destination).open("w", encoding="ascii", newline="\n") as out:
        for code in sorted(readings.keys() | variants.keys(), key=lambda c: int(c[2:], 16)):
            ordered = dict.fromkeys(reading for prop in PROPERTIES
                                    for reading in readings[code].get(prop, []))
            print(code[2:], ",".join(ordered), ",".join(v for v in dict.fromkeys(variants.get(code, [])) if v != code[2:]),
                  sep="\t", file=out)


if __name__ == "__main__":
    main(*sys.argv[1:])
