//
//    Copyright (C) 2013 - 2020 Hong Jen Yee (PCMan) <pcman.tw@gmail.com>
//
//    This library is free software; you can redistribute it and/or
//    modify it under the terms of the GNU Library General Public
//    License as published by the Free Software Foundation; either
//    version 2 of the License, or (at your option) any later version.
//
//    This library is distributed in the hope that it will be useful,
//    but WITHOUT ANY WARRANTY; without even the implied warranty of
//    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
//    Library General Public License for more details.
//
//    You should have received a copy of the GNU Library General Public
//    License along with this library; if not, write to the
//    Free Software Foundation, Inc., 51 Franklin St, Fifth Floor,
//    Boston, MA  02110-1301, USA.
//

// Korean Roman IME adaptation, 2026-12-13. Native I/O only.
// Use the host's module, language bar, UI, asynchronous engine and mode policy.
#include "TextService.h"

namespace Ime {
HRESULT TextService::installEventListeners() {
    // ITfThreadMgrEventSink and ITfActiveLanguageProfileNotifySink
    if (auto source = threadMgr_.query<ITfSource>()) {
        threadMgrEventSink_ = SinkAdvice{ source, __uuidof(ITfThreadMgrEventSink), static_cast<ITfThreadMgrEventSink*>(this) };
        activateLanguageProfileNotifySink_ = SinkAdvice{ source, __uuidof(ITfActiveLanguageProfileNotifySink), static_cast<ITfActiveLanguageProfileNotifySink*>(this) };
    }

    if (threadMgrEventSink_.status() != S_OK) return E_FAIL;
    // ITfTextEditSink is a context-level sink and must be advised on the active
    // ITfContext, not ITfThreadMgr. Advise it on the initially focused document
    // here; OnSetFocus() updates it whenever focus moves to another document.
    ComPtr<ITfDocumentMgr> docMgr;
    if (threadMgr_->GetFocus(&docMgr) == S_OK) {
        updateTextEditSink(docMgr);
    }

    // ITfKeyEventSink
    if (auto keystrokeMgr = threadMgr_.query<ITfKeystrokeMgr>()) {
        HRESULT hr = keystrokeMgr->AdviseKeyEventSink(clientId_, this, TRUE);
        if (hr != S_OK) return FAILED(hr) ? hr : E_FAIL;
        keysAdvised_ = true;
    } else return E_NOINTERFACE;
    if (auto mgr = threadMgr_.query<ITfCompartmentMgr>()) {
        ComPtr<ITfCompartment> open;
        if (SUCCEEDED(mgr->GetCompartment(GUID_COMPARTMENT_KEYBOARD_OPENCLOSE, &open))) {
            if (auto source = open.query<ITfSource>())
                keyboardOPenCloseSink_ = SinkAdvice(source, __uuidof(ITfCompartmentEventSink), static_cast<ITfCompartmentEventSink*>(this));
        }
    }
    return S_OK;
}

void TextService::uninstallEventListeners() {
    // ITfThreadMgrEventSink, ITfActiveLanguageProfileNotifySink, and ITfTextEditSink
    threadMgrEventSink_.unadvise();
    activateLanguageProfileNotifySink_.unadvise();
    textEditSink_.unadvise();

    // ITfKeyEventSink
    if (keysAdvised_) {
        keysAdvised_ = false;
        if (auto keys = threadMgr_.query<ITfKeystrokeMgr>()) keys->UnadviseKeyEventSink(clientId_);
    }
    // Keyboard open status change.
    keyboardOPenCloseSink_.unadvise();
}

// Unadvises the previous context and advises ITfTextEditSink on the top
// ITfContext of docMgr (if any).
void TextService::updateTextEditSink(ITfDocumentMgr* docMgr) {
    textEditSink_.unadvise();
    if (!docMgr) {
        return;
    }
    ComPtr<ITfContext> context;
    if (docMgr->GetTop(&context) == S_OK && context) {
        if (auto source = context.query<ITfSource>()) {
            textEditSink_ = SinkAdvice{ source, __uuidof(ITfTextEditSink), static_cast<ITfTextEditSink*>(this) };
        }
    }
}


STDMETHODIMP TextService::Activate(ITfThreadMgr* manager, TfClientId id) {
    return ActivateEx(manager, id, 0);
}
STDMETHODIMP TextService::ActivateEx(ITfThreadMgr* manager, TfClientId id, DWORD flags) {
    if (!manager) return E_INVALIDARG;
    if (threadMgr_) return E_UNEXPECTED;
    threadMgr_ = manager;
    clientId_ = id;
    activateFlags_ = flags;
    if (auto ex = threadMgr_.query<ITfThreadMgrEx>()) {
        DWORD active = 0;
        if (SUCCEEDED(ex->GetActiveFlags(&active))) activateFlags_ |= active;
    }
    // Prepare the UI before advising sinks: some hosts call back immediately.
    HRESULT hr = E_FAIL;
    try {
        hr = onActivate(manager, id, activateFlags_);
        if (SUCCEEDED(hr)) hr = installEventListeners();
    } catch (...) { hr = E_FAIL; }
    if (FAILED(hr)) Deactivate();
    return hr;
}
STDMETHODIMP TextService::Deactivate() {
    if (!threadMgr_ || stopping_) return S_OK;
    stopping_ = true;
    uninstallEventListeners();
    try { onDeactivate(); } catch (...) {}
    composition = nullptr;
    threadMgr_ = nullptr;
    clientId_ = TF_CLIENTID_NULL;
    activateFlags_ = 0;
    stopping_ = false;
    return S_OK;
}
void TextService::refreshContext() {
    ComPtr<ITfDocumentMgr> doc;
    if (threadMgr_ && !stopping_) {
        threadMgr_->GetFocus(&doc);
        updateTextEditSink(doc);
        // The top context can change without a document focus notification
        // (for example when a temporary in-place editor appears).
        if (doc) onDocumentFocus(doc, doc);
    }
}
STDMETHODIMP TextService::OnInitDocumentMgr(ITfDocumentMgr*) { return S_OK; }
STDMETHODIMP TextService::OnUninitDocumentMgr(ITfDocumentMgr*) { return S_OK; }
STDMETHODIMP TextService::OnSetFocus(ITfDocumentMgr* next, ITfDocumentMgr* previous) {
    if (!stopping_) {
        updateTextEditSink(next);
        onDocumentFocus(next, previous);
    }
    return S_OK;
}
STDMETHODIMP TextService::OnPushContext(ITfContext*) { refreshContext(); return S_OK; }
STDMETHODIMP TextService::OnPopContext(ITfContext* popped) {
    onPopContext(popped);
    refreshContext();
    return S_OK;
}
STDMETHODIMP TextService::OnSetFocus(BOOL active) {
    try { if (!stopping_) onSetFocus(active != FALSE); } catch (...) { return E_FAIL; }
    return S_OK;
}
STDMETHODIMP TextService::OnActivated(REFCLSID cls, REFGUID, BOOL active) {
    if (cls == serviceId_ && !stopping_) {
        if (active) { refreshContext(); onSetFocus(true); }
        else { textEditSink_.unadvise(); onSetFocus(false); }
    }
    return S_OK;
}
STDMETHODIMP TextService::OnChange(REFGUID id) {
    if (id == GUID_COMPARTMENT_KEYBOARD_OPENCLOSE && !stopping_) onKeyboardStatusChanged();
    return S_OK;
}
STDMETHODIMP TextService::OnEndEdit(ITfContext *pContext, TfEditCookie ecReadOnly, ITfEditRecord *pEditRecord) {

    BOOL selChanged = FALSE;
    if(pEditRecord && pEditRecord->GetSelectionStatus(&selChanged) == S_OK) {
        if(selChanged && composition != nullptr) {
            TF_SELECTION selection = {};
            ULONG selectionNum = 0;
            if(pContext && pContext->GetSelection(ecReadOnly, TF_DEFAULT_SELECTION, 1, &selection, &selectionNum) == S_OK
                && selectionNum > 0 && selection.range != nullptr) {
                ComPtr<ITfRange> compRange;
                if(composition->GetRange(&compRange) == S_OK && compRange) {
                    LONG compareResult1;
                    LONG compareResult2;
                    if(compRange->CompareStart(ecReadOnly, selection.range, TF_ANCHOR_START, &compareResult1) == S_OK
                        && compRange->CompareEnd(ecReadOnly, selection.range, TF_ANCHOR_END, &compareResult2) == S_OK) {
                        if(compareResult1 == +1 || compareResult2 == -1) {
                            onSelectionOutside(pContext);
                        }
                    }
                }
                selection.range->Release();
            }
        }
    }

    return S_OK;
}


STDMETHODIMP TextService::OnTestKeyDown(ITfContext* ctx, WPARAM wp, LPARAM lp, BOOL* eaten) {
    if (!eaten) return E_POINTER;
    *eaten = FALSE;
    try { if (!stopping_) *eaten = filterKeyDown(ctx, KeyEvent(WM_KEYDOWN, wp, lp)); }
    catch (...) { return E_FAIL; }
    return S_OK;
}
STDMETHODIMP TextService::OnKeyDown(ITfContext* ctx, WPARAM wp, LPARAM lp, BOOL* eaten) {
    if (!eaten) return E_POINTER;
    *eaten = FALSE;
    if (stopping_) return S_OK;
    try {
        KeyEvent event(WM_KEYDOWN, wp, lp);
        // Some applications omit OnTestKeyDown.
        if (!filterKeyDown(ctx, event)) { onUnhandledKey(event); return S_OK; }
        // Modifier and mode keys can arrive before there is an editable document.
        if (!ctx || !threadMgr_ || wp == VK_SHIFT || wp == VK_LSHIFT || wp == VK_RSHIFT) {
            *eaten = onKeyDown(ctx, event);
            return S_OK;
        }
        bool ran = false;
        auto session = ComPtr<EditSession>::make(ctx, [&](EditSession* current, TfEditCookie) {
            ran = true;
            auto previous = std::exchange(keySession_, current);
            try { *eaten = onKeyDown(ctx, event); } catch (...) { *eaten = FALSE; }
            keySession_ = previous;
        });
        HRESULT result = E_FAIL;
        HRESULT hr = ctx->RequestEditSession(clientId_, session, TF_ES_SYNC | TF_ES_READWRITE, &result);
        // Only dispatch outside the session if the callback never ran. The
        // adapter can still use a read lock for detached preedit or queue a commit.
        if (!ran && (FAILED(hr) || FAILED(result))) *eaten = onKeyDown(ctx, event);
    } catch (...) { return E_FAIL; }
    return S_OK;
}
STDMETHODIMP TextService::OnTestKeyUp(ITfContext*, WPARAM wp, LPARAM lp, BOOL* eaten) {
    if (!eaten) return E_POINTER;
    *eaten = filterKeyUp(KeyEvent(WM_KEYUP, wp, lp));
    return S_OK;
}
STDMETHODIMP TextService::OnKeyUp(ITfContext*, WPARAM wp, LPARAM lp, BOOL* eaten) {
    if (!eaten) return E_POINTER;
    *eaten = FALSE;
    KeyEvent event(WM_KEYUP, wp, lp);
    try { if (filterKeyUp(event)) *eaten = onKeyUp(event); } catch (...) { return E_FAIL; }
    return S_OK;
}
STDMETHODIMP TextService::OnPreservedKey(ITfContext*, REFGUID, BOOL* eaten) {
    if (!eaten) return E_POINTER;
    *eaten = FALSE;
    return S_OK;
}
HRESULT TextService::startComposition(ITfContext* ctx, TfEditCookie cookie, ITfRange* range) {
    auto owner = ComPtr<ITfContextComposition>::queryFrom(ctx);
    if (!owner) return E_NOINTERFACE;
    ComPtr<ITfComposition> started;
    HRESULT hr = owner->StartComposition(cookie, range, this, &started);
    if (FAILED(hr) || !started) return FAILED(hr) ? hr : E_FAIL;
    composition = std::move(started);
    TF_SELECTION selection{};
    selection.range = range;
    selection.style.ase = TF_AE_NONE;
    ctx->SetSelection(cookie, 1, &selection);
    return S_OK;
}
HRESULT TextService::setCompositionString(TfEditCookie cookie, ITfRange* range, const wchar_t* text, LONG length, bool finish) {
    return range->SetText(cookie, finish ? 0 : TF_ST_CORRECTION, text, length);
}
HRESULT TextService::endComposition(TfEditCookie cookie) {
    auto active = std::move(composition);
    return active ? active->EndComposition(cookie) : S_FALSE;
}
STDMETHODIMP TextService::OnCompositionTerminated(TfEditCookie cookie, ITfComposition* stopped) {
    try { return onCompositionTerminated(cookie, stopped); } catch (...) { return E_FAIL; }
}
}
