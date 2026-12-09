"""Give the Korean TSF/server build a distinct identity from both installed IMEs."""
import re
import shutil
from pathlib import Path
from uuid import UUID

# Permanent IDs for this prerelease channel. The existing Korean IME and
# original Weasel keep their own profile, registry, startup and server.
CLASS_ID = UUID("31c1e6f7-406a-4f5d-8791-4ebcf914e218")
PROFILE_ID = UUID("ccca4756-c519-4a68-b4a3-cf8fe6d48e95")
LANGBAR_ID = UUID("10ae0603-d18e-40cf-b643-ab5f060f59ba")
DISPLAY_ID = UUID("af4b79fc-21fe-44d3-820f-403ca07b0cee")
MODE_ID = UUID("5c07685a-e50f-484b-9085-14adc485f049")
BETA_REGISTRY = r"Software\\KoreanRomanIMEWeasel"

def guid_initializer(value: UUID) -> str:
    rest = ", ".join(f"0x{b:02x}" for b in value.bytes[8:])
    return f"{{0x{value.time_low:08x}, 0x{value.time_mid:04x}, 0x{value.time_hi_version:04x}, {{{rest}}}}};"

def rewrite(path, transform):
    raw = path.read_bytes()
    text = raw.decode("utf-8-sig").replace("\r\n", "\n")
    result = transform(text)
    if text == result:
        raise ValueError(f"No isolation edits applied to {path.name}")
    ending = "\r\n" if b"\r\n" in raw else "\n"
    prefix = b"\xef\xbb\xbf" if raw.startswith(b"\xef\xbb\xbf") else b""
    path.write_bytes(prefix + result.replace("\n", ending).encode())

def encode_guid(text, name, value, annotated=True):
    start = (r"(?:// \{[^\n]+\}\n)?" if annotated else "") + rf"((?:static )?const GUID {name} = )\{{.*?\}};"
    result, count = re.subn(start, lambda m: f"// {{{str(value).upper()}}}\n{m[1]}{guid_initializer(value)}", text, flags=re.S)
    if count != 1:
        raise ValueError(f"Expected one GUID definition for {name}; saw {count}")
    return result

def replace_between(text, start, end, replacement):
    left = text.index(start)
    right = text.index(end, left + len(start))
    return text[:left] + replacement + text[right:]

