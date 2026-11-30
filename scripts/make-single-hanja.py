#!/usr/bin/env python3
"""Generate the standalone Hanja table from the two existing Unihan assets."""
from collections import defaultdict
from pathlib import Path


def main():
    assets = Path(__file__).resolve().parents[1] / "app/src/main/assets"
    korean = {}
    for line in (assets / "unihan-korean.tsv").read_text(encoding="utf-8").splitlines():
        code, readings = line.split("\t")
        korean[int(code, 16)] = readings

    rows = defaultdict(list)
    for line in (assets / "unihan-pinyin.tsv").read_text(encoding="ascii").splitlines():
        code, readings, variants = line.split("\t")
        if not readings:
            continue
        cp = int(code, 16)
        gb = chr(cp).encode("gb2312", errors="replace")
        # Limit the fallback to the commonly used level-one characters.
        if len(gb) != 2 or not 0xB0 <= gb[0] <= 0xD7:
            continue
        primary = readings.split(",", 1)[0]
        for char in [cp] + [int(variant, 16) for variant in variants.split(",") if variant]:
            for reading in korean.get(char, ""):
                if "가" <= reading <= "힣":
                    rows[primary].append((gb, chr(char) + reading))

    with (assets / "unihan-pinyin-single.tsv").open("w", encoding="utf-8", newline="\n") as out:
        for key, readings in sorted(rows.items()):
            pairs = dict.fromkeys(pair for _, pair in sorted(readings, key=lambda item: item[0]))
            print(key, " ".join(list(pairs)[:12]), sep="\t", file=out)


if __name__ == "__main__":
    main()
