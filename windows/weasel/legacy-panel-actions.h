// SPDX-License-Identifier: GPL-3.0-only
#pragma once
#include <cstddef>

namespace koreanlegacy {
// Use Weasel's existing non-committing highlight request. These bounded
// private indices are outside all candidate/page indices and fit its DWORD.
enum class Action { None, Tab, OpenMenu };
struct PanelAction { Action type; std::size_t index; };
inline constexpr std::size_t actionBase = 0x4b520100u, actionSlots = 16;
constexpr std::size_t encodeAction(Action action, std::size_t index) {
    if (index >= actionSlots) return 0;
    return action == Action::Tab ? actionBase + index :
           action == Action::OpenMenu ? actionBase + actionSlots + index : 0;
}
constexpr PanelAction decodeAction(std::size_t value) {
    if (value < actionBase || value >= actionBase + 2 * actionSlots)
        return {Action::None, 0};
    if (value < actionBase + actionSlots) return {Action::Tab, value - actionBase};
    return {Action::OpenMenu, value - actionBase - actionSlots};
}
}
