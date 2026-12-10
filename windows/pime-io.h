#pragma once
#include <windows.h>
#include <atomic>
#include <functional>
#include <utility>
#include "EditSession.h"
#include "KeyEvent.h"
#include "SinkAdvice.h"

namespace pime_io {
// Preserve the actual HRESULT and module lifetime of Korean Roman IME while
// using the upstream libIME2 COM EditSession, context ownership and edit cookie.
class Edit final : public Ime::EditSession {
    std::atomic<long>& live_;
    HRESULT result_ = E_FAIL;
public:
    Edit(ITfContext* target, std::atomic<long>& live, std::function<HRESULT(TfEditCookie)> callback)
        : Ime::EditSession(Ime::ComPtr<ITfContext>(target),
            [this, action = std::move(callback)](Ime::EditSession*, TfEditCookie cookie) {
                try { result_ = action(cookie); } catch (...) { result_ = E_FAIL; }
            }), live_(live) { ++live_; }
    ~Edit() override { --live_; }
    STDMETHODIMP DoEditSession(TfEditCookie cookie) override {
        result_ = E_FAIL;
        const HRESULT hr = Ime::EditSession::DoEditSession(cookie);
        return FAILED(hr) ? hr : result_;
    }
};
}
