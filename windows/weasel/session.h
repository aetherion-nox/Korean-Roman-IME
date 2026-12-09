#pragma once
#include <algorithm>
#include <cstddef>
#include <optional>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace korean_weasel {
// A/B probe only: test stock Weasel's default popup preedit for these clients
// without changing the preedit policy for Chrome, Search, or other apps.
constexpr bool isWechatSession(std::wstring_view raw) {
    constexpr std::wstring_view key = L"session.client_app=";
    while (!raw.empty()) {
        auto end = raw.find(L'\n');
        auto line = raw.substr(0, end);
        if (!line.empty() && line.back() == L'\r') line.remove_suffix(1);
        if (line == L".") break;
        if (line.starts_with(key)) {
            line.remove_prefix(key.size());
            constexpr std::wstring_view weixin = L"weixin.exe", wechat = L"wechat.exe";
            if (line.size() != weixin.size()) return false;
            wchar_t name[10]{};
            for (size_t i = 0; i < line.size(); ++i) {
                const auto c = line[i];
                name[i] = c >= L'A' && c <= L'Z' ? c + (L'a' - L'A') : c;
            }
            const std::wstring_view lower(name, line.size());
            return lower == weixin || lower == wechat;
        }
        if (end == std::wstring_view::npos) break;
        raw.remove_prefix(end + 1);
    }
    return false;
}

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
}
