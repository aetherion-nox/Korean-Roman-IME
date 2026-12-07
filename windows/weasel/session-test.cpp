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
            result.candidates.push_back({L"label" + std::to_wstring(i), L"result" + std::to_wstring(i)});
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
    b.jamo = true;
    assert(b.append(L'h', query) && b.results.composition == L"jamo");
    assert(b.move(false) && b.commit(L",") && b.pendingCommit == L"result1,");
    std::cout << "Weasel session bridge checks passed\n";
}
