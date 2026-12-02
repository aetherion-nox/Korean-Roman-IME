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
}
