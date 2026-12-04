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
constexpr int pagingBinding(unsigned binding, unsigned previous, unsigned next) {
    if (binding == previous) return -1;
    if (binding == next || (next == '+' && binding == '=')) return 1;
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
