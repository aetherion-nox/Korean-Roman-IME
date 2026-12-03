#pragma once

#include <windows.h>
#include <filesystem>
#include <optional>
#include <stop_token>
#include <string>
#include <vector>

struct Option {
    std::wstring label;
    std::wstring output;
    std::wstring style;
};

struct Reply {
    std::wstring composition;
    std::wstring preferredStyle, styleHelp, actionHelp, originsTab;
    std::vector<Option> options;
    bool initializing = false;
    bool settingsOpened = false;
};

inline constexpr unsigned CandidateGrid = 12, ConjugationGrid = 13;
inline constexpr unsigned ModifierCtrl = 0x100, ModifierAlt = 0x200, ModifierShift = 0x400;
struct Shortcuts {
    unsigned forms = ModifierCtrl | ModifierShift | VK_SPACE;
    unsigned candidate = ModifierCtrl | ModifierAlt | VK_SPACE;
    unsigned settings = ModifierCtrl | ModifierAlt | VK_OEM_COMMA;
    unsigned fontSize = 26;
};

Shortcuts ReadShortcuts();
std::wstring ReadSeparationKeys();
inline constexpr unsigned PageUpBinding = 0x10000, PageDownBinding = 0x10001;
struct CandidatePagingKeys { unsigned previous = L'-', next = L'+'; };
CandidatePagingKeys ReadPagingKeys();
bool TsfTraceEnabled();

struct Request {
    unsigned generation = 0;
    unsigned operation = 1;
    std::wstring text;
    int selection = -1;
    std::wstring expected;
};

std::filesystem::path ModuleDirectory(HMODULE module);
std::optional<Reply> AskBroker(HMODULE module, const Request& request, std::stop_token stop);
void StartSettings(HMODULE module);
