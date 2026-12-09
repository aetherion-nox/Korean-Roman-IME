// SPDX-License-Identifier: GPL-3.0-only
#pragma once
#include <algorithm>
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
