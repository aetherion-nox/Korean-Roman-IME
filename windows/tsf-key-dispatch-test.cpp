#include "tsf-key-dispatch.h"
#ifdef NDEBUG
#undef NDEBUG
#endif
#include <cassert>

int main() {
    using namespace ime;
    KeyDispatch dispatch;
    int callbacks = 0;
    auto consume = [&] { ++callbacks; return true; };
    auto pass = [&] { ++callbacks; return false; };
    const KeyCall a{0x41, 0x001e, 100, 1, false};
    assert(dispatch.test(a, consume));
    assert(dispatch.test(a, consume)); // repeated OnTestKeyDown
    assert(dispatch.deliver(a, consume) && callbacks == 1);
    // Some hosts call only OnKeyDown.
    const KeyCall b{0x42, 0x0030, 101, 1, false};
    assert(dispatch.deliver(b, consume) && callbacks == 2);
    // Some hosts call only OnTestKeyDown. Both real key messages must reach
    // the engine, including autorepeated key and a different physical key.
    assert(dispatch.test(a, consume));
    const KeyCall repeat{0x41, 0x401e, 102, 1, false};
    assert(dispatch.test(repeat, consume));
    const KeyCall repeat2{0x41, 0x401e, 103, 1, false};
    assert(dispatch.test(repeat2, consume) && callbacks == 5);
    const KeyCall shiftUp{0x10, 0xc02a, 104, 1, true};
    assert(!dispatch.test(shiftUp, pass));
    assert(!dispatch.deliver(shiftUp, pass) && callbacks == 6);
    assert(dispatch.test(a, consume));
    dispatch.reset(); // Focus change invalidates tested events.
    assert(dispatch.deliver(a, consume) && callbacks == 8);
    assert(dispatch.test(a, consume));
    const KeyCall moved{0x41, 0x001e, 100, 2, false};
    assert(dispatch.deliver(moved, consume) && callbacks == 10);
    assert(dispatch.test(a, [&] {
        dispatch.reset(); // Re-entrant focus notification during COM edit.
        return true;
    }));
    assert(dispatch.deliver(a, consume) && callbacks == 11);
}
