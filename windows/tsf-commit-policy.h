#pragma once
#include <string_view>

namespace ime {
// A temporary read failure is not proof that the caret moved. Never write
// until a fresh read positively identifies the original selection.
enum class SelectionState { Unknown, Same, Moved };
constexpr SelectionState matchSelection(bool knownAcp, long original, long length,
        long start, long size, bool compared, long left, long right) {
    if (knownAcp) return original == start && length == size ? SelectionState::Same : SelectionState::Moved;
    if (!compared) return SelectionState::Unknown;
    return left == 0 && right == 0 ? SelectionState::Same : SelectionState::Moved;
}

// The text store, not the executable name, decides whether inline preedit
// is viable. A forced end in the still-focused editor is recoverable only
// if we have not written text, or own and can safely retract that exact text.
constexpr bool recoverForcedEnd(bool sameFocus, bool wroteText, bool exactOwnedText, bool caretAtEnd) {
    return sameFocus && (!wroteText || (exactOwnedText && caretAtEnd));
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
