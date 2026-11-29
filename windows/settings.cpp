#include "broker.h"

int WINAPI wWinMain(HINSTANCE module, HINSTANCE, PWSTR args, int) {
    Request request;
    auto argument = std::wstring(args);
    request.operation = argument == L"--stop" ? 5 : 7;
    auto reply = AskBroker(module, request, {});
    if (request.operation == 5 || (reply && reply->settingsOpened)) return 0;
    if (argument != L"--check")
        MessageBoxW(nullptr, L"无法打开输入法设置。请重新启动 Windows 后重试。\n"
                    L"诊断日志：%LOCALAPPDATA%\\KoreanRomanIME\\engine.log",
                    L"Korean Roman IME Settings", MB_ICONERROR);
    return 1;
}
