#include "session.h"
#include <cassert>
#include <iostream>
using namespace korean_weasel;

int main() {
    Session a, b;
    auto query = [](const std::wstring& in, bool jamo) -> std::optional<Results> {
        if (in == L"hangukx") return std::nullopt;
        Results result{jamo ? L"jamo" : L"한국", {}};
        for (int i = 0; i < 12; ++i)
            result.candidates.push_back({L"label" + std::to_wstring(i), L"result" + std::to_wstring(i), {}});
        return result;
    };
    assert(!a.page(false) && !a.commit());
    assert(a.update(L"hanguk", query));
    assert(b.raw.empty() && a.results.composition == L"한국");
    assert(a.append(L'x', query) && a.raw == L"hanguk");
    assert(a.page(true) && a.selected == 0);
    assert(a.page(false) && a.selected == 9 && a.pageEnd() == 12);
    assert(a.page(false) && a.selected == 9);
    assert(!a.choose(8) && a.composing());
    assert(a.choose(1) && a.pendingCommit == L"result10" && !a.composing());
    a.pendingCommit.clear();
    assert(!a.update(L"hangukx", query));
    assert(a.update(L"h", query) && a.erase(query) && !a.composing());
    // Stable mode follows the user across editors; a repeated toggle key must
    // not immediately undo the mode change.
    static_assert(jamoRomanChar(L'G', false) == L'g');
    static_assert(jamoRomanChar(L'g', true) == L'G');
    static_assert(jamoRomanChar(L'\'', true) == L'\'');
    KoreanMode mode;
    assert(!mode.jamo());
    assert(mode.toggleKey(false));
    assert(mode.toggleKey(false) && mode.jamo());
    assert(mode.toggleKey(true) && mode.jamo());
    assert(mode.sync(b) && b.jamo);
    assert(mode.toggleKey(false) && !mode.jamo());
    assert(mode.toggleKey(true));
    assert(!mode.toggleKey(false, false)); // Do not consume Caps in English.
    assert(b.jamo);
    assert(!mode.toggleKey(true, false));
    assert(mode.toggleKey(false) && mode.jamo());
    assert(mode.toggleKey(true));
    assert(b.append(L'h', query) && b.results.composition == L"jamo");
    assert(b.move(false) && b.commit(L",") && b.pendingCommit == L"result1,");
    assert(a.update(L"hanguk", query));
    assert(a.highlight(3));
    Results actions{L"한국", {{L"form A", L"first", L"A"}, {L"form B1", L"second", L"B"},
                               {L"form B2", L"third", L"B"}}};
    assert(a.openMenu(actions, L"B") && a.selected == 1);
    assert(a.nextStyle(true) && a.selected == 0);
    assert(a.nextStyle(false) && a.selected == 1);
    assert(a.backFromMenu() && a.selected == 3 && a.results.candidates.size() == 12);
    assert(a.openMenu(actions, L"A") && a.choose(2) && a.pendingCommit == L"third");
    assert(!a.menuOpen() && !a.composing());
    std::cout << "Weasel session bridge checks passed\n";
}
