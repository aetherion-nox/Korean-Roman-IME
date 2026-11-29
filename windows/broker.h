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
};

struct Reply {
    std::wstring composition;
    std::vector<Option> options;
    unsigned menuKey = VK_F7;
    bool initializing = false;
    bool settingsOpened = false;
};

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
