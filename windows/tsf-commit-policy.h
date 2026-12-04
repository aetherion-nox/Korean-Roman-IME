#pragma once
#include <string_view>

namespace ime {
constexpr bool requiresDetachedPreedit(std::wstring_view executable) {
    if (executable.size() != 10) return false;
    wchar_t lower[10]{};
    for (size_t i = 0; i < executable.size(); ++i) {
        wchar_t c = executable[i];
        lower[i] = c >= L'A' && c <= L'Z' ? c + (L'a' - L'A') : c;
    }
    const std::wstring_view name(lower, executable.size());
    return name == L"weixin.exe" || name == L"wechat.exe";
}

constexpr bool samePreedit(bool finishing, bool readSucceeded, std::wstring_view existing, std::wstring_view requested) {
    return !finishing && readSucceeded && existing == requested;
}

enum class CommitFailure { SynchronousLockDenied, NoLock, Unspecified, Other };

constexpr bool retryCommitAsync(CommitFailure failure, bool callbackRunningOrRan) {
    // Do not repeat an ambiguous failure from inside an edit callback: the
    // editor may already have received the change. Documented lock failures
    // occur before a write, so they can be retried without duplicate input.
    return failure == CommitFailure::SynchronousLockDenied || failure == CommitFailure::NoLock
        || (failure == CommitFailure::Unspecified && !callbackRunningOrRan);
}

constexpr bool retryPreeditAsync(CommitFailure failure, bool callbackRunningOrRan, bool hasComposition) {
    return hasComposition && retryCommitAsync(failure, callbackRunningOrRan);
}

constexpr bool editStillCurrent(unsigned requestedFocus, unsigned currentFocus,
                                unsigned requestedPreedit, unsigned currentPreedit, bool finish) {
    // Superseded preedit must never replace newer text or overtake a commit.
    return requestedFocus == currentFocus && (finish || requestedPreedit == currentPreedit);
}
}
