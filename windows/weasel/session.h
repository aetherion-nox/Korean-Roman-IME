#pragma once
#include <algorithm>
#include <cstddef>
#include <optional>
#include <string>
#include <string_view>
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
    std::wstring originsTab, styleHelp, actionHelp;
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

    struct Category {
        std::size_t begin, end;
        std::optional<std::size_t> selection = std::nullopt;
    };
    std::vector<Category> categories;
    std::size_t activeCategory = 0;

    bool menuOpen() const { return menuBase.has_value(); }
    std::wstring categoryHeader() const {
        if (categories.size() <= 1) return {};
        std::wstring header;
        for (std::size_t i = 0; i < categories.size(); ++i) {
            if (i) header += L"   \u2502   ";
            if (i == activeCategory) header += L"\u3010";
            const auto& style = results.candidates[categories[i].begin].style;
            header += style.empty() ? results.originsTab : style;
            if (i == activeCategory) header += L"\u3011";
        }
        return header;
    }
    std::wstring menuHeader() const {
        if (!menuOpen()) return {};
        const auto header = categoryHeader();
        if (header.empty()) return results.actionHelp;
        return results.styleHelp.empty() ? header : results.styleHelp + L"\n" + header;
    }
    bool openMenu(Results menu, const std::wstring& preferredStyle) {
        if (!composing() || menuOpen() || menu.candidates.empty()) return false;
        menuBaseSelection = selected;
        menuBase = std::move(results);
        results = std::move(menu);
        selected = 0;
        activeCategory = 0;
        categories.clear();
        for (std::size_t i = 0; i < results.candidates.size(); ++i) {
            if (i == 0 || results.candidates[i - 1].style != results.candidates[i].style)
                categories.push_back({i, i + 1});
            else
                categories.back().end = i + 1;
        }
        if (!preferredStyle.empty()) {
            auto first = std::find_if(categories.begin(), categories.end(), [&](const Category& tab) {
                return results.candidates[tab.begin].style == preferredStyle;
            });
            if (first != categories.end()) {
                activeCategory = static_cast<std::size_t>(first - categories.begin());
                selected = first->begin;
            }
        }
        return true;
    }
    bool backFromMenu() {
        if (!menuOpen()) return false;
        results = std::move(*menuBase);
        menuBase.reset();
        categories.clear();
        selected = menuBaseSelection;
        return true;
    }
    static std::wstring_view formLabel(const Candidate& candidate) {
        const std::wstring_view label(candidate.label);
        return label.substr(0, label.rfind(L" · "));
    }
    bool selectCategory(std::size_t index) {
        if (index >= categories.size()) return false;
        if (index == activeCategory) return true;
        categories[activeCategory].selection = selected;
        const auto previousForm = formLabel(results.candidates[selected]);
        activeCategory = index;
        const auto& category = categories[index];
        selected = category.begin;
        if (category.selection) {
            selected = *category.selection;
        } else {
            for (auto row = category.begin; row < category.end; ++row) {
                if (formLabel(results.candidates[row]) == previousForm) { selected = row; break; }
            }
        }
        return true;
    }
    bool nextStyle(bool previous) {
        if (!menuOpen()) return false;
        if (previous && activeCategory > 0) selectCategory(activeCategory - 1);
        if (!previous && activeCategory + 1 < categories.size()) selectCategory(activeCategory + 1);
        return true;
    }

    bool composing() const { return !raw.empty(); }
    std::size_t rowBegin() const { return categories.empty() ? 0 : categories[activeCategory].begin; }
    std::size_t rowEnd() const { return categories.empty() ? results.candidates.size() : categories[activeCategory].end; }
    std::size_t currentPage() const { return (selected - rowBegin()) / pageSize; }
    std::size_t pageBegin() const { return rowBegin() + currentPage() * pageSize; }
    std::size_t pageEnd() const { return (std::min)(pageBegin() + pageSize, rowEnd()); }
    bool lastPage() const { return pageEnd() == rowEnd(); }
    const std::wstring& selectedOutput() const {
        return selected < results.candidates.size() ? results.candidates[selected].output : results.composition;
    }
    void clear() { raw.clear(); results = {}; selected = 0; menuBase.reset(); categories.clear(); }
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
        if (previous && begin - rowBegin() >= pageSize) selected = begin - pageSize;
        if (!previous && begin + pageSize < rowEnd()) selected = begin + pageSize;
        return true; // Catch bound keys at either boundary, without committing or outputting punctuation.
    }
    bool highlight(std::size_t index) {
        if (index >= pageSize || pageBegin() + index >= pageEnd()) return false;
        selected = pageBegin() + index;
        return true;
    }
    bool move(bool previous) {
        if (!composing()) return false;
        if (previous && selected > rowBegin()) --selected;
        if (!previous && selected + 1 < rowEnd()) ++selected;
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
