#include "candidate-anchor-policy.h"
#include <iostream>

int main() {
    using ime::usableCandidateAnchor;
    const struct {
        long width, height, viewWidth, viewHeight;
        bool inlineDesktop, expected;
        const char* description;
    } cases[] = {
        {0, 30, 350, 38, true, true, "Chromium: collapsed caret in a single-line control"},
        {78, 30, 120, 38, true, true, "Chromium: composition spans most of a narrow control"},
        {0, 22, 515, 125, true, true, "native desktop caret"},
        {0, 0, 350, 38, true, false, "empty bounds are not a visible caret"},
        {-1, 21, 350, 38, true, false, "inverted rectangle is invalid"},
        {800, 500, 800, 500, true, false, "full document rectangle is not a caret"},
        {0, 30, 350, 38, false, false, "existing immersive/detached view guard"},
        {0, 22, 515, 125, false, true, "existing immersive caret remains valid"},
        {130, 100, 0, 0, true, false, "implausibly tall host rectangle"},
    };
    bool pass = true;
    for (const auto& c : cases) {
        if (usableCandidateAnchor(c.width, c.height, c.viewWidth, c.viewHeight, c.inlineDesktop) != c.expected) {
            std::cerr << c.description << '\n';
            pass = false;
        }
    }
    return pass ? 0 : 1;
}
