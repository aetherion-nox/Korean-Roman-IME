#pragma once

#include "broker.h"
#include <span>

namespace search {
inline constexpr wchar_t SearchPackage[] = L"MicrosoftWindows.Client.CBS_cw5n1h2txyewy";
inline constexpr wchar_t LegacySearchPackage[] = L"Microsoft.Windows.Search_cw5n1h2txyewy";
inline constexpr wchar_t Protocol[] = L"ncalrpc";
inline constexpr unsigned MaxReplyBytes = 8 * 1024 * 1024;

inline std::wstring endpoint() {
    DWORD session = 0;
    if (!ProcessIdToSessionId(GetCurrentProcessId(), &session)) return {};
    return L"KoreanRomanIME.Search.v1." + std::to_wstring(session);
}

inline bool supportsOperation(unsigned operation) {
    // Only dictionary queries, composition and menu data are exposed.
    return operation == 1 || operation == 2 || operation == 4 || operation == 6
        || (operation >= 8 && operation <= 13);
}

std::vector<unsigned char> encodeReply(const Reply& reply);
std::optional<Reply> decodeReply(std::span<const unsigned char> data);
bool isSearchPackage();
std::optional<Reply> query(const Request& request);
}
