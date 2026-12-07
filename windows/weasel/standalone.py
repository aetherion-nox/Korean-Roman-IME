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
    # Standard Win32 Edit controls can terminate Korean inline composition
    # after each edit. Keep their preedit in TSF's candidate UI instead.
    # This is a control capability policy, not a Notepad process-name rule.
    edit(root / "WeaselTSF/EditSession.cpp", [
        ('#include "ResponseParser.h"\n', '#include "ResponseParser.h"\n\nnamespace {\nbool UsesLegacyEditStore() {\n  HWND focused = GetFocus();\n  if (!focused) {\n    GUITHREADINFO info{};\n    info.cbSize = sizeof(info);\n    if (GetGUIThreadInfo(GetCurrentThreadId(), &info))\n      focused = info.hwndFocus;\n  }\n  if (!focused) return false;\n  wchar_t name[32]{};\n  return GetClassNameW(focused, name, ARRAYSIZE(name)) > 0\n      && CompareStringOrdinal(name, -1, L"Edit", -1, TRUE) == CSTR_EQUAL;\n}\n}  // namespace\n'),
        ('  bool ok = m_client.GetResponseData(std::ref(parser));\n', '  bool ok = m_client.GetResponseData(std::ref(parser));\n  if (ok && config.inline_preedit && UsesLegacyEditStore()) {\n    config.inline_preedit = false;\n    _cand->style().inline_preedit = false;\n  } else if (ok) {\n    _cand->style().inline_preedit = config.inline_preedit;\n  }\n'),
    ])
    # Avoid selecting the stable installation's executable assets in the new
    # server; the engine's compatible per-user data is still intentionally shared.
    edit(root / "WeaselServer/WeaselServer.vcxproj", [
        ("UNICODE;_UNICODE;NOMINMAX;", "UNICODE;_UNICODE;NOMINMAX;KOREAN_ROMAN_WEASEL_PREVIEW;"),
    ])
