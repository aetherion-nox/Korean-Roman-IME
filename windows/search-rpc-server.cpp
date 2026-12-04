#include "search-rpc.h"
#include "search-rpc-stub.h"
#include <sddl.h>
#include <shldisp.h>
#include <shlobj.h>
#include <userenv.h>
#include <wrl/client.h>
#include <cstdlib>
#include <cstring>
#include <cwchar>
#include <memory>

void* __RPC_USER midl_user_allocate(size_t bytes) { return std::malloc(bytes); }
void __RPC_USER midl_user_free(void* data) { std::free(data); }

namespace {
HMODULE executable = nullptr;
std::wstring userSid, searchSid, legacySearchSid;

// Use the interactive Explorer shell so the broker does not inherit installer elevation.
HRESULT launchForDesktopUser() {
    using Microsoft::WRL::ComPtr;
    ComPtr<IShellWindows> windows;
    HRESULT result = CoCreateInstance(CLSID_ShellWindows, nullptr, CLSCTX_LOCAL_SERVER,
        IID_PPV_ARGS(windows.GetAddressOf()));
    if (FAILED(result)) return result;
    VARIANT empty{};
    VARIANT desktop{};
    desktop.vt = VT_I4;
    desktop.lVal = CSIDL_DESKTOP;
    long hwnd = 0;
    ComPtr<IDispatch> dispatch;
    result = windows->FindWindowSW(&desktop, &empty, SWC_DESKTOP, &hwnd, SWFO_NEEDDISPATCH, dispatch.GetAddressOf());
    if (result != S_OK) return FAILED(result) ? result : E_FAIL;
    ComPtr<IServiceProvider> services;
    result = dispatch.As(&services);
    if (FAILED(result)) return result;
    ComPtr<IShellBrowser> browser;
    result = services->QueryService(SID_STopLevelBrowser, IID_PPV_ARGS(browser.GetAddressOf()));
    if (FAILED(result)) return result;
    ComPtr<IShellView> view;
    result = browser->QueryActiveShellView(view.GetAddressOf());
    if (FAILED(result)) return result;
    dispatch.Reset();
    result = view->GetItemObject(SVGIO_BACKGROUND, IID_PPV_ARGS(dispatch.GetAddressOf()));
    if (FAILED(result)) return result;
    ComPtr<IShellFolderViewDual> folder;
    result = dispatch.As(&folder);
    if (FAILED(result)) return result;
    dispatch.Reset();
    result = folder->get_Application(dispatch.GetAddressOf());
    if (FAILED(result)) return result;
    ComPtr<IShellDispatch2> shell;
    result = dispatch.As(&shell);
    if (FAILED(result)) return result;
    const auto path = ModuleDirectory(executable) / L"KoreanRomanSearchBroker.exe";
    BSTR file = SysAllocString(path.c_str());
    if (!file) return E_OUTOFMEMORY;
    VARIANT hidden{};
    hidden.vt = VT_I4;
    hidden.lVal = SW_HIDE;
    result = shell->ShellExecute(file, empty, empty, empty, hidden);
    SysFreeString(file);
    return result;
}

std::wstring sidString(PSID sid) {
    LPWSTR value = nullptr;
    if (!sid || !ConvertSidToStringSidW(sid, &value)) return {};
    std::unique_ptr<wchar_t, decltype(&LocalFree)> owner(value, LocalFree);
    return value;
}

std::wstring tokenSid(HANDLE token, TOKEN_INFORMATION_CLASS kind) {
    DWORD length = 0;
    GetTokenInformation(token, kind, nullptr, 0, &length);
    if (length < sizeof(PSID)) return {};
    std::vector<unsigned char> data(length);
    if (!GetTokenInformation(token, kind, data.data(), length, &length)) return {};
    if (kind == TokenUser) return sidString(reinterpret_cast<const TOKEN_USER*>(data.data())->User.Sid);
    return sidString(reinterpret_cast<const TOKEN_APPCONTAINER_INFORMATION*>(data.data())->TokenAppContainer);
}

std::wstring packageSid(const wchar_t* family) {
    PSID sid = nullptr;
    if (FAILED(DeriveAppContainerSidFromAppContainerName(family, &sid))) return {};
    std::unique_ptr<void, decltype(&FreeSid)> owner(sid, FreeSid);
    return sidString(sid);
}

RPC_STATUS RPC_ENTRY authorize(RPC_IF_HANDLE, void* binding) {
    if (RpcImpersonateClient(binding) != RPC_S_OK) return RPC_S_ACCESS_DENIED;
    bool permitted = false;
    HANDLE token = nullptr;
    if (OpenThreadToken(GetCurrentThread(), TOKEN_QUERY, TRUE, &token)) {
        try {
            const auto package = tokenSid(token, TokenAppContainerSid);
            permitted = tokenSid(token, TokenUser) == userSid &&
                (!package.empty() && (package == searchSid || package == legacySearchSid));
        } catch (...) {}
        CloseHandle(token);
    }
    if (RpcRevertToSelf() != RPC_S_OK) return RPC_S_ACCESS_DENIED;
    return permitted ? RPC_S_OK : RPC_S_ACCESS_DENIED;
}
}

