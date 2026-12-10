#include "pime-io.h"
#include <stdexcept>
int main() {
    std::atomic<long> live{0};
    unsigned calls = 0;
    auto* session = new pime_io::Edit(nullptr, live, [&](TfEditCookie cookie) {
        ++calls;
        return cookie == 42 ? S_OK : E_ACCESSDENIED;
    });
    if(live != 1 || session->DoEditSession(42) != S_OK || session->DoEditSession(43) != E_ACCESSDENIED || calls != 2) return 1;
    ITfEditSession* queried = nullptr;
    if(FAILED(session->QueryInterface(__uuidof(ITfEditSession), reinterpret_cast<void**>(&queried))) || !queried) return 2;
    queried->Release();
    session->Release();
    if(live != 0) return 3;
    auto* throwing = new pime_io::Edit(nullptr, live, [](TfEditCookie)->HRESULT { throw std::runtime_error("test"); });
    if(throwing->DoEditSession(1) != E_FAIL) return 4;
    throwing->Release();
    if(live != 0) return 5;
    Ime::KeyEvent event(WM_KEYDOWN, 'A', static_cast<LPARAM>((0x1eUL << 16) | 2UL));
    if(event.scanCode() != 0x1e || event.keyCode() != 'A' || event.repeatCount() != 2) return 6;
    return 0;
}
