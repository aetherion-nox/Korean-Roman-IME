#pragma once

#include <msctf.h>
#include "ComPtr.h"

namespace Ime {

class SinkAdvice {
public:
    SinkAdvice() : cookie_{ TF_INVALID_COOKIE } {}

    SinkAdvice(ITfSource* source, REFIID riid, IUnknown* sink) : SinkAdvice() {
        DWORD cookie;
        // Korean Roman IME adaptation (2026-12-10): expose actual advise status.
        status_ = source->AdviseSink(riid, sink, &cookie);
        if (status_ == S_OK) {
            source_ = source;
            cookie_ = cookie;
        }
    }

    SinkAdvice(const SinkAdvice&) = delete;

    SinkAdvice(SinkAdvice&& other) noexcept : source_{ other.source_ }, cookie_{ other.cookie_ }, status_{ other.status_ } {
        other.source_ = nullptr;
        other.cookie_ = TF_INVALID_COOKIE;
    }

    ~SinkAdvice() {
        unadvise();
    }

    SinkAdvice& operator = (SinkAdvice&& other) noexcept {
        if (this != &other) {
            unadvise();
            source_ = std::move(other.source_);
            cookie_ = std::exchange(other.cookie_, TF_INVALID_COOKIE);
            status_ = std::exchange(other.status_, E_FAIL);
        }
        return *this;
    }

    HRESULT status() const noexcept { return status_; }

    void unadvise() {
        if (source_ && cookie_ != TF_INVALID_COOKIE) {
            auto source = std::move(source_);
            const DWORD old = std::exchange(cookie_, TF_INVALID_COOKIE);
            source->UnadviseSink(old);
        }
    }

private:
    ComPtr<ITfSource> source_;
    DWORD cookie_;
    HRESULT status_ = E_FAIL;
};

} // namespace Ime
