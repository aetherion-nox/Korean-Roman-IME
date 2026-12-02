#include "panel-navigation.h"

static_assert(panel::firstRow(0, 9) == 0);
static_assert(panel::firstRow(8, 9) == 0);
static_assert(panel::firstRow(9, 9) == 9);
static_assert(panel::visibleRows(14, 9, 9) == 5);
static_assert(panel::visibleRows(14, 8, 9) == 9);
static_assert(panel::visibleRows(0, 0, 9) == 0);
static_assert(panel::moveSelection(0, 10, -1, true) == 0);
static_assert(panel::moveSelection(9, 10, 1, true) == 9);
static_assert(panel::moveSelection(8, 10, 1, true) == 9);
static_assert(panel::moveSelection(0, 10, -1, false) == 9);
static_assert(panel::moveSelection(9, 10, 1, false) == 0);
static_assert(panel::moveSelection(0, 0, 1, true) == 0);

int main() { return 0; }
