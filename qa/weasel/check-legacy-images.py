"""Assert the installed native windows use both legacy desktop widths."""
from pathlib import Path
from PIL import Image

root = Path("out/screens")
ratio = 550 / 375
for phase in ("clean", "upgrade"):
    actual = []
    for view in ("before", "open", "next", "restored"):
        name = root / f"{phase}-Weasel-Notepad-forms-{view}.png"
        with Image.open(name) as panel:
            assert 200 <= panel.width and 20 <= panel.height, (name, panel.size)
            actual.append(panel.width)
    regular, *forms = actual
    assert all(abs(width / regular - ratio) < 0.04 for width in forms), (phase, actual)
    print(f"{phase}: installed candidate/form panels use legacy widths {regular}/{forms[0]}")
