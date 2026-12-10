"""Invariants for the one shared TSF path across Windows text stores."""
import re
from pathlib import Path

root = Path(__file__).resolve().parents[1]
source = (root / "windows/tsf.cpp").read_text(encoding="utf-8")
policy = (root / "windows/tsf-commit-policy.h").read_text(encoding="utf-8")
assert not re.search(r"requiresDetachedPreedit|\b(?:weixin|wechat)\.exe\b", source + policy, re.I), (
    "TSF chooses composition by executable instead of host capability"
)
assert re.search(r"!composition\s*&&\s*!popupOnly\s*&&\s*!replace\(next, false\)", source), (
    "Host inline composition failure must be handled by shared fallback"
)
assert "usableCandidateAnchor" in source, "Compact inline controls need a measured anchor"
