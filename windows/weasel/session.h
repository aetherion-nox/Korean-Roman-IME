#pragma once
#include <algorithm>
#include <cstddef>
#include <optional>
#include <string>
#include <utility>
#include <vector>

namespace korean_weasel {
struct Candidate {
    std::wstring label, output, style;
};
struct Results {
    std::wstring composition;
    std::vector<Candidate> candidates;
    bool initializing = false;
};
struct Session {
    static constexpr std::size_t pageSize = 9;
    static constexpr std::size_t maxInput = 160;
    std::wstring raw, pendingCommit;
    Results results;
    std::size_t selected = 0;
    bool english = false, jamo = false;
    std::optional<Results> menuBase;
    std::size_t menuBaseSelection = 0;

    bool menuOpen() const { return menuBase.has_value(); }
    bool openMenu(Results menu, const std::wstring& preferredStyle) {
        if (!composing() || menuOpen() || menu.candidates.empty()) return false;
        menuBaseSelection = selected;
        menuBase = std::move(results);
        results = std::move(menu);
        selected = 0;
        if (!preferredStyle.empty()) {
            auto first = std::find_if(results.candidates.begin(), results.candidates.end(),
                [&](const Candidate& c) { return c.style == preferredStyle; });
            if (first != results.candidates.end()) selected = static_cast<std::size_t>(first - results.candidates.begin());
        }
        return true;
    }
    bool backFromMenu() {
        if (!menuOpen()) return false;
        results = std::move(*menuBase);
        menuBase.reset();
        selected = menuBaseSelection;
        return true;
    }
    bool nextStyle(bool previous) {
        if (!menuOpen() || selected >= results.candidates.size()) return false;
        const auto& current = results.candidates[selected].style;
        std::size_t first = selected;
        while (first > 0 && results.candidates[first - 1].style == current) --first;
        if (previous) {
            if (first == 0) return true;
            const auto& prior = results.candidates[first - 1].style;
            --first;
            while (first > 0 && results.candidates[first - 1].style == prior) --first;
        } else {
            while (first < results.candidates.size() && results.candidates[first].style == current) ++first;
            if (first == results.candidates.size()) return true;
        }
        selected = first;
        return true;
    }

    bool composing() const { return !raw.empty(); }
    std::size_t pageBegin() const { return selected / pageSize * pageSize; }
    std::size_t pageEnd() const { return (std::min)(pageBegin() + pageSize, results.candidates.size()); }
    const std::wstring& selectedOutput() const {
        return selected < results.candidates.size() ? results.candidates[selected].output : results.composition;
    }
    void clear() { raw.clear(); results = {}; selected = 0; menuBase.reset(); }
    template<class Lookup>
    bool update(std::wstring input, Lookup&& lookup) {
        if (menuOpen()) backFromMenu();
        if (input.empty()) { clear(); return true; }
        if (input.size() > maxInput) return true;
        auto reply = lookup(input, jamo);
        // Don't overwrite a visible composition or fabricate results on a transport failure.
        if (!reply) return composing();
        raw = std::move(input);
        results = std::move(*reply);
        selected = 0;
        return true;
    }
    template<class Lookup>
    bool append(wchar_t ch, Lookup&& lookup) { return update(raw + ch, lookup); }
    template<class Lookup>
    bool erase(Lookup&& lookup) {
        return composing() && update(raw.substr(0, raw.size() - 1), lookup);
    }
    bool page(bool previous) {
        if (!composing()) return false;
        const auto begin = pageBegin();
        if (previous && begin >= pageSize) selected = begin - pageSize;
        if (!previous && begin + pageSize < results.candidates.size()) selected = begin + pageSize;
        return true; // Catch bound keys at either boundary, without committing or outputting punctuation.
    }
    bool highlight(std::size_t index) {
        if (index >= pageSize || pageBegin() + index >= pageEnd()) return false;
        selected = pageBegin() + index;
        return true;
    }
    bool move(bool previous) {
        if (!composing()) return false;
        if (previous && selected > 0) --selected;
        if (!previous && selected + 1 < results.candidates.size()) ++selected;
        return true;
    }
    bool commit(const std::wstring& suffix = {}) {
        if (!composing() || selectedOutput().empty()) return false;
        pendingCommit = selectedOutput() + suffix;
        clear();
        return true;
    }
    bool choose(std::size_t index) { return highlight(index) && commit(); }
};
// In stable Korean-letter mode only physical Shift controls Roman casing;
// Caps Lock is a mode key and must not uppercase the raw candidate.
constexpr wchar_t jamoRomanChar(wchar_t ch, bool shifted) {
    if (!shifted && ch >= L'A' && ch <= L'Z') return ch + (L'a' - L'A');
    if (shifted && ch >= L'a' && ch <= L'z') return ch - (L'a' - L'A');
    return ch;
}

// Choice of standalone letters follows the active user, not an ephemeral
// Weasel session ID. Never swap a live candidate list to a different mode.
class KoreanMode {
    bool jamo_ = false, held_ = false;
public:
    bool jamo() const { return jamo_; }
    void keyUp() { held_ = false; }
    template<class BeforeSwitch>
    bool toggleKey(bool released, bool enabled, BeforeSwitch&& beforeSwitch) {
        if (released) { keyUp(); return enabled; }
        if (!enabled) return false;
        if (!std::exchange(held_, true) && beforeSwitch()) jamo_ = !jamo_;
        return true;
    }
    bool toggleKey(bool released, bool enabled = true) {
        return toggleKey(released, enabled, [] { return true; });
    }
    bool sync(Session& session) const {
        if (session.composing() || session.jamo == jamo_) return false;
        session.jamo = jamo_;
        return true;
    }
};
}
