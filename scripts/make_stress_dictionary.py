#!/usr/bin/env python3
"""Generate a synthetic million-entry JSON ZIP for import and prefix testing."""
import sys
from zipfile import ZipFile, ZIP_DEFLATED

with ZipFile(sys.argv[1], "w", compression=ZIP_DEFLATED, compresslevel=3) as archive:
    with archive.open("1_1000000_20260101.json", "w") as stream:
        stream.write(b'{"LexicalResource":{"Lexicon":{"LexicalEntry":[')
        for i in range(1_000_000):
            word = "가" + chr(0xac00 + i // 1000) + chr(0xac00 + i % 1000)
            if i:
                stream.write(b",")
            stream.write((
                '{"val":%d,"Lemma":{"feat":{"att":"writtenForm","val":"%s"}}}'
                % (i + 1, word)
            ).encode("utf-8"))
        stream.write(b']}}}')
