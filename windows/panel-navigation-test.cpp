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

static_assert(panel::pageCount(0, 9) == 0);
static_assert(panel::pageCount(9, 9) == 1);
static_assert(panel::pageCount(10, 9) == 2);
static_assert(panel::pageCount(49, 9) == 6);
static_assert(panel::movePage(0, 49, 9, 1) == 9);
static_assert(panel::movePage(0, 49, 9, -1) == 0);
static_assert(panel::movePage(44, 49, 9, 1) == 48);
static_assert(panel::movePage(45, 49, 9, 1) == 45);
static_assert(panel::movePage(8, 9, 9, 1) == 8);
static_assert(panel::movePage(8, 9, 9, -1) == 8);
static_assert(panel::movePage(9, 49, 9, -1) == 0);
static_assert(panel::movePage(48, 49, 9, -1) == 39);
static_assert(!panel::canPage(49, 9, false, true, true));
static_assert(!panel::canPage(49, 9, true, false, true));
static_assert(!panel::canPage(49, 9, true, true, false));
static_assert(panel::canPage(49, 9, true, true, true));

static_assert(panel::pagingBinding('-', '-', '+') == -1);
static_assert(panel::pagingBinding('=', '-', '+') == 1);
static_assert(panel::pagingBinding('+', '-', '+') == 1);
static_assert(panel::pagingBinding('=', '=', '+') == -1);
static_assert(panel::pagingBinding('=', '-', ']') == 0);
static_assert(panel::movePage(0, 9, 9, panel::pagingBinding('=', '-', '+')) == 0);

int main() { return 0; }