long Query(handle_t, unsigned long operation, long selection, unsigned long textLength, wchar_t* text,
    unsigned long expectedLength, wchar_t* expected, unsigned long* replyLength, unsigned char** replyBytes) {
    *replyLength = 0;
    *replyBytes = nullptr;
    if (!search::supportsOperation(operation) || textLength > 160 || expectedLength > 1024)
        return E_INVALIDARG;
    try {
        Request request{0, operation, textLength ? std::wstring(text, textLength) : std::wstring(),
            static_cast<int>(selection), expectedLength ? std::wstring(expected, expectedLength) : std::wstring()};
        const auto response = AskBroker(executable, request, {});
        if (!response) return E_FAIL;
        const auto bytes = search::encodeReply(*response);
        if (bytes.empty()) return E_FAIL;
        auto* copy = static_cast<unsigned char*>(midl_user_allocate(bytes.size()));
        if (!copy) return E_OUTOFMEMORY;
        std::memcpy(copy, bytes.data(), bytes.size());
        *replyLength = static_cast<unsigned long>(bytes.size());
        *replyBytes = copy;
        return S_OK;
    } catch (...) {
        return E_FAIL;
    }
}

int WINAPI wWinMain(HINSTANCE instance, HINSTANCE, PWSTR command, int) {
    executable = instance;
    if (std::wcscmp(command, L"--start-for-user") == 0) {
        const HRESULT initialized = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
        if (FAILED(initialized)) return 1;
        HRESULT launched = E_FAIL;
        try { launched = launchForDesktopUser(); } catch (...) {}
        CoUninitialize();
        return FAILED(launched) ? 1 : 0;
    }
    const auto endpoint = search::endpoint();
    if (endpoint.empty()) return 1;
    const auto stopName = L"Local\\" + endpoint + L".Stop";
    if (std::wcscmp(command, L"--stop") == 0) {
        if (HANDLE stop = OpenEventW(EVENT_MODIFY_STATE, FALSE, stopName.c_str())) {
            const BOOL signaled = SetEvent(stop);
            CloseHandle(stop);
            if (!signaled) return 1;
            for (unsigned attempt = 0; attempt < 100; ++attempt) {
                HANDLE remaining = OpenEventW(SYNCHRONIZE, FALSE, stopName.c_str());
                if (!remaining) return GetLastError() == ERROR_FILE_NOT_FOUND ? 0 : 1;
                CloseHandle(remaining);
                Sleep(100);
            }
            return 1;
        }
        return GetLastError() == ERROR_FILE_NOT_FOUND ? 0 : 1;
    }
    HANDLE token = nullptr;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &token)) return 1;
    userSid = tokenSid(token, TokenUser);
    CloseHandle(token);
    searchSid = packageSid(search::SearchPackage);
    legacySearchSid = packageSid(search::LegacySearchPackage);
    if (userSid.empty() || searchSid.empty() || legacySearchSid.empty()) return 1;
    const auto acl = L"D:P(A;;GA;;;" + userSid + L")(A;;GRGW;;;" + searchSid
        + L")(A;;GRGW;;;" + legacySearchSid + L")S:(ML;;NW;;;LW)";
    PSECURITY_DESCRIPTOR descriptor = nullptr;
    if (!ConvertStringSecurityDescriptorToSecurityDescriptorW(acl.c_str(), SDDL_REVISION_1, &descriptor, nullptr))
        return 1;
    std::unique_ptr<void, decltype(&LocalFree)> security(descriptor, LocalFree);

    HANDLE stop = CreateEventW(nullptr, TRUE, FALSE, stopName.c_str());
    if (!stop) return 1;
    const bool running = GetLastError() == ERROR_ALREADY_EXISTS;
    const auto address = reinterpret_cast<RPC_WSTR>(const_cast<wchar_t*>(endpoint.c_str()));
    const auto protocol = reinterpret_cast<RPC_WSTR>(const_cast<wchar_t*>(search::Protocol));
    if (running || RpcServerUseProtseqEpW(protocol, 4, address, descriptor) != RPC_S_OK ||
        RpcServerRegisterAuthInfoW(nullptr, RPC_C_AUTHN_WINNT, nullptr, nullptr) != RPC_S_OK ||
        RpcServerRegisterIf3(KoreanRomanSearch_v1_0_s_ifspec, nullptr, nullptr,
            RPC_IF_ALLOW_LOCAL_ONLY | RPC_IF_SEC_NO_CACHE, 4, 8192, authorize, descriptor) != RPC_S_OK ||
        RpcServerListen(1, 4, TRUE) != RPC_S_OK) {
        CloseHandle(stop);
        return running ? 0 : 1;
    }
    WaitForSingleObject(stop, INFINITE);
    RpcMgmtStopServerListening(nullptr);
    RpcMgmtWaitServerListen();
    CloseHandle(stop);
    return 0;
}
