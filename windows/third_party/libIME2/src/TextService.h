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
#pragma once
#include <windows.h>
#include <msctf.h>
#include "EditSession.h"
#include "KeyEvent.h"
#include "SinkAdvice.h"
#include "ComObject.h"

namespace Ime {
class TextService : public ComObject<
    ComInterface<ITfTextInputProcessorEx, ITfTextInputProcessor>,
    ComInterface<ITfThreadMgrEventSink>, ComInterface<ITfTextEditSink>,
    ComInterface<ITfKeyEventSink>, ComInterface<ITfCompositionSink>,
    ComInterface<ITfCompartmentEventSink>, ComInterface<ITfActiveLanguageProfileNotifySink>> {
public:
    STDMETHODIMP Activate(ITfThreadMgr *pThreadMgr, TfClientId tfClientId) override;
    STDMETHODIMP Deactivate() override;
    STDMETHODIMP ActivateEx(ITfThreadMgr *ptim, TfClientId tid, DWORD dwFlags) override;
    STDMETHODIMP OnInitDocumentMgr(ITfDocumentMgr *pDocMgr) override;
    STDMETHODIMP OnUninitDocumentMgr(ITfDocumentMgr *pDocMgr) override;
    STDMETHODIMP OnSetFocus(ITfDocumentMgr *pDocMgrFocus, ITfDocumentMgr *pDocMgrPrevFocus) override;
    STDMETHODIMP OnPushContext(ITfContext *pContext) override;
    STDMETHODIMP OnPopContext(ITfContext *pContext) override;
    STDMETHODIMP OnEndEdit(ITfContext *pContext, TfEditCookie ecReadOnly, ITfEditRecord *pEditRecord) override;
    STDMETHODIMP OnSetFocus(BOOL fForeground) override;
    STDMETHODIMP OnTestKeyDown(ITfContext *pContext, WPARAM wParam, LPARAM lParam, BOOL *pfEaten) override;
    STDMETHODIMP OnKeyDown(ITfContext *pContext, WPARAM wParam, LPARAM lParam, BOOL *pfEaten) override;
    STDMETHODIMP OnTestKeyUp(ITfContext *pContext, WPARAM wParam, LPARAM lParam, BOOL *pfEaten) override;
    STDMETHODIMP OnKeyUp(ITfContext *pContext, WPARAM wParam, LPARAM lParam, BOOL *pfEaten) override;
    STDMETHODIMP OnPreservedKey(ITfContext *pContext, REFGUID rguid, BOOL *pfEaten) override;
    STDMETHODIMP OnCompositionTerminated(TfEditCookie ecWrite, ITfComposition *pComposition) override;
    STDMETHODIMP OnChange(REFGUID rguid) override;
    STDMETHODIMP OnActivated(REFCLSID, REFGUID, BOOL) override;
protected:
    explicit TextService(REFCLSID id) : serviceId_(id) {}
    virtual ~TextService() = default;
    virtual HRESULT onActivate(ITfThreadMgr*, TfClientId, DWORD) = 0;
    virtual void onDeactivate() = 0;
    virtual void onSetFocus(bool) = 0;
    virtual void onDocumentFocus(ITfDocumentMgr*, ITfDocumentMgr*) = 0;
    virtual void onPopContext(ITfContext*) = 0;
    virtual void onSelectionOutside(ITfContext*) = 0;
    virtual void onKeyboardStatusChanged() = 0;
    virtual bool filterKeyDown(ITfContext*, const KeyEvent&) = 0;
    virtual bool onKeyDown(ITfContext*, const KeyEvent&) = 0;
    virtual void onUnhandledKey(const KeyEvent&) = 0;
    virtual bool filterKeyUp(const KeyEvent&) = 0;
    virtual bool onKeyUp(const KeyEvent&) = 0;
    virtual HRESULT onCompositionTerminated(TfEditCookie, ITfComposition*) = 0;
    HRESULT startComposition(ITfContext*, TfEditCookie, ITfRange*);
    HRESULT setCompositionString(TfEditCookie, ITfRange*, const wchar_t*, LONG, bool);
    HRESULT endComposition(TfEditCookie);
    ComPtr<ITfComposition> composition;
    EditSession* keySession_ = nullptr; // borrowed only during synchronous dispatch
private:
    HRESULT installEventListeners();
    void uninstallEventListeners();
    void updateTextEditSink(ITfDocumentMgr*);
    void refreshContext();
    CLSID serviceId_;
    ComPtr<ITfThreadMgr> threadMgr_;
    TfClientId clientId_ = TF_CLIENTID_NULL;
    DWORD activateFlags_ = 0;
    bool keysAdvised_ = false, stopping_ = false;
    SinkAdvice threadMgrEventSink_, activateLanguageProfileNotifySink_, keyboardOPenCloseSink_, textEditSink_;
};
}
