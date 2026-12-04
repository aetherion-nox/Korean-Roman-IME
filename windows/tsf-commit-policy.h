#pragma once
#include <string_view>

namespace ime {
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
