#include "legacy-panel-layout.h"
#include "legacy-panel-actions.h"
#include <cassert>
#include <iostream>
using namespace koreanlegacy;

int main() {
    constexpr auto normal = layout(1920, 1080, 96, 26, 9, false, false, true);
    static_assert(normal.width == 375 && normal.rowHeight == 40 && normal.header == 0 && normal.height() == 384);
    static_assert(normal.row(8).top == 320 && normal.row(8).bottom == 360);
    const auto c = columns(normal, 0, false, true);
    assert(c.badge.left == 8 && c.text.left == c.badge.right && c.detail.left == 256 && c.text.right == 248);
    constexpr auto styles = layout(1600, 960, 144, 26, 4, true, true, false);
    static_assert(styles.width == 825 && styles.rowHeight == 60 && styles.header == 98 && styles.heading == 57);
    constexpr auto narrow = layout(250, 475, 144, 56, 9, false, false, true);
    static_assert(narrow.width == 250 && narrow.height() <= 475 && narrow.row(8).bottom > narrow.row(8).top);
    assert(label(L"\ud55c\uad6d \u00b7 \u97d3\u570b", false, false).detail == L"\u97d3\u570b");
    assert(label(L"Form \u00b7 Past \u00b7 \ud588\uc5b4\uc694", true, true).text == L"\ud588\uc5b4\uc694");
    assert(label(L"Origin \u00b7 \ud558\ub2e4", true, false).detail == L"Origin");
    assert(label(L"Plain", false, false).text == L"Plain");
    static_assert(tabCount(L"First   \u2502   Second   \u2502   Third") == 3);
    static_assert(tabAt(styles, 3, 0, 56) == -1 && tabAt(styles, 3, 0, 57) == 0);
    static_assert(tabAt(styles, 3, 824, 97) == 2 && tabAt(styles, 3, 824, 98) == -1);
    constexpr Geometry odd{5, 3, 1, 4, 2, 0, 96};
    static_assert(tabBounds(odd, 1, 2).left == 2 && tabAt(odd, 2, 2, 1) == 1);
    static_assert(rowAt(normal, 374, 359) == 8 && rowAt(normal, 374, 360) == -1);
    static_assert(rowAt(normal, -1, 30) == -1 && rowAt(styles, 40, 97) == -1);
    static_assert(encodeAction(Action::Tab, 16) == 0);
    static_assert(decodeAction(8).type == Action::None);
    static_assert(decodeAction(encodeAction(Action::Tab, 2)).index == 2);
    static_assert(decodeAction(encodeAction(Action::OpenMenu, 8)).type == Action::OpenMenu);
    static_assert(decodeAction(actionBase + 2 * actionSlots).type == Action::None);
    assert(footerText(1, 3, 23) == L"2 / 3   \u00b7   23");
    assert(footerText(1, 3, 0) == L"2 / 3"); // Older preview server.
    std::cout << "Legacy candidate layout and text projection passed\n";
}
