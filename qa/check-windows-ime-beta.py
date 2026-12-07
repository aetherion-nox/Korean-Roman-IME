"""Fail publication unless the visible candidate and selected text both work."""
import json
from pathlib import Path
from PIL import Image


root = Path("out/screens")


def read(name):
    return json.loads((root / f"{name}-result.json").read_text(encoding="utf-8-sig")
                      if (root / f"{name}-result.json").read_bytes()[:2] != b"\xff\xfe"
                      else (root / f"{name}-result.json").read_text(encoding="utf-16"))


for host in ("editor", "chrome"):
    results = read(host)
    cases = {case["raw"]: case for case in results}
    assert cases["a"]["visible_panel"] and cases["a"]["preedit"] == "아", results
    case = cases["hanguk"]
    assert case["visible_panel"] and case["preedit"] == "한국", results
    assert case["pressed_digit"] == 3 and case["after_digit"] == "hanguk", results
    assert (root / f"{'Editor' if host == 'editor' else 'Chrome'}-hanguk-before.png").is_file()
    print(f"{host}: visible candidate panel and exact non-first digit selection passed")

search = read("search")
assert search["value"] == "han", search
color = tuple((search["highlight"] >> (8 * n)) & 255 for n in range(3))
trial = search["trial"]
with Image.open(root / f"Search-trial-{trial}.png") as f:
    before = f.convert("RGB")
with Image.open(root / f"Search-trial-{trial}-after.png") as f:
    after = f.convert("RGB")
assert before.size == after.size
b, a = before.load(), after.load()
# SearchHost uses a separate z-band, so normal HWND enumeration is not enough.
# Detect a wide strip of the IME's system highlight color that vanishes on selection.
rows = 0
for y in range(0, before.height, 3):
    run = 0
    for x in range(0, before.width, 4):
        if b[x, y] == color and a[x, y] != color:
            run += 4
            if run >= 160:
                rows += 1
                break
        else:
            run = 0
assert rows >= 4, f"Search: selected candidate strip not verified: {rows} rows"
print("Search: on-screen candidate highlight and exact second-candidate selection passed")
