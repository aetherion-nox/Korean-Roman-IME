#pragma once
#include <algorithm>
#include <cstddef>
#include <optional>
#include <string>
#include <utility>
#include <vector>

namespace korean_weasel {
struct Candidate {
    std::wstring label, output;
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

    bool composing() const { return !raw.empty(); }
    std::size_t pageBegin() const { return selected / pageSize * pageSize; }
    std::size_t pageEnd() const { return (std::min)(pageBegin() + pageSize, results.candidates.size()); }
    const std::wstring& selectedOutput() const {
        return selected < results.candidates.size() ? results.candidates[selected].output : results.composition;
    }
    void clear() { raw.clear(); results = {}; selected = 0; }
    template<class Lookup>
    bool update(std::wstring input, Lookup&& lookup) {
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
}
