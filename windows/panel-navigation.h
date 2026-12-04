#pragma once
#include <algorithm>

namespace panel {
constexpr int firstRow(int selection, int pageSize) {
    return selection / pageSize * pageSize;
}
constexpr int visibleRows(int count, int selection, int pageSize) {
    return std::clamp(count - firstRow(selection, pageSize), 0, pageSize);
}
constexpr int moveSelection(int selection, int count, int direction, bool menu) {
    if (count <= 0) return 0;
    return menu ? std::clamp(selection + direction, 0, count - 1)
                : (selection + (direction > 0 ? 1 : count - 1)) % count;
}

constexpr int pageCount(int count, int pageSize) {
    return count > 0 && pageSize > 0 ? 1 + (count - 1) / pageSize : 0;
}
constexpr bool canPage(int count, int pageSize, bool korean, bool ready, bool notSeparator) {
    return korean && ready && notSeparator && pageCount(count, pageSize) > 1;
}
enum class PagingKey { Other, MainMinus, MainPlus };
constexpr PagingKey physicalPagingKey(unsigned vk, unsigned scan, bool extended) {
    if (vk == 0xbd || (!extended && scan == 0x0c)) return PagingKey::MainMinus; // VK_OEM_MINUS
    if (vk == 0xbb || (!extended && scan == 0x0d)) return PagingKey::MainPlus;  // VK_OEM_PLUS
    return PagingKey::Other;
}
constexpr int pagingBinding(PagingKey key, unsigned text, unsigned previous, unsigned next) {
    // An explicit custom mapping wins over the default physical-key shortcut.
    if (previous != '-' && text == previous) return -1;
    if (next != '+' && text == next) return 1;
    if (key == PagingKey::MainMinus) return previous == '-' ? -1 : 0;
    if (key == PagingKey::MainPlus) return next == '+' ? 1 : 0;
    // Keep numpad +/- and explicitly configured characters/PageUp/PageDown.
    if (text == previous) return -1;
    if (text == next) return 1;
    return 0;
}
constexpr int movePage(int selection, int count, int pageSize, int direction) {
    const int pages = pageCount(count, pageSize);
    if (pages <= 1) return selection;
    const int current = selection / pageSize;
    const int target = std::clamp(current + (direction > 0 ? 1 : -1), 0, pages - 1);
    return std::min(count - 1, target * pageSize + selection % pageSize);
}
}
