"""Patch a disposable, pinned upstream Weasel source tree for a server-only probe."""
import argparse
from pathlib import Path
import shutil
import subprocess

import standalone

UPSTREAM = "9cc96e20dc71b80876b12f689bb5863c76c2a7ed"

def edit(path, replacements):
    contents = path.read_bytes()
    separator = b"\r\n" if b"\r\n" in contents else b"\n"
    text = contents.decode("utf-8-sig").replace("\r\n", "\n")
    for original, replacement in replacements:
        if text.count(original) == 0:
            raise RuntimeError(f"Unexpected upstream source {path}: {original}")
        text = text.replace(original, replacement)
    signature = b"\xef\xbb\xbf" if contents.startswith(b"\xef\xbb\xbf") else b""
    path.write_bytes(signature + text.encode("utf-8").replace(b"\n", separator))

def apply_legacy_panel(root, source):
    for file in ("LegacyCandidatePanel.h", "legacy-panel-layout.h", "legacy-panel-actions.h"):
        shutil.copyfile(source / file, root / "WeaselUI" / file)
    # Optional context metadata; old binaries simply ignore unknown ctx keys.
    # Do not add fields to the serialized CandidateInfo archive.
    edit(root / "include/WeaselIPCData.h", [
        ("    cinfo.clear();", "    cinfo.clear();\n    koreanTotalCandidates = 0;"),
        ("    if (preedit == ctx.preedit && aux == ctx.aux && cinfo == ctx.cinfo)",
         "    if (preedit == ctx.preedit && aux == ctx.aux && cinfo == ctx.cinfo &&\n"
         "        koreanTotalCandidates == ctx.koreanTotalCandidates)"),
        ("  Text aux;\n  CandidateInfo cinfo;",
         "  Text aux;\n  CandidateInfo cinfo;\n  int koreanTotalCandidates = 0;"),
    ])
    edit(root / "WeaselIPC/ContextUpdater.cpp", [
        ('  if (k[1] == L"cand") {', """  if (k.size() == 2 && k[1] == L"korean_total_candidates") {
    if (value.empty() || value.size() > 9 ||
        value.find_first_not_of(L"0123456789") != std::wstring::npos) return;
    m_pTarget->p_context->koreanTotalCandidates = _wtoi(value.c_str());
    return;
  }
  if (k[1] == L"cand") {"""),
    ])
    edit(root / "WeaselUI/WeaselPanel.h", [
        ('#include "GdiplusBlur.h"', '#include "GdiplusBlur.h"\n#include "LegacyCandidatePanel.h"'),
        ("  MESSAGE_HANDLER(WM_LBUTTONDOWN, OnLeftClickedDown)",
         "  MESSAGE_HANDLER(WM_LBUTTONDOWN, OnLeftClickedDown)\n"
         "  MESSAGE_HANDLER(WM_RBUTTONUP, OnLegacyRightClicked)"),
        ("  LRESULT OnMouseWheel(", "  LRESULT OnLegacyRightClicked(UINT, WPARAM, LPARAM, BOOL&);\n"
         "  LRESULT OnMouseWheel("),
        ('  weasel::Layout* m_layout;', """  weasel::Layout* m_layout;
  koreanlegacy::LegacyLayout* m_legacyLayout = nullptr; // Same object as m_layout, if non-null.
  koreanlegacy::LegacyPainter m_legacyPainter;"""),
    ])
    edit(root / "WeaselUI/WeaselPanel.cpp", [
        ("delete m_layout;", """{
    // Upstream Layout does not have a virtual destructor.
    if (m_legacyLayout) delete m_legacyLayout;
    else delete m_layout;
  }"""),
        ("  m_layout = NULL;", "  m_layout = NULL;\n  m_legacyLayout = nullptr;"),
        ("  Layout* layout = NULL;", """  m_legacyLayout = nullptr;
  if (koreanlegacy::enabled(m_ctx, m_status)) {
    m_legacyLayout = new koreanlegacy::LegacyLayout(m_style, m_ctx, m_status, pDWR, m_inputPos);
    m_layout = m_legacyLayout;
    return;
  }
  Layout* layout = NULL;"""),
        ("  // prepare memDC\n  CDCHandle", """  if (!hide_candidates && m_legacyLayout && rcw.Width() > 0 && rcw.Height() > 0) {
    // The window, cursor positioning and candidate callbacks still belong
    // to Weasel. Only the opaque pixel buffer is rendered like Windows 1.2.
    BITMAPINFO info{};
    info.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
    info.bmiHeader.biWidth = rcw.Width();
    info.bmiHeader.biHeight = -rcw.Height();
    info.bmiHeader.biPlanes = 1;
    info.bmiHeader.biBitCount = 32;
    void* rgba = nullptr;
    HDC canvas = ::CreateCompatibleDC(dc);
    HBITMAP bitmap = canvas ? ::CreateDIBSection(canvas, &info, DIB_RGB_COLORS, &rgba, nullptr, 0)
                            : nullptr;
    if (bitmap) {
      HGDIOBJ old = ::SelectObject(canvas, bitmap);
      const auto& g = m_legacyLayout->geometry;
      if (g.width == rcw.Width() && g.height() == rcw.Height() &&
          m_legacyPainter.paint(canvas, static_cast<DWORD*>(rgba), *m_legacyLayout, m_ctx, m_style.font_point))
        _LayerUpdate(rcw, canvas);
      ::SelectObject(canvas, old);
      ::DeleteObject(bitmap);
    }
    if (canvas) ::DeleteDC(canvas);
    return;
  }
  // prepare memDC
  CDCHandle"""),
        ("  ::KillTimer(m_hWnd, AUTOREV_TIMER);\n  bar_scale_ = 1.0;",
         """  if (m_legacyLayout && _UICallback) {
    const int tab = koreanlegacy::tabAt(m_legacyLayout->geometry, m_legacyLayout->tabCount,
                                       point.x, point.y);
    if (tab >= 0) {
      size_t action = koreanlegacy::encodeAction(koreanlegacy::Action::Tab, tab);
      if (action) _UICallback(nullptr, &action, nullptr, nullptr);
      bHandled = true;
      return 0;
    }
  }
  ::KillTimer(m_hWnd, AUTOREV_TIMER);
  bar_scale_ = 1.0f;"""),
        ("LRESULT WeaselPanel::OnLeftClickedDown(",
         """LRESULT WeaselPanel::OnLegacyRightClicked(UINT, WPARAM, LPARAM lParam, BOOL& handled) {
  handled = false;
  if (!m_legacyLayout || hide_candidates || !_UICallback || m_legacyLayout->menu ||
      m_status.schema_id != L"korean_roman") return 0;
  const int row = koreanlegacy::rowAt(m_legacyLayout->geometry, GET_X_LPARAM(lParam), GET_Y_LPARAM(lParam));
  if (row < 0) return 0;
  size_t action = koreanlegacy::encodeAction(koreanlegacy::Action::OpenMenu, row);
  if (!action) return 0;
  _UICallback(nullptr, &action, nullptr, nullptr);
  handled = true;
  return 0;
}

LRESULT WeaselPanel::OnLeftClickedDown("""),
        ("    rect.InflateRect(DPI_SCALE(m_style.hilite_padding_x),",
         "    if (!m_legacyLayout) rect.InflateRect(DPI_SCALE(m_style.hilite_padding_x),"),
    ])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("weasel_root", type=Path)
    parser.add_argument("--standalone", action="store_true")
    args = parser.parse_args()
    root = args.weasel_root.resolve()
    rev = subprocess.check_output(["git", "-C", str(root), "rev-parse", "HEAD"], text=True).strip()
    if rev != UPSTREAM:
        raise SystemExit(f"Expected upstream Weasel {UPSTREAM}; saw {rev}")
    source = Path(__file__).resolve().parent
    server = root / "WeaselServer"
    for file in ("KoreanRomanHandler.h", "session.h", "legacy-panel-actions.h"):
        shutil.copyfile(source / file, server / file)
    for file in ("broker.cpp", "broker.h"):
        shutil.copyfile(source.parent / file, server / file)
    edit(server / "WeaselServerApp.h", [
        ("#include <RimeWithWeasel.h>", '#include "KoreanRomanHandler.h"'),
        ("std::unique_ptr<RimeWithWeaselHandler>", "std::unique_ptr<KoreanRomanHandler>"),
    ])
    edit(server / "WeaselServerApp.cpp", [
        ("std::make_unique<RimeWithWeaselHandler>(&m_ui)", "std::make_unique<KoreanRomanHandler>(&m_ui, true)"),
    ])
    # C++20 enables strict string literal constness in MSVC. The SCM's
    # SERVICE_TABLE_ENTRY still uses a writable TCHAR pointer.
    edit(server / "WeaselService.cpp", [
        ("  SERVICE_TABLE_ENTRY serviceTable[] = {{WEASEL_SERVICE_NAME, ServiceMain},",
         "  TCHAR serviceName[] = WEASEL_SERVICE_NAME;\n"
         "  SERVICE_TABLE_ENTRY serviceTable[] = {{serviceName, ServiceMain},"),
    ])
    edit(server / "WeaselServer.vcxproj", [
        ("<LanguageStandard>stdcpp17", "<LanguageStandard>stdcpp20"),
        ("imm32.lib;usp10.lib;rime.lib;", "imm32.lib;usp10.lib;rime.lib;ws2_32.lib;shell32.lib;ole32.lib;advapi32.lib;uuid.lib;"),
        ('    <ClCompile Include="WeaselServerApp.cpp" />',
         '''    <ClCompile Include="WeaselServerApp.cpp" />
    <ClCompile Include="broker.cpp">
      <PrecompiledHeader>NotUsing</PrecompiledHeader>
      <PreprocessorDefinitions>UNICODE;_UNICODE;NOMINMAX;%(PreprocessorDefinitions)</PreprocessorDefinitions>
    </ClCompile>'''),
    ])

    # An unformatted auxiliary line (the conjugation heading) must not reuse
    # the document preedit's range and widths. Keep the TSF preedit untouched.
    edit(root / "WeaselUI/StandardLayout.cpp", [
        ("  CSize size(0, 0);\n  if (!preedit.empty()) {",
         "  CSize size(0, 0);\n"
         "  if (&text == &_context.aux && !preedit.empty() && attrs.empty()) {\n"
         "    GetTextSizeDW(preedit, preedit.length(), pTextFormat, pDWR, &size);\n"
         "    return size;\n"
         "  }\n  if (!preedit.empty()) {"),
    ])
    edit(root / "WeaselUI/WeaselPanel.cpp", [
        ("    weasel::TextRange range = m_layout->GetPreeditRange();",
         "    weasel::TextRange range = (&text == &m_ctx.aux && text.attributes.empty())\n"
         "                                  ? weasel::TextRange()\n"
         "                                  : m_layout->GetPreeditRange();"),
    ])

    # The Windows settings slider stores a logical pixel height rather than
    # Weasel points. Retain normal point scaling for the numeric labels and
    # comments, but match the stable GDI height for body/preedit at each DPI.
    edit(root / "WeaselUI/DirectWriteResources.cpp", [
        ("const wstring& fontface, int fontpoint,\n",
         "const wstring& fontface, int fontpoint, float fontPixels,\n"),
        ("fontpoint * dpiScaleFontPoint, L\"\",",
         "fontPixels, L\"\","),
        ("""  init_font(font_face, font_point, pTextFormat, wrapping);
  init_font(font_face, font_point, pPreeditTextFormat, wrapping_preedit);
  init_font(label_font_face, label_font_point, pLabelTextFormat, wrapping);
  init_font(comment_font_face, comment_font_point, pCommentTextFormat,
            wrapping);""",
         """  const float bodyPixels = static_cast<float>(MulDiv(
      font_point, static_cast<int>(dpiScaleLayout * 96.0f + 0.5f), 96));
  init_font(font_face, font_point, bodyPixels, pTextFormat, wrapping);
  init_font(font_face, font_point, bodyPixels, pPreeditTextFormat, wrapping_preedit);
  init_font(label_font_face, label_font_point, label_font_point * dpiScaleFontPoint,
            pLabelTextFormat, wrapping);
  init_font(comment_font_face, comment_font_point, comment_font_point * dpiScaleFontPoint,
            pCommentTextFormat, wrapping);"""),
    ])

    if args.standalone:
        standalone.apply(root, edit)
        apply_legacy_panel(root, source)

if __name__ == "__main__":
    main()
