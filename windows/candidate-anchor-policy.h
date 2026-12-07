#pragma once

namespace ime {

// GetScreenExt may describe a single-line editor, not the whole window.
inline constexpr bool usableCandidateAnchor(long width, long height,
        long viewWidth, long viewHeight, bool inlineDesktop) noexcept {
    if (width < 0 || height <= 0 || height > 96 || width > 480) return false;
    // A desktop text store (such as Chromium) can return the focused
    // control's bounds from GetScreenExt. A valid caret can then be nearly
    // as tall as the whole control, and a composition can occupy most of it.
    // The absolute guards still reject document-sized bounds.
    if (inlineDesktop) return true;
    if (viewHeight > 0 && height * 4 >= viewHeight) return false;
    if (viewWidth > 0 && width * 2 >= viewWidth) return false;
    return true;
}

} // namespace ime
