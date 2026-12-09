"""Fail the QA build if the I/O transplant changes legacy user-facing code."""
import subprocess
from pathlib import Path

BASE = "9c8439dee7cd844ff1324454814eef8e91b9437f"
root = Path(__file__).resolve().parents[1]
def git(*args):
    return subprocess.check_output(["git", "-C", str(root), *args])

changed = set(git("diff", "--name-only", BASE).decode().splitlines())
allowed = {
    ".github/workflows/platform-builds.yml",
    "docs/windows-tsf-transplant-qa.md",
    "qa/check-tsf-transplant-baseline.py",
    "qa/windows-tsf-transplant-editor.ps1",
    "windows/CMakeLists.txt",
    "windows/key-test.cpp",
    "windows/mode-test.cpp",
    "windows/tsf-key-dispatch-test.cpp",
    "windows/tsf-key-dispatch.h",
    "windows/tsf.cpp",
}
assert changed <= allowed, f"Unexpected legacy product files changed: {changed - allowed}"

old = git("show", BASE + ":windows/tsf.cpp")
new = (root / "windows/tsf.cpp").read_bytes()
regions = {
    "four original icon glyphs, menu and renderer": (b"class ModeItem ", b"class CandidateElement "),
    "candidate UI bridge and native integration": (b"class CandidateElement ", b"class TextService "),
    "mode read/write and language-bar registration": (b"    void updateModeIcon()", b"    static bool blocked("),
    "popup layout, paint, click, and existing settings": (b"    int pageSize = PageSize;", b"    std::wstring character("),
    "conjugation command request and category ordering": (b"    void openMenu(unsigned operation)", b"    void onReply()"),
}
for name, (start, end) in regions.items():
    def region(value):
        first = value.index(start)
        return value[first:value.index(end, first)]
    assert region(old) == region(new), name
print("Legacy UI, icons/menu, UI bridge, settings, conjugation and engine preserved.")
