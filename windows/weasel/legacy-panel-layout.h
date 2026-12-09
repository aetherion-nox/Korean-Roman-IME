// SPDX-License-Identifier: GPL-3.0-only
#pragma once
#include <algorithm>
#include <string>
#include <string_view>

namespace koreanlegacy {
struct Box { int left, top, right, bottom; };
struct Columns { Box badge, text, detail; };
struct Geometry {
    int width, header, heading, rowHeight, count, footer, dpi;
    constexpr Box row(int index) const {
        const int top = header + index * rowHeight;
        return {0, top, width, top + rowHeight};
    }
    constexpr int height() const { return header + rowHeight * count + footer; }
};
inline constexpr std::wstring_view tabSeparator = L"   \u2502   ";
constexpr std::wstring_view tabsFromHeader(std::wstring_view header) {
    const auto after = header.find(L'\n');
    return after == std::wstring_view::npos ? std::wstring_view{} : header.substr(after + 1);
}
constexpr int tabCount(std::wstring_view categories) {
    if (categories.empty()) return 0;
    int count = 1;
    for (auto at = categories.find(tabSeparator); at != std::wstring_view::npos;
         at = categories.find(tabSeparator, at + tabSeparator.size())) ++count;
    return count;
}
constexpr Box tabBounds(const Geometry& g, int tab, int count) {
    return {g.width * tab / count, g.heading, g.width * (tab + 1) / count, g.header};
}
constexpr int tabAt(const Geometry& g, int tabs, int x, int y) {
    if (tabs < 2 || g.width < tabs || x < 0 || x >= g.width || y < g.heading || y >= g.header)
        return -1;
    // Exact inverse of the floor-division bounds used for drawing.
    return ((x + 1) * tabs - 1) / g.width;
}
constexpr int rowAt(const Geometry& g, int x, int y) {
    if (g.rowHeight <= 0 || x < 0 || x >= g.width || y < g.header ||
        y >= g.header + g.rowHeight * g.count) return -1;
    return (y - g.header) / g.rowHeight;
}
inline std::wstring footerText(int pageIndex, int pages, int candidateCount) {
    auto page = std::to_wstring(pageIndex + 1) + L" / " + std::to_wstring(pages);
    if (candidateCount > 0) page += L"   \u00b7   " + std::to_wstring(candidateCount);
    return page;
}
constexpr int scaled(int logical, int dpi) {
    return (logical * dpi + 48) / 96; // Positive MulDiv(logical, dpi, 96).
}
constexpr Geometry layout(int workWidth, int workHeight, int dpi, int font, int rows,
                          bool menu, bool tabs, bool multiPage) {
    const int head = menu ? scaled(tabs ? 65 : 38, dpi) : 0;
    const int hint = menu ? scaled(38, dpi) : 0;
    const int foot = !menu && multiPage ? scaled(24, dpi) : 0;
    // A regular monitor uses the legacy height exactly. On a small work area
    // fit every selectable row; don't silently crop Weasel's current page.
    const int fit = (std::max)(1, (workHeight - head - foot) / (std::max)(1, rows));
    return {(std::min)(scaled(tabs ? 550 : 375, dpi), workWidth), head, hint,
            (std::min)(scaled(font + 14, dpi), fit), rows, foot, dpi};
}
constexpr Columns columns(const Geometry& geometry, int index, bool menu, bool hasDetail) {
    Box row = geometry.row(index);
    row.left += scaled(8, geometry.dpi);
    row.right = (std::max)(row.left, row.right - scaled(7, geometry.dpi));
    Box badge = row;
    badge.right = (std::min)(row.right, badge.left + scaled(21, geometry.dpi));
    row.left = badge.right;
    Box detail{};
    if (hasDetail) {
        detail = row;
        detail.left = row.left + (row.right - row.left) * (menu ? 55 : 67) / 100;
        row.right = (std::max)(row.left, detail.left - scaled(8, geometry.dpi));
    }
    return {badge, row, detail};
}
struct Label { std::wstring_view text, detail; };
constexpr Label label(std::wstring_view raw, bool menu, bool style) {
    constexpr std::wstring_view separator = L" \u00b7 ";
    auto pos = menu && style ? raw.rfind(separator) : raw.find(separator);
    if (pos == std::wstring_view::npos) return {raw, {}};
    return menu ? Label{raw.substr(pos + separator.size()), raw.substr(0, pos)}
                : Label{raw.substr(0, pos), raw.substr(pos + separator.size())};
}
}
