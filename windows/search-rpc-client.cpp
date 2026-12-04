#include "search-rpc.h"
#include "search-rpc-stub.h"
#include <appmodel.h>
#include <cstdlib>
#include <memory>

void* __RPC_USER midl_user_allocate(size_t bytes) { return std::malloc(bytes); }
void __RPC_USER midl_user_free(void* data) { std::free(data); }

namespace search {
bool isSearchPackage() {
    wchar_t family[PACKAGE_FAMILY_NAME_MAX_LENGTH + 1]{};
    UINT32 length = static_cast<UINT32>(std::size(family));
    if (GetCurrentPackageFamilyName(&length, family) != ERROR_SUCCESS) return false;
    const std::wstring_view package(family);
    return package == SearchPackage || package == LegacySearchPackage;
}

namespace {
long call(RPC_BINDING_HANDLE binding, const Request& request, unsigned long* length, unsigned char** reply) {
    long result = E_FAIL;
    RpcTryExcept {
        result = Query(binding, request.operation, request.selection,
            static_cast<unsigned long>(request.text.size()), const_cast<wchar_t*>(request.text.data()),
            static_cast<unsigned long>(request.expected.size()), const_cast<wchar_t*>(request.expected.data()),
            length, reply);
    }
    RpcExcept(1) {
        result = HRESULT_FROM_WIN32(RpcExceptionCode());
    }
    RpcEndExcept
    return result;
}
}

std::optional<Reply> query(const Request& request) {
    if (!supportsOperation(request.operation) || request.text.size() > 160 || request.expected.size() > 1024)
        return {};
    HANDLE token = GetCurrentThreadEffectiveToken();
    DWORD userSize = 0;
    GetTokenInformation(token, TokenUser, nullptr, 0, &userSize);
    if (userSize < sizeof(TOKEN_USER)) return {};
    std::vector<unsigned char> user(userSize);
    if (!GetTokenInformation(token, TokenUser, user.data(), userSize, &userSize)) return {};
    const auto name = endpoint();
    if (name.empty()) return {};
    RPC_WSTR address = nullptr;
    if (RpcStringBindingComposeW(nullptr, reinterpret_cast<RPC_WSTR>(const_cast<wchar_t*>(Protocol)), nullptr,
        reinterpret_cast<RPC_WSTR>(const_cast<wchar_t*>(name.c_str())), nullptr, &address) != RPC_S_OK) return {};
    RPC_BINDING_HANDLE binding = nullptr;
    const auto bindingStatus = RpcBindingFromStringBindingW(address, &binding);
    RpcStringFreeW(&address);
    if (bindingStatus != RPC_S_OK) return {};

    RPC_SECURITY_QOS_V3_W qos{};
    qos.Version = 3;
    qos.Capabilities = RPC_C_QOS_CAPABILITIES_MUTUAL_AUTH;
    qos.IdentityTracking = RPC_C_QOS_IDENTITY_DYNAMIC;
    qos.ImpersonationType = RPC_C_IMP_LEVEL_IDENTIFY;
    qos.Sid = reinterpret_cast<const TOKEN_USER*>(user.data())->User.Sid;
    unsigned long length = 0;
    unsigned char* bytes = nullptr;
    long result = E_FAIL;
    if (RpcBindingSetAuthInfoExW(binding, nullptr, RPC_C_AUTHN_LEVEL_PKT_PRIVACY, RPC_C_AUTHN_WINNT,
        nullptr, RPC_C_AUTHZ_NONE, reinterpret_cast<RPC_SECURITY_QOS*>(&qos)) == RPC_S_OK) {
        result = call(binding, request, &length, &bytes);
    }
    RpcBindingFree(&binding);
    std::unique_ptr<unsigned char, decltype(&midl_user_free)> reply(bytes, midl_user_free);
    if (result != S_OK || !bytes || length > MaxReplyBytes) return {};
    return decodeReply({bytes, length});
}
}
