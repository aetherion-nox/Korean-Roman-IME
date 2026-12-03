#include "tsf-commit-policy.h"

int main() {
    using ime::CommitFailure;
    using ime::retryCommitAsync;
    if (!retryCommitAsync(CommitFailure::SynchronousLockDenied, false)) return 1;
    if (!retryCommitAsync(CommitFailure::NoLock, true)) return 2;
    if (!retryCommitAsync(CommitFailure::Unspecified, false)) return 3;
    if (retryCommitAsync(CommitFailure::Unspecified, true)) return 4;
    if (retryCommitAsync(CommitFailure::Other, false)) return 5;
    return 0;
}
