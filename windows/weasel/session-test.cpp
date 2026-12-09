#include "session.h"
#include <cassert>
#include <iostream>
using namespace korean_weasel;

int main() {
    Session a, b;
    auto query = [](const std::wstring& in, bool jamo) -> std::optional<Results> {
        if (in == L"hangukx") return std::nullopt;
        Results result{jamo ? L"jamo" : L"\ud55c\uad6d", {}, false, {}, {}, {}};
        for (int i = 0; i < 12; ++i)
            result.candidates.push_back({L"label" + std::to_wstring(i), L"result" + std::to_wstring(i), {}});
        return result;
    };
    assert(!a.page(false) && !a.commit());
    assert(a.update(L"hanguk", query));
    assert(b.raw.empty() && a.results.composition == L"\ud55c\uad6d");
    assert(a.append(L'x', query) && a.raw == L"hanguk");
    assert(a.page(true) && a.selected == 0);
    assert(a.page(false) && a.selected == 9 && a.pageEnd() == 12);
    assert(a.page(false) && a.selected == 9);
    assert(!a.choose(8) && a.composing());
    assert(a.choose(1) && a.pendingCommit == L"result10" && !a.composing());
    a.pendingCommit.clear();
    assert(!a.update(L"hangukx", query));
    assert(a.update(L"h", query) && a.erase(query) && !a.composing());
    b.jamo = true;
    assert(b.append(L'h', query) && b.results.composition == L"jamo");
    assert(b.move(false) && b.commit(L",") && b.pendingCommit == L"result1,");
    assert(a.update(L"hanguk", query));
    assert(a.highlight(3));
    Results actions{L"\ud55c\uad6d", {{L"origin", L"root", L""},
        {L"z-past \u00b7 first", L"first", L"Z"}, {L"a-present \u00b7 a", L"a", L"Z"},
        {L"z-past \u00b7 second", L"second", L"B"}, {L"a-present \u00b7 third", L"third", L"B"}},
        false, L"Origin", L"Forms help", L"Actions help"};
    assert(a.openMenu(actions, L"B") && a.selected == 3);
    assert(a.menuHeader().starts_with(L"Forms help\n"));
    assert(a.categoryHeader() == L"Origin   \u2502   Z   \u2502   \u3010B\u3011");
    assert(a.pageBegin() == 3 && a.pageEnd() == 5 && a.currentPage() == 0 && a.lastPage());
    assert(a.results.candidates[a.pageBegin()].label == L"z-past \u00b7 second");
    assert(a.results.candidates[a.pageBegin() + 1].label == L"a-present \u00b7 third");
    assert(!a.highlight(2));
    assert(a.move(false) && a.selected == 4);
    assert(a.move(false) && a.selected == 4);
    assert(a.nextStyle(true) && a.selected == 2); // Same form on first visit.
    assert(a.categoryHeader() == L"Origin   \u2502   \u3010Z\u3011   \u2502   B");
    assert(a.page(true) && a.selected == 2); // A page binding cannot leave its tab.
    assert(a.nextStyle(true) && a.selected == 0);
    assert(a.nextStyle(true) && a.selected == 0); // Stop at first tab.
    assert(a.categoryHeader() == L"\u3010Origin\u3011   \u2502   Z   \u2502   B");
    assert(a.nextStyle(false) && a.selected == 2); // Restore each tab's selection.
    assert(a.backFromMenu() && a.selected == 3 && a.results.candidates.size() == 12);
    assert(a.categoryHeader().empty() && a.menuHeader().empty());
    assert(a.openMenu(actions, L"B") && a.choose(1) && a.pendingCommit == L"third");
    assert(a.update(L"hanguk", query));
    Results many{L"test", {{L"origin", L"root", L""}}, false, L"Origin", L"Forms help", L"Actions help"};
    for (int i = 0; i < 11; ++i)
        many.candidates.push_back({L"form", L"many" + std::to_wstring(i), L"Many"});
    assert(a.openMenu(many, L"Many") && a.pageBegin() == 1 && a.pageEnd() == 10);
    assert(a.page(false) && a.pageBegin() == 10 && a.pageEnd() == 12 && a.currentPage() == 1);
    assert(!a.highlight(2));
    assert(a.page(false) && a.pageBegin() == 10);
    assert(a.choose(1) && a.pendingCommit == L"many10");
    assert(a.update(L"hanguk", query));
    Results single{L"test", {{L"origin", L"root", L""}}, false, L"Origin", L"Forms help", L"Actions help"};
    assert(a.openMenu(single, L"") && a.categoryHeader().empty());
    assert(a.menuHeader() == L"Actions help");
    assert(a.nextStyle(false) && a.selected == 0);
    assert(a.choose(0) && a.pendingCommit == L"root");
    assert(!a.menuOpen() && !a.composing());
    std::cout << "Weasel session bridge checks passed\n";
}