def apply(root: Path, edit):
    def globals_(text):
        for key, value in (
            ("c_clsidTextService", CLASS_ID), ("c_guidProfile", PROFILE_ID),
            ("c_guidLangBarItemButton", LANGBAR_ID),
            ("c_guidDisplayAttributeInput", DISPLAY_ID),
            ("GUID_IME_MODE_PRESERVED_KEY", MODE_ID),
        ):
            text = encode_guid(text, key, value)
        return text
    rewrite(root / "WeaselTSF/Globals.cpp", globals_)
    def register(text):
        text = replace_between(text, "  WCHAR szProfile[100];", "  WCHAR achIconFile", '''  constexpr wchar_t name[] = L"Korean Roman IME 2.0 Preview";
  constexpr LANGID korean = MAKELANGID(LANG_KOREAN, SUBLANG_KOREAN);
  constexpr auto length = static_cast<ULONG>(ARRAYSIZE(name) - 1);
''')
        text = replace_between(text, "  const auto register_profile", "#undef CHECK_HR", '''  CHECK_HR(pInputProcessorProfileMgr->RegisterProfile(
      c_clsidTextService, korean, c_guidProfile, name, length,
      achIconFile, cchIconFile, TEXTSERVICE_ICON_INDEX, nullptr, 0, TRUE, 0));
''')
        text = replace_between(text, "  const auto unregister_profile", "\n}\n\nconst GUID SupportCategories0", '''  constexpr LANGID korean = MAKELANGID(LANG_KOREAN, SUBLANG_KOREAN);
  pInputProcessorProfileMgr->UnregisterProfile(c_clsidTextService, korean, c_guidProfile, 0);''')
        return text.replace("GUID_TFCAT_TIPCAP_SECUREMODE, GUID_TFCAT_TIPCAP_UIELEMENTENABLED,", "GUID_TFCAT_TIPCAP_UIELEMENTENABLED,")
    rewrite(root / "WeaselTSF/Register.cpp", register)
    # Do not override the exception handler or write host-process crash dumps.
    edit(root / "WeaselTSF/dllmain.cpp", [("      SetUnhandledExceptionFilter(_UnhandledExceptionFilter);\n", "")])
    edit(root / "include/WeaselIPC.h", [
        ('L"WeaselIPCWindow_1.0"', 'L"KoreanRomanImeWeasel20.IPC"'),
        ('L"WeaselNamedPipe"', 'L"KoreanRomanImeWeasel20"'),
    ])
    edit(root / "WeaselIPCServer/WeaselServerImpl.cpp", [
        ('L"(WEASEL)Furandōru-Sukāretto-"', 'L"KoreanRomanImeWeasel20.Server-"'),
    ])
    edit(root / "WeaselServer/WeaselService.h", [('L"WeaselInputService"', 'L"KoreanRomanImeWeasel20"')])
    def utility(text):
        text = replace_between(text, "inline std::wstring get_weasel_ime_name()", "inline LONG RegGetStringValue", '''inline std::wstring get_weasel_ime_name() {
  return L"Korean Roman IME 2.0 Preview";
}

''')
        return text.replace(r"Software\\Rime\\Weasel", BETA_REGISTRY).replace(r"%TEMP%\\rime.weasel",r"%TEMP%\\KoreanRomanIMEWeasel")
    rewrite(root / "include/WeaselUtility.h", utility)
    apply_presentation(root, edit)
    rewrite(root / "RimeWithWeasel/WeaselUtility.cpp", lambda text: text
        .replace(r"Software\\Rime\\Weasel", BETA_REGISTRY)
        .replace(r"%AppData%\\Rime", r"%LocalAppData%\\KoreanRomanIME"))
    rewrite(root / "WeaselServer/WeaselServerApp.cpp", lambda text: replace_between(
        text, "  // win_sparkle_set_appcast_url", "  m_ui.Create", "").replace("  win_sparkle_cleanup();\n", "").split(
        "void WeaselServerApp::SetupMenuHandlers()", 1)[0] + '''void WeaselServerApp::SetupMenuHandlers() {
  auto settings = [] { StartSettings(GetModuleHandleW(nullptr)); return true; };
  m_server.AddMenuHandler(ID_WEASELTRAY_QUIT, [this] { return m_server.Stop() == 0; });
  m_server.AddMenuHandler(ID_WEASELTRAY_SETTINGS, settings);
}
''')
    edit(root / "WeaselServer/WeaselServer.cpp", [
        ("#include <winsparkle.h>\n", ""),
        ('''  bool check_updates = !wcscmp(L"/update", lpstrCmdLine);
  if (check_updates) {
    WeaselServerApp::check_update();
  }
''', '''  if (!wcscmp(L"/update", lpstrCmdLine)) return 0;
'''),
    ])
    rewrite(root / "WeaselServer/WeaselServerApp.h", lambda text: replace_between(
        text.replace("#include <winsparkle.h>\n", ""),
        "  static bool check_update()", "  static fs::path install_dir()", ""))
    # The previous TSF thread captured a raw COM object in a detached lambda.
    # Launch our user's server directly and let the next TSF event reconnect.
    def reconnect(text):
        text = replace_between(text, "      HANDLE hMutex = CreateMutex", "      retry = 0;", '''      const std::wstring dir = _GetRootDir();
      if (!dir.empty() && !m_client.Echo()) {
        const auto file = dir + L"\\\\KoreanRomanWeaselServer.exe";
        ShellExecuteW(nullptr, L"open", file.c_str(), nullptr, dir.c_str(), SW_HIDE);
      }
''')
        return text
    rewrite(root / "WeaselTSF/WeaselTSF.cpp", reconnect)
    # Keep classic EDIT preedit out of the document; other hosts use stock TSF.
    edit(root / "WeaselTSF/WeaselTSF.h", [
        ("  BOOL _IsComposing();", "  BOOL _IsComposing();\n  bool _koreanPopupComposition = false;"),
    ])
    edit(root / "WeaselTSF/EditSession.cpp", [
        ("#include \"ResponseParser.h\"\n", "#include \"ResponseParser.h\"\n\nnamespace {\n// Classic EDIT text stores cancel the ongoing range on each TSF preedit\n// mutation. Hold preedit in the registered candidate UI and write only the\n// chosen text, using the document's own TSF write lock.\nbool IsClassicEdit() {\n  HWND hwnd = GetFocus();\n  if (!hwnd) return false;\n  wchar_t klass[32]{};\n  return GetClassNameW(hwnd, klass, ARRAYSIZE(klass)) > 0 &&\n         CompareStringOrdinal(klass, -1, L\"Edit\", -1, TRUE) == CSTR_EQUAL;\n}\n}\n"),
        ("  _UpdateLanguageBar(_status);\n", "  _UpdateLanguageBar(_status);\n\n  if (ok && IsClassicEdit() && !_IsComposing()) {\n    if (!commit.empty()) {\n      // Mark the external preedit finished before the insertion notifies sinks.\n      if (_koreanPopupComposition) {\n        _koreanPopupComposition = false;\n        _EndUI();\n      }\n      // Use the selected range rather than InsertTextAtSelection(NOQUERY),\n      // which the classic store rejected even with a valid TSF write lock.\n      TF_SELECTION selection{};\n      ULONG count = 0;\n      HRESULT hr = _pEditSessionContext->GetSelection(\n          ec, TF_DEFAULT_SELECTION, 1, &selection, &count);\n      com_ptr<ITfRange> range;\n      if (selection.range) range.Attach(selection.range);\n      if (SUCCEEDED(hr)) {\n        if (count != 1 || range == nullptr) {\n          hr = TS_E_NOSELECTION;\n        } else {\n          hr = range->SetText(ec, 0, commit.data(), static_cast<LONG>(commit.size()));\n          if (SUCCEEDED(hr) && SUCCEEDED(range->Collapse(ec, TF_ANCHOR_END))) {\n            selection.range = range.operator->();\n            selection.style.ase = TF_AE_NONE;\n            selection.style.fInterimChar = FALSE;\n            _pEditSessionContext->SetSelection(ec, 1, &selection);\n          }\n        }\n      }\n      _committed = SUCCEEDED(hr);\n    } else {\n      _committed = FALSE;\n    }\n    _cand->style().inline_preedit = false;\n    if (_status.composing && !_koreanPopupComposition) {\n      _koreanPopupComposition = true;\n      _StartUI();\n    } else if (!_status.composing && _koreanPopupComposition) {\n      _koreanPopupComposition = false;\n      _EndUI();\n    }\n    if (_koreanPopupComposition) _UpdateCompositionWindow(_pEditSessionContext);\n    _UpdateUI(*context, _status);\n    return S_OK;\n  }\n  if (ok) _cand->style().inline_preedit = config.inline_preedit;\n"),
    ])
    edit(root / "WeaselTSF/Composition.cpp", [
        ("  m_client.ClearComposition();", "  m_client.ClearComposition();\n  if (_koreanPopupComposition) {\n    _koreanPopupComposition = false;\n    _EndUI();\n  }"),
    ])
    edit(root / "WeaselTSF/TextEditSink.cpp", [
        ("      fSelectionChanged) {\n    if (_IsComposing()) {", "      fSelectionChanged) {\n    if (_koreanPopupComposition) _AbortComposition();\n    if (_IsComposing()) {"),
        ("  if (!_IsComposing())\n", "  if (!_IsComposing() && !_koreanPopupComposition)\n"),
    ])
    # Avoid selecting the stable installation's executable assets in the new
    # server; the engine's compatible per-user data is still intentionally shared.
    edit(root / "WeaselServer/WeaselServer.vcxproj", [
        ("UNICODE;_UNICODE;NOMINMAX;", "UNICODE;_UNICODE;NOMINMAX;KOREAN_ROMAN_WEASEL_PREVIEW;"),
    ])


