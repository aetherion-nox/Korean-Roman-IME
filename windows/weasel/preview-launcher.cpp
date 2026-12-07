#include "../desktop-launch.h"
#include <string>

int WINAPI wWinMain(HINSTANCE module, HINSTANCE, PWSTR, int) {
    std::wstring path(32768, L'\0');
    auto size = GetModuleFileNameW(module, path.data(), static_cast<DWORD>(path.size()));
    if (!size || size == path.size()) return 1;
    path.resize(size);
    const HRESULT initialized = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    if (FAILED(initialized)) return 1;
    HRESULT result = E_FAIL;
    try {
        result = launchAsDesktopUser(std::filesystem::path(path).parent_path() /
                                     L"KoreanRomanWeaselServer.exe");
    } catch (...) {}
    CoUninitialize();
    return FAILED(result) ? 1 : 0;
}
