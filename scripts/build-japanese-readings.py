#!/usr/bin/env python3
"""Compile the kanji/kana pairs in a pinned JMdict Simplified archive."""
import argparse
import unicodedata
import json
import re
import tarfile
from pathlib import Path

ROWS = {
    "あいうえお": "a i u e o", "かきくけこ": "ka ki ku ke ko",
    "さしすせそ": "sa shi su se so", "たちつてと": "ta chi tsu te to",
    "なにぬねの": "na ni nu ne no", "はひふへほ": "ha hi fu he ho",
    "まみむめも": "ma mi mu me mo", "やゆよ": "ya yu yo",
    "らりるれろ": "ra ri ru re ro", "わゐゑをん": "wa wi we wo n",
    "がぎぐげご": "ga gi gu ge go", "ざじずぜぞ": "za ji zu ze zo",
    "だぢづでど": "da ji zu de do", "ばびぶべぼ": "ba bi bu be bo",
    "ぱぴぷぺぽ": "pa pi pu pe po", "ゔ": "vu",
    "ぁぃぅぇぉ": "a i u e o",
}
KANA = {kana: latin for row, sounds in ROWS.items() for kana, latin in zip(row, sounds.split())}
for kana, onset in zip("きぎしじちぢにひびぴみり", ("ky", "gy", "sh", "j", "ch", "j", "ny", "hy", "by", "py", "my", "ry")):
    for small, vowel in zip("ゃゅょぇ", "auoe"):
        KANA[kana + small] = onset + vowel
KANA.update(dict(zip("ふぁ ふぃ ふぇ ふぉ ふゅ うぃ うぇ うぉ てぃ でぃ とぅ どぅ つぁ つぃ つぇ つぉ ゔぁ ゔぃ ゔぇ ゔぉ".split(),
                     "fa fi fe fo fyu wi we wo ti di tu du tsa tsi tse tso va vi ve vo".split())))
HAN = re.compile(r"[㐀-䶿一-鿿𠀀-𫜿]+")


def romanize(reading):
    kana = "".join(chr(ord(c) - 96) if "ァ" <= c <= "ヶ" else c for c in reading)
    result = []
    repeat = False
    while kana:
        if kana[0] == "っ":
            repeat = True
            kana = kana[1:]
            continue
        if kana[0] == "ー":
            result.append("-")
            kana = kana[1:]
            continue
        size = 2 if kana[:2] in KANA else 1
        sound = KANA.get(kana[:size])
        if not sound:
            return ""
        if repeat:
            result.append("t" if sound.startswith("ch") else sound[0])
            repeat = False
        result.append(sound)
        kana = kana[size:]
    return "" if repeat else "".join(result)


def fold(word):
    word = re.sub(r"tch", "ch", word.replace("-", ""))
    word = re.sub(r"([bcdfghjklmpqrstvwxyz])\1+", r"\1", word)
    return re.sub(r"ou|oo|ei|ee|aa|ii|uu", lambda match: match.group()[0], word)


def compile_readings(archive, destination, variants):
    traditional = {}
    for line in variants.read_text(encoding="utf-8").splitlines():
        if line and not line.startswith("#"):
            modern, older = line.split("\t")
            if len(modern) == 1:
                traditional[ord(modern)] = older.split()[0]
    destination.mkdir(parents=True, exist_ok=True)
    with tarfile.open(archive, "r:gz") as source:
        member = next(member for member in source if member.isfile() and member.name.endswith(".json"))
        with source.extractfile(member) as data:
            words = json.load(data)["words"]

    exact = set()
    for word in words:
        for reading in word["kana"]:
            romaji = romanize(unicodedata.normalize("NFKC", reading["text"]))
            if len(romaji) < 2:
                continue
            for spelling in word["kanji"]:
                kanji = spelling["text"]
                if HAN.fullmatch(kanji) and ("*" in reading["appliesToKanji"] or kanji in reading["appliesToKanji"]):
                    exact.add((romaji, kanji))
                    exact.add((romaji, kanji.translate(traditional)))
    for name, rows in (("japanese-exact.tsv", exact),
                       ("japanese-folded.tsv", {(fold(reading), reading, kanji) for reading, kanji in exact})):
        with (destination / name).open("w", encoding="utf-8", newline="\n") as out:
            for row in sorted(rows):
                out.write("\t".join(row) + "\n")
    print(f"{len(exact):,} kanji/reading pairs")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("archive", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--variants", type=Path, default=Path(__file__).resolve().parents[1] / "third_party/JPShinjitaiCharacters.txt")
    args = parser.parse_args()
    compile_readings(args.archive, args.destination, args.variants)
