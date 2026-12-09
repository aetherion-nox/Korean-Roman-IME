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

# KoreanRomanIME's stored slider is already a GDI height in 96-DPI logical
# pixels. It must not be treated as a Weasel typographic point size.
font = (root / 'WeaselUI/DirectWriteResources.cpp').read_text(encoding='utf-8-sig')
assert re.search(r'const float bodyPixels\s*=\s*static_cast<float>\(MulDiv\(\s*font_point, static_cast<int>\(dpiScaleLayout \* 96\.0f \+ 0\.5f\), 96\)\);', font)
assert 'fontStyle, DWRITE_FONT_STRETCH_NORMAL,\n                                 fontPixels,' in font
assert 'init_font(font_face, font_point, bodyPixels, pTextFormat, wrapping);' in font
assert 'init_font(font_face, font_point, bodyPixels, pPreeditTextFormat, wrapping_preedit);' in font
for part in ('label', 'comment'):
    assert f'{part}_font_point * dpiScaleFontPoint' in font
print('Verified preview body/preedit use the legacy DPI conversion and labels/comments keep Weasel point scaling.')
