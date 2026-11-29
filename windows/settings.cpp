#include "broker.h"

int WINAPI wWinMain(HINSTANCE module, HINSTANCE, PWSTR args, int) {
    Request request;
    request.operation = std::wstring(args) == L"--stop" ? 5 : 3;
    if (AskBroker(module, request, {})) return 0;
    if (request.operation == 5) return 0;
    MessageBoxW(nullptr, L"Unable to start the Korean Roman IME engine.", L"Korean Roman IME", MB_ICONERROR);
    return 1;
}
