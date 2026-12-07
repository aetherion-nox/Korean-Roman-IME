"""Give the Korean TSF/server build a distinct identity from both installed IMEs."""
import re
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
    rewrite(root / "WeaselTSF/LanguageBar.cpp", lambda text: text
        .replace(r"Software\\WOW6432Node\\Rime\\Weasel", BETA_REGISTRY)
        .replace(r"Software\\Rime\\Weasel", BETA_REGISTRY)
        .replace(r"%AppData%\\Rime", r"%LocalAppData%\\KoreanRomanIME")
        .replace(r'\\start_service.bat', r'\\KoreanRomanWeaselServer.exe'))
    rewrite(root / "RimeWithWeasel/WeaselUtility.cpp", lambda text: text
        .replace(r"Software\\Rime\\Weasel", BETA_REGISTRY)
        .replace(r"%AppData%\\Rime", r"%LocalAppData%\\KoreanRomanIME"))
    rewrite(root / "WeaselServer/WeaselServerApp.cpp", lambda text: replace_between(
        text, "  // win_sparkle_set_appcast_url", "  m_ui.Create", "").replace("  win_sparkle_cleanup();\n", "").split(
        "void WeaselServerApp::SetupMenuHandlers()", 1)[0] + '''void WeaselServerApp::SetupMenuHandlers() {
  auto settings = [] { StartSettings(GetModuleHandleW(nullptr)); return true; };
  m_server.AddMenuHandler(ID_WEASELTRAY_QUIT, [this] { return m_server.Stop() == 0; });
  m_server.AddMenuHandler(ID_WEASELTRAY_SETTINGS, settings);
  m_server.AddMenuHandler(ID_WEASELTRAY_DICT_MANAGEMENT, settings);
  m_server.AddMenuHandler(ID_WEASELTRAY_INSTALLDIR, std::bind(explore, install_dir()));
  m_server.AddMenuHandler(ID_WEASELTRAY_USERCONFIG, std::bind(explore, WeaselUserDataPath()));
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
    # Diagnostic only: remove before building any release package.
    (root / "WeaselTSF/WeaselQaTrace.h").write_text("// Test-only lifecycle metrics. No keycodes, input strings, or editor data.\n#pragma once\n#include <cwchar>\ninline void WeaselQaTrace(const char* event, long a = 0, long b = 0, long c = 0) {\n  static const std::wstring folder = [] {\n    wchar_t dir[MAX_PATH]{};\n    DWORD n = GetEnvironmentVariableW(L\"LOCALAPPDATA\", dir, MAX_PATH);\n    if (!n || n >= MAX_PATH) return std::wstring{};\n    std::wstring folder = std::wstring(dir) + L\"\\\\KoreanRomanIME\\\\qa-weasel-trace\";\n    return GetFileAttributesW(folder.c_str()) == INVALID_FILE_ATTRIBUTES ? std::wstring{} : folder;\n  }();\n  if (folder.empty()) return;\n  static const auto file = folder + L\"\\\\tsf-\" + std::to_wstring(GetCurrentProcessId()) + L\".txt\";\n  const auto handle = CreateFileW(file.c_str(), FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE,\n                                  nullptr, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);\n  if (handle == INVALID_HANDLE_VALUE) return;\n  char line[180]{};\n  const auto size = sprintf_s(line, \"%llu %lu %s %ld %ld %ld\\n\", GetTickCount64(), GetCurrentThreadId(), event, a, b, c);\n  DWORD written;\n  if (size > 0) WriteFile(handle, line, static_cast<DWORD>(size), &written, nullptr);\n  CloseHandle(handle);\n}\n", encoding="utf-8")
    edit(root / "WeaselTSF/KeyEventSink.cpp", [
        ('#include "stdafx.h"\n', '#include "stdafx.h"\n#include "WeaselQaTrace.h"\n'),
        ("    *pfEaten = FALSE;\n    return;\n  }\n\n  // if server connection", "    WeaselQaTrace(\"keyboard-disabled\");\n    *pfEaten = FALSE;\n    return;\n  }\n\n  // if server connection"),
        ("  if (!_EnsureServerConnected()) {\n    *pfEaten", "  if (!_EnsureServerConnected()) {\n    WeaselQaTrace(\"server-disconnected\");\n    *pfEaten"),
        ("      *pfEaten = (BOOL)m_client.ProcessKeyEvent(ke);", "      *pfEaten = (BOOL)m_client.ProcessKeyEvent(ke);\n    WeaselQaTrace(\"processed\", (ke.mask & ibus::RELEASE_MASK) != 0, !!*pfEaten, _status.composing);"),
        ("  if (fForeground)\n", "  WeaselQaTrace(\"key-focus\", fForeground);\n  if (fForeground)\n"),
    ])
    edit(root / "WeaselTSF/EditSession.cpp", [
        ('#include "stdafx.h"\n', '#include "stdafx.h"\n#include "WeaselQaTrace.h"\n'),
        ("  bool ok = m_client.GetResponseData(std::ref(parser));", "  bool ok = m_client.GetResponseData(std::ref(parser));\n  WeaselQaTrace(\"response\", ok, (config.inline_preedit ? 1 : 0) | (_status.composing ? 2 : 0) | (_IsComposing() ? 4 : 0), !commit.empty());"),
    ])
    edit(root / "WeaselTSF/Composition.cpp", [
        ('#include "stdafx.h"\n', '#include "stdafx.h"\n#include "WeaselQaTrace.h"\n'),
        ("  HRESULT hr = E_FAIL;", "  WeaselQaTrace(\"start-edit\", _inlinePreeditEnabled);\n  HRESULT hr = E_FAIL;"),
        ("    _pTextService->_SetComposition(pComposition);", "    _pTextService->_SetComposition(pComposition);\n    WeaselQaTrace(\"start-ok\");"),
        ("  if (_pComposition == nullptr)\n    return E_FAIL;\n  if (FAILED(_pComposition->GetRange(&pRange)))", "  WeaselQaTrace(\"commit-edit\", _pComposition != nullptr);\n  if (_pComposition == nullptr)\n    return E_FAIL;\n  if (FAILED(_pComposition->GetRange(&pRange)))"),
        ("  _pContext->SetSelection(ec, 1, &tfSelection);\n\n  return hRet;", "  _pContext->SetSelection(ec, 1, &tfSelection);\n  WeaselQaTrace(\"commit-written\");\n\n  return hRet;"),
        ("  _async_edit = !!(hr == TF_S_ASYNC);", "  WeaselQaTrace(\"edit-result\", hr);\n  _async_edit = !!(hr == TF_S_ASYNC);"),
        ("  // NOTE:\n  // This will be called", "  WeaselQaTrace(\"terminated\", _IsComposing());\n  // NOTE:\n  // This will be called"),
    ])
    # Keep classic EDIT preedit out of the document; other hosts use stock TSF.
    edit(root / "WeaselTSF/WeaselTSF.h", [
        ("  BOOL _IsComposing();", "  BOOL _IsComposing();\n  bool _koreanPopupComposition = false;"),
    ])
    edit(root / "WeaselTSF/EditSession.cpp", [
        ("#include \"ResponseParser.h\"\n", "#include \"ResponseParser.h\"\n\nnamespace {\n// Classic EDIT text stores cancel the ongoing range on each TSF preedit\n// mutation. Hold preedit in the registered candidate UI and write only the\n// chosen text, using the document's own TSF write lock.\nbool IsClassicEdit() {\n  HWND hwnd = GetFocus();\n  if (!hwnd) return false;\n  wchar_t klass[32]{};\n  return GetClassNameW(hwnd, klass, ARRAYSIZE(klass)) > 0 &&\n         CompareStringOrdinal(klass, -1, L\"Edit\", -1, TRUE) == CSTR_EQUAL;\n}\n}\n"),
        ("  _UpdateLanguageBar(_status);\n", "  _UpdateLanguageBar(_status);\n\n  if (ok && IsClassicEdit() && !_IsComposing()) {\n    if (!commit.empty()) {\n      // Mark the external preedit finished before the insertion notifies sinks.\n      if (_koreanPopupComposition) {\n        _koreanPopupComposition = false;\n        _EndUI();\n      }\n      // Use the selected range rather than InsertTextAtSelection(NOQUERY),\n      // which the classic store rejected even with a valid TSF write lock.\n      TF_SELECTION selection{};\n      ULONG count = 0;\n      HRESULT hr = _pEditSessionContext->GetSelection(\n          ec, TF_DEFAULT_SELECTION, 1, &selection, &count);\n      com_ptr<ITfRange> range;\n      if (selection.range) range.Attach(selection.range);\n      if (SUCCEEDED(hr)) {\n        if (count != 1 || range == nullptr) {\n          hr = TS_E_NOSELECTION;\n        } else {\n          hr = range->SetText(ec, 0, commit.data(), static_cast<LONG>(commit.size()));\n          if (SUCCEEDED(hr) && SUCCEEDED(range->Collapse(ec, TF_ANCHOR_END))) {\n            selection.range = range.operator->();\n            selection.style.ase = TF_AE_NONE;\n            selection.style.fInterimChar = FALSE;\n            _pEditSessionContext->SetSelection(ec, 1, &selection);\n          }\n        }\n      }\n      WeaselQaTrace(\"direct-commit\", hr);\n      _committed = SUCCEEDED(hr);\n    } else {\n      _committed = FALSE;\n    }\n    _cand->style().inline_preedit = false;\n    if (_status.composing && !_koreanPopupComposition) {\n      _koreanPopupComposition = true;\n      _StartUI();\n    } else if (!_status.composing && _koreanPopupComposition) {\n      _koreanPopupComposition = false;\n      _EndUI();\n    }\n    if (_koreanPopupComposition) _UpdateCompositionWindow(_pEditSessionContext);\n    _UpdateUI(*context, _status);\n    return S_OK;\n  }\n  if (ok) _cand->style().inline_preedit = config.inline_preedit;\n"),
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
