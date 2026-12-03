#pragma once

namespace ime {
enum class CommitFailure { SynchronousLockDenied, NoLock, Unspecified, Other };

constexpr bool retryCommitAsync(CommitFailure failure, bool callbackRunningOrRan) {
    // Do not repeat an ambiguous failure from inside an edit callback: the
    // editor may already have received the change. Documented lock failures
    // occur before a write, so they can be retried without duplicate input.
    return failure == CommitFailure::SynchronousLockDenied || failure == CommitFailure::NoLock
        || (failure == CommitFailure::Unspecified && !callbackRunningOrRan);
}
}
