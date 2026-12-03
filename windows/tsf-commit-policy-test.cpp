#include "tsf-commit-policy.h"

int main() {
    using ime::CommitFailure;
    using ime::retryCommitAsync;
    if (!retryCommitAsync(CommitFailure::SynchronousLockDenied, false)) return 1;
    if (!retryCommitAsync(CommitFailure::NoLock, true)) return 2;
    if (!retryCommitAsync(CommitFailure::Unspecified, false)) return 3;
    if (retryCommitAsync(CommitFailure::Unspecified, true)) return 4;
    if (retryCommitAsync(CommitFailure::Other, false)) return 5;
    using ime::retryPreeditAsync;
    if (!retryPreeditAsync(CommitFailure::SynchronousLockDenied, false, true)) return 6;
    if (!retryPreeditAsync(CommitFailure::NoLock, true, true)) return 7;
    if (!retryPreeditAsync(CommitFailure::Unspecified, false, true)) return 8;
    if (retryPreeditAsync(CommitFailure::Unspecified, true, true)) return 9;
    if (retryPreeditAsync(CommitFailure::SynchronousLockDenied, false, false)) return 10;
    if (retryPreeditAsync(CommitFailure::Other, false, true)) return 11;
    using ime::editStillCurrent;
    if (!editStillCurrent(1, 1, 2, 2, false)) return 12;
    if (editStillCurrent(1, 1, 2, 3, false)) return 13;
    if (!editStillCurrent(1, 1, 2, 3, true)) return 14;
    if (editStillCurrent(1, 2, 2, 2, true)) return 15;
    if (editStillCurrent(1, 2, 2, 2, false)) return 16;
    return 0;
}
