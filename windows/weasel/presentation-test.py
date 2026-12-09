"""Check the pinned source overlay after materialization (no Windows SDK needed)."""
from pathlib import Path
import re
import sys

root = Path(sys.argv[1])
for file in ('WeaselTSF/WeaselTSF.rc', 'WeaselServer/WeaselServer.rc'):
    resource = (root / file).read_text(encoding='utf-16')
    menu = re.findall(r'^\s*MENUITEM\s+(.+)$', resource, re.M)
    assert len(menu) == 3 and all('ID_WEASELTRAY_SETTINGS' in item for item in menu), (file, menu)
    assert re.search(r'IDI_WEASEL\s+ICON\s+"[^"]*weasel\.ico"', resource), file

assert (root / 'resource/weasel.ico').read_bytes() == (Path(__file__).resolve().parents[1] / 'ime.ico').read_bytes()
language_bar = (root / 'WeaselTSF/LanguageBar.cpp').read_text(encoding='utf-8-sig')
assert 'return koreanimemode::DrawIcon(KoreanDisplayMode(), phIcon);' in language_bar
assert 'SysAllocString(koreanimemode::Glyphs[KoreanDisplayMode()])' in language_bar
assert 'lastSchemaIsJamo = stat.schema_id == L"korean_jamo"' in language_bar
icon = (root / 'WeaselTSF/KoreanModeIcon.h').read_text(encoding='utf-8')
assert '{L"한", L"자모", L"a", L"A"}' in icon
print('Verified branding, four status icon glyphs, and both Settings-only menus.')
