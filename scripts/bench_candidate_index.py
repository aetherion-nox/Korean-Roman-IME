#!/usr/bin/env python3
"""Compare the old normal substring scan with the spelling index on synthetic keys."""
import argparse
import random
import sqlite3
import string
import tempfile
import time
from statistics import median
from pathlib import Path


def gram(kind: int, value: str) -> str:
    number = 0
    for char in value:
        number = (31 * number + ord(char)) & 0xffffffff
    encoded = ""
    digits = string.digits + string.ascii_lowercase
    while number:
        number, digit = divmod(number, 36)
        encoded = digits[digit] + encoded
    return f"k{kind}g{len(value)}x{encoded or '0'}"


def terms(kind: int, text: str) -> str:
    if len(text) < 4:
        return gram(kind, text)
    middle = (len(text) - 3) // 2
    return " ".join(gram(kind, part) for part in (text[:3], text[middle:middle+3], text[-3:]))


def words(count: int):
    rng = random.Random(2110)
    samples = ["comput", "sigan", "zhongguo", "toutong", "senter", "piping", "gamsa", "an", "ng"]
    for index in range(count):
        noise = "".join(rng.choices(string.ascii_lowercase, k=rng.randrange(4, 13)))
        key = noise if index % 101 else noise + samples[index % len(samples)]
        yield index + 1, index % 4, key


def run(count: int) -> None:
    with tempfile.TemporaryDirectory() as directory:
        with sqlite3.connect(Path(directory) / "keys.sqlite") as db:
            db.executescript("""
                CREATE TABLE keys (id INTEGER PRIMARY KEY, kind INTEGER, key TEXT);
                CREATE INDEX lookup_prefix ON keys(kind,key);
                CREATE VIRTUAL TABLE grams USING fts4(tokens,content='',matchinfo=fts3);
            """)
            db.executemany("INSERT INTO keys VALUES (?,?,?)", words(count))
            db.executemany("INSERT INTO grams(docid,tokens) VALUES (?,?)", (
                (identifier, " ".join({gram(kind, key[i:i+size]) for size in (2,3)
                                       for i in range(len(key)-size+1)}))
                for identifier, kind, key in words(count)))
            db.commit()
            scan_times, indexed_times = [], []
            for text in ("an", "ng", "comput", "sigan", "zhongguo", "toutong", "senter", "piping", "gamsa"):
                for kind in range(4):
                    start = time.perf_counter()
                    full = db.execute("SELECT id FROM keys WHERE kind=? AND instr(key,?)>0", (kind, text)).fetchall()
                    scan_times.append(time.perf_counter()-start)
                    start = time.perf_counter()
                    indexed = db.execute("""SELECT k.id FROM grams CROSS JOIN keys k ON k.id=grams.docid
                                             WHERE grams MATCH ? AND k.kind=? AND instr(k.key,?)>0""",
                                         (terms(kind,text),kind,text)).fetchall()
                    indexed_times.append(time.perf_counter()-start)
                    assert sorted(full) == sorted(indexed), (kind,text)
            print(f"{count:,} synthetic keys, {len(scan_times)} identical query result sets")
            print(f"median scan={median(scan_times)*1000:.2f} ms; indexed={median(indexed_times)*1000:.2f} ms")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--rows", type=int, default=200_000)
    run(parser.parse_args().rows)
