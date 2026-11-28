#!/usr/bin/env python3
"""Generate the small synthetic fixtures used by Android tests."""
from pathlib import Path
import json
import os
import subprocess
import sys
import zipfile

ASSETS = Path(__file__).resolve().parents[1] / "app/src/androidTest/assets"


def feats(**fields):
    return [{"att": key, "val": value} for key, value in fields.items()]


def entry(code, word, origin="", pos="명사", homonym="0", forms=(), **metadata):
    attr = dict(lexicalUnit="단어", partOfSpeech=pos, homonym_number=homonym, **metadata)
    if origin:
        attr["origin"] = origin
    return {
        "val": str(code), "Lemma": {"feat": {"att": "writtenForm", "val": word}},
        "feat": feats(**attr),
        "Sense": {
            "val": "1", "feat": feats(definition=f"Test sense {code}"),
            "SenseExample": {"feat": feats(type="문장", example="시험 사전 예문.")}
        },
        "WordForm": [{"feat": feats(type="활용", writtenForm=form)} for form in forms]
    }


def main():
    rows = [
        entry(1, "한국", "韓國"),
        entry(2, "경제", "經濟"),
        entry(3, "발전", "發展"),
        entry(4, "컴퓨터", "computer", originLanguage="eng"),
        entry(5, "서비스", "service"),
        entry(6, "수도", "首都", homonym="1"),
        entry(7, "수도", "水道", homonym="2"),
        entry(8, "수도", "修道", homonym="3"),
        entry(9, "개인택시", "個人taxi"),
        entry(10, "가스관", "gas管"),
        entry(11, "공부하다", "工夫하다", "동사", forms=("공부하는", "공부하여", "공부합니다")),
        entry(12, "듣다", "", "동사", forms=("들어", "들으니", "듣고"), wordType="고유어"),
        entry(13, "춥다", "", "형용사", forms=("추워", "추우니")),
        entry(14, "중국", "中國"),
        entry(15, "중심", "中心"),
        entry(16, "중요", "重要"),
        entry(17, "트로이카", "тройка", originLanguage="rus"),
        entry(18, "낫다", "", "동사", forms=("나아", "나으니")),
        entry(19, "낫다", "", "형용사", homonym="2", forms=("나아", "나으니")),
        entry(20, "은행", "銀行", homonym="1"),
        entry(21, "은행", "銀杏", homonym="2"),
        entry(22, "치수", "치數", homonym="1"),
        entry(23, "같이", "", "부사"),
        entry(24, "마시다", "", "동사", forms=("마셔",)),
    ]
    ASSETS.mkdir(parents=True, exist_ok=True)
    archive = ASSETS / "dictionary-test.zip"
    document = {"LexicalResource": {"Lexicon": {"LexicalEntry": rows}}}
    with zipfile.ZipFile(archive, "w", compression=zipfile.ZIP_DEFLATED) as output:
        output.writestr("1_24_20260101.json", json.dumps(document, ensure_ascii=False))
    if len(sys.argv) == 2:
        importer = Path(sys.argv[1]).resolve() / "python/backend/upstream/scripts/import_dictionary.py"
        env = {**os.environ, "PYTHONDONTWRITEBYTECODE": "1",
               "HANJA_DB_PATH": str(ASSETS / "dictionary-test.db")}
        subprocess.run([sys.executable, str(importer), str(archive)], env=env, check=True)


if __name__ == "__main__":
    main()
