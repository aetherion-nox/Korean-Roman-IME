// SPDX-License-Identifier: GPL-3.0-only
#pragma once
#include <cstdint>
#include <optional>

namespace ime {
// The Test/Key handshake is adapted from upstream Weasel 0.17.4,
// WeaselTSF/KeyEventSink.cpp. Key, context and message identity prevent a
// lost delivery callback from suppressing subsequent physical input.
struct KeyCall {
    std::uintptr_t key, physical, message, context;
    bool release;
    bool operator==(const KeyCall&) const = default;
};
class KeyDispatch {
    struct Pending { KeyCall call; bool eaten; };
    std::optional<Pending> pending;
    unsigned generation = 0;
public:
    void reset() { ++generation; pending.reset(); }
    template<class Handle> bool test(const KeyCall& call, Handle&& handle) {
        if (pending && pending->call == call) return pending->eaten;
        const auto before = generation;
        pending = Pending{call, false}; // Block recursion into the same TSF notification.
        const auto eaten = handle();
        if (before == generation && pending && pending->call == call) pending->eaten = eaten;
        return eaten;
    }
    template<class Handle> bool deliver(const KeyCall& call, Handle&& handle) {
        if (pending && pending->call == call) {
            const bool eaten = pending->eaten;
            pending.reset();
            return eaten;
        }
        pending.reset();
        return handle();
    }
};
}
