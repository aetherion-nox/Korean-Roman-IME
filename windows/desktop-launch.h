#pragma once
#include <windows.h>
#include <filesystem>
#include <shldisp.h>
#include <shlobj.h>
#include <wrl/client.h>

inline HRESULT launchAsDesktopUser(const std::filesystem::path& path) {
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
    BSTR file = SysAllocString(path.c_str());
    if (!file) return E_OUTOFMEMORY;
    VARIANT hidden{};
    hidden.vt = VT_I4;
    hidden.lVal = SW_HIDE;
    result = shell->ShellExecute(file, empty, empty, empty, hidden);
    SysFreeString(file);
    return result;
}