def apply_presentation(root, edit):
    original = Path(__file__).resolve().parent
    shutil.copyfile(original / 'KoreanModeIcon.h', root / 'WeaselTSF/KoreanModeIcon.h')
    # The shell profile uses the first icon; WeaselPanel and fail-safe paths
    # load other IDs independently. No stock icon should remain in either PE.
    for name in ('weasel', 'en', 'zh', 'reload', 'full', 'half'):
        shutil.copyfile(original.parent / 'ime.ico', root / 'resource' / f'{name}.ico')
    for relative in ('WeaselTSF/WeaselTSF.rc', 'WeaselServer/WeaselServer.rc'):
        target = root / relative
        resource = target.read_bytes().decode('utf-16')
        lines = [line for line in resource.splitlines(keepends=True)
                 if not line.lstrip().startswith('MENUITEM ')
                 or re.search(r',\s*ID_WEASELTRAY_SETTINGS\s*$', line)]
        if sum('ID_WEASELTRAY_SETTINGS' in line and 'MENUITEM' in line for line in lines) != 3:
            raise RuntimeError(f'Unexpected menus in {relative}')
        target.write_bytes(''.join(lines).encode('utf-16'))
    edit(root / 'WeaselServer/WeaselTrayIcon.cpp', [
        ('icon.LoadIconW(IDI_ZH);', 'icon.LoadIconW(IDI_WEASEL);'),
        ('{IDI_ZH, IDI_ZH, IDI_EN, IDI_RELOAD}', '{IDI_WEASEL, IDI_WEASEL, IDI_WEASEL, IDI_WEASEL}'),
    ])
    edit(root / 'WeaselTSF/LanguageBar.h', [
        ('bool ascii_mode;', 'bool ascii_mode;\n  bool lastSchemaIsJamo = false;\n  unsigned KoreanDisplayMode() const;'),
    ])

    def langbar(text):
        text = text.replace('#include "LanguageBar.h"', '#include "LanguageBar.h"\n#include "KoreanModeIcon.h"')
        text = text.replace(r"Software\\WOW6432Node\\Rime\\Weasel", BETA_REGISTRY)
        text = text.replace(r"Software\\Rime\\Weasel", BETA_REGISTRY)
        text = text.replace(r"%AppData%\\Rime", r"%LocalAppData%\\KoreanRomanIME")
        text = text.replace(r'\\start_service.bat', r'\\KoreanRomanWeaselServer.exe')
        text = text.replace(' |\n                   TF_LBI_STYLE_SHOWNINTRAY', '')
        text = text.replace('L"WeaselTSF Button"', 'L"Korean Roman IME"')
        text = text.replace('void CLangBarItemButton::UpdateWeaselStatus(weasel::Status stat) {',
                            'void CLangBarItemButton::UpdateWeaselStatus(weasel::Status stat) {\n'
                            '  lastSchemaIsJamo = stat.schema_id == L"korean_jamo";')
        text = text.replace('TF_LBI_STATUS | TF_LBI_ICON', 'TF_LBI_STATUS | TF_LBI_ICON | TF_LBI_TEXT')
        return replace_between(text, 'STDAPI CLangBarItemButton::GetIcon', 'STDAPI CLangBarItemButton::AdviseSink', '''unsigned CLangBarItemButton::KoreanDisplayMode() const {
  return ascii_mode ? ((GetKeyState(VK_CAPITAL) & 1) ? 3u : 2u)
                    : (lastSchemaIsJamo ? 1u : 0u);
}

STDAPI CLangBarItemButton::GetIcon(HICON* phIcon) {
  return koreanimemode::DrawIcon(KoreanDisplayMode(), phIcon);
}

STDAPI CLangBarItemButton::GetText(BSTR* pbstrText) {
  if (!pbstrText) return E_POINTER;
  *pbstrText = SysAllocString(koreanimemode::Glyphs[KoreanDisplayMode()]);
  return *pbstrText ? S_OK : E_OUTOFMEMORY;
}

''')
    rewrite(root / 'WeaselTSF/LanguageBar.cpp', langbar)

    # Reuse the schema identifier to send Jamo status without changing IPC layout.
    # The same stable mode icon renderer runs in the focused TSF thread.
    edit(root / 'WeaselServer/KoreanRomanHandler.h', [
        ('status.schema_id = L"korean_roman";',
         'status.schema_id = s.jamo ? L"korean_jamo" : L"korean_roman";'),
        ('line(L"status.schema_id=korean_roman\\n")',
         'line(L"status.schema_id=" + status.schema_id + L"\\n")'),
    ])
