// SPDX-License-Identifier: GPL-3.0-only
#pragma once
#include "StandardLayout.h"
#include "legacy-panel-layout.h"

namespace koreanlegacy {
inline bool enabled(const weasel::Context& context, const weasel::Status& status) {
    return status.composing && !context.cinfo.candies.empty() &&
           (status.schema_id == L"korean_roman" || status.schema_id == L"korean_jamo");
}
inline CRect rect(Box box) { return {box.left, box.top, box.right, box.bottom}; }

class LegacyLayout final : public weasel::StandardLayout {
public:
    Geometry geometry;
    const bool menu, tabs;
    LegacyLayout(const weasel::UIStyle& style, const weasel::Context& context,
                 const weasel::Status& status, weasel::PDWR dwrite, const RECT& anchor)
        : StandardLayout(style, context, status, dwrite),
          menu(!context.aux.str.empty()), tabs(context.aux.str.find(L'\n') != std::wstring::npos) {
        MONITORINFO monitor{sizeof(monitor)};
        if (!GetMonitorInfoW(MonitorFromRect(&anchor, MONITOR_DEFAULTTONEAREST), &monitor))
            monitor.rcWork = RECT{0, 0, 1920, 1080};
        const int dpi = dwrite ? static_cast<int>(dwrite->dpiScaleLayout * 96.0f + 0.5f) : 96;
        const auto& info = context.cinfo;
        geometry = layout(monitor.rcWork.right - monitor.rcWork.left,
                          monitor.rcWork.bottom - monitor.rcWork.top, (std::max)(dpi, 1),
                          (std::max)(style.font_point, 1), static_cast<int>(info.candies.size()),
                          menu, tabs, info.totalPages > 1);
    }
    void DoLayout(CDCHandle, weasel::PDWR) override {
        offsetX = offsetY = 0;
        _contentSize = CSize(geometry.width, geometry.height());
        _bgRect = _contentRect = CRect(0, 0, _contentSize.cx, _contentSize.cy);
        _preeditRect.SetRectEmpty();
        _auxiliaryRect = CRect(0, 0, geometry.width, geometry.header);
        _prePageRect.SetRectEmpty();
        _nextPageRect.SetRectEmpty();
        _statusIconRect.SetRectEmpty();
        _highlightRect.SetRectEmpty();
        for (int i = 0; i < geometry.count && i < weasel::MAX_CANDIDATES_COUNT; ++i) {
            _candidateRects[i] = rect(geometry.row(i));
            if (i == id) _highlightRect = _candidateRects[i];
        }
    }
    bool ShouldDisplayStatusIcon() const override { return false; }
};

class LegacyPainter {
    HFONT font_ = nullptr;
    int pixels_ = 0;
    static void text(HDC canvas, std::wstring_view value, RECT bounds, UINT flags) {
        if (!value.empty() && bounds.right > bounds.left && bounds.bottom > bounds.top)
            DrawTextW(canvas, value.data(), static_cast<int>(value.size()), &bounds, flags | DT_NOPREFIX);
    }
    static void header(HDC canvas, const LegacyLayout& panel, std::wstring_view value) {
        const auto& g = panel.geometry;
        RECT background{0, 0, g.width, g.header};
        FillRect(canvas, &background, GetSysColorBrush(COLOR_BTNFACE));
        const auto breakAt = value.find(L'\n');
        const int pad = scaled(10, g.dpi);
        SetTextColor(canvas, GetSysColor(COLOR_BTNTEXT));
        text(canvas, value.substr(0, breakAt), RECT{pad, scaled(4, g.dpi), g.width - pad, g.heading},
             DT_WORDBREAK | DT_END_ELLIPSIS);
        if (!panel.tabs || breakAt == std::wstring_view::npos) return;
        constexpr std::wstring_view separation = L"   \u2502   ";
        auto categories = value.substr(breakAt + 1);
        int count = 1;
        for (auto start = categories.find(separation); start != std::wstring_view::npos;
             start = categories.find(separation, start + separation.size())) ++count;
        for (int i = 0; i < count; ++i) {
            const auto next = categories.find(separation);
            auto tab = categories.substr(0, next);
            RECT area{g.width * i / count, g.heading, g.width * (i + 1) / count, g.header};
            const bool active = tab.size() >= 2 && tab.front() == L'\u3010' && tab.back() == L'\u3011';
            if (active) { tab.remove_prefix(1); tab.remove_suffix(1); }
            FillRect(canvas, &area, GetSysColorBrush(active ? COLOR_HIGHLIGHT : COLOR_BTNFACE));
            SetTextColor(canvas, GetSysColor(active ? COLOR_HIGHLIGHTTEXT : COLOR_BTNTEXT));
            text(canvas, tab, area, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS);
            if (next == std::wstring_view::npos) break;
            categories.remove_prefix(next + separation.size());
        }
    }
public:
    ~LegacyPainter() { if (font_) DeleteObject(font_); }
    bool paint(HDC canvas, DWORD* rgba, const LegacyLayout& panel, const weasel::Context& context,
               int size) {
        const auto& g = panel.geometry;
        if (!rgba || g.width <= 0 || g.height() <= 0) return false;
        const int pixels = scaled(size, g.dpi);
        if (!font_ || pixels != pixels_) {
            if (font_) DeleteObject(font_);
            font_ = CreateFontW(-pixels, 0, 0, 0, FW_SEMIBOLD, FALSE, FALSE, FALSE,
                DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                DEFAULT_PITCH, L"Malgun Gothic");
            pixels_ = pixels;
        }
        const HGDIOBJ previous = SelectObject(canvas, GetStockObject(DEFAULT_GUI_FONT));
        const int oldBackground = SetBkMode(canvas, TRANSPARENT);
        const COLORREF oldColor = GetTextColor(canvas);
        const auto& cand = context.cinfo;
        if (panel.menu) header(canvas, panel, context.aux.str);
        constexpr UINT line = DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS;
        for (int i = 0; i < g.count; ++i) {
            const bool active = i == cand.highlighted;
            const RECT bounds = rect(g.row(i));
            FillRect(canvas, &bounds, GetSysColorBrush(active ? COLOR_HIGHLIGHT : COLOR_WINDOW));
            SetTextColor(canvas, GetSysColor(active ? COLOR_HIGHLIGHTTEXT : COLOR_WINDOWTEXT));
            const bool hasStyle = static_cast<size_t>(i) < cand.comments.size() &&
                                  !cand.comments[i].str.empty();
            const auto parts = label(cand.candies[i].str, panel.menu, hasStyle);
            const auto cols = columns(g, i, panel.menu, !parts.detail.empty());
            text(canvas, std::to_wstring(i + 1), rect(cols.badge), line);
            text(canvas, parts.detail, rect(cols.detail), line);
            if (font_) SelectObject(canvas, font_);
            text(canvas, parts.text, rect(cols.text), line);
            if (font_) SelectObject(canvas, GetStockObject(DEFAULT_GUI_FONT));
        }
        if (g.footer) {
            RECT footer{0, g.height() - g.footer, g.width, g.height()};
            FillRect(canvas, &footer, GetSysColorBrush(COLOR_BTNFACE));
            SetTextColor(canvas, GetSysColor(COLOR_BTNTEXT));
            const auto page = std::to_wstring(cand.currentPage + 1) + L" / " + std::to_wstring(cand.totalPages);
            text(canvas, page, footer, DT_SINGLELINE | DT_VCENTER | DT_CENTER);
        }
        const RECT frame{0, 0, g.width, g.height()};
        FrameRect(canvas, &frame, GetSysColorBrush(COLOR_WINDOWFRAME));
        SelectObject(canvas, previous);
        SetBkMode(canvas, oldBackground);
        SetTextColor(canvas, oldColor);
        GdiFlush();
        // GDI does not preserve alpha while drawing. The legacy popup is opaque.
        for (size_t i = 0, n = static_cast<size_t>(g.width) * g.height(); i < n; ++i) rgba[i] |= 0xff000000u;
        return true;
    }
};
}
