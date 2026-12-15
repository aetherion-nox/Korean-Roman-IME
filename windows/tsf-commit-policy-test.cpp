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
    if (!ime::samePreedit(false, true, L"한글", L"한글")) return 17;
    if (ime::samePreedit(true, true, L"한글", L"한글")) return 18;
    if (ime::samePreedit(false, false, L"한글", L"한글")) return 19;
    if (ime::samePreedit(false, true, L"한글!", L"한글")) return 20;
    if (ime::samePreedit(false, true, L"한굴", L"한글")) return 21;
    unsigned writes = 0;
    std::wstring_view host;
    for (std::wstring_view reply : {std::wstring_view(L"한글"), std::wstring_view(L"한글")}) {
        if (!ime::samePreedit(false, true, host, reply)) { ++writes; host = reply; }
    }
    if (writes != 1) return 22;
    if (!ime::recoverForcedEnd(true, false, false, false)) return 23;
    if (!ime::recoverForcedEnd(true, true, true, true)) return 24;
    if (ime::recoverForcedEnd(false, false, true, true)) return 25;
    if (ime::recoverForcedEnd(true, true, false, true)) return 26;
    if (ime::recoverForcedEnd(true, true, true, false)) return 27;
    using ime::SelectionState;
    using ime::matchSelection;
    if (matchSelection(true, 0, 6, 0, 6, false, 0, 0) != SelectionState::Same) return 28;
    if (matchSelection(true, 0, 6, 0, 0, true, 0, 0) != SelectionState::Moved) return 29;
    if (matchSelection(false, 0, 0, 0, 0, false, 0, 0) != SelectionState::Unknown) return 30;
    if (matchSelection(false, 0, 0, 0, 0, true, 0, 1) != SelectionState::Moved) return 31;
    if (matchSelection(false, 0, 0, 0, 0, true, 0, 0) != SelectionState::Same) return 32;
    return 0;
}
