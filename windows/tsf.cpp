#ifndef UNICODE
#define UNICODE
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <msctf.h>
#include <textstor.h>
#include <ctffunc.h>
#include <ctfutb.h>
#include <ocidl.h>
#include <olectl.h>
#include <oleauto.h>
#include <windowsx.h>
#include <shellapi.h>

#include "broker.h"
#include "candidate-anchor-policy.h"
#include "panel-navigation.h"
#include "tsf-commit-policy.h"
#ifdef KOREAN_ROMAN_PIME_IO
#include "pime-io.h"
#include "TextService.h"
#endif
#ifdef KOREAN_ROMAN_SEARCH_RPC
#include "search-rpc.h"
#endif

#include <algorithm>
#include <atomic>
#include <condition_variable>
#include <cwchar>
#include <functional>
#include <memory>
#include <mutex>
#include <new>
#include <string_view>
#include <thread>
#include <utility>

namespace {
constexpr CLSID ServiceId{0xf0303ca7, 0xda96, 0x4eb2, {0xaa,0xe9,0x9a,0xad,0x5b,0x66,0x80,0x09}};
constexpr GUID ProfileId{0x171d3698, 0x0eb7, 0x4a4e, {0xbd,0x62,0xca,0x66,0x51,0x06,0xac,0x94}};
constexpr LANGID Korean = MAKELANGID(LANG_KOREAN, SUBLANG_KOREAN);
constexpr wchar_t DisplayName[] = L"Korean Roman IME";
constexpr wchar_t WindowClass[] = L"KoreanRomanIME.Candidates.cffd653c";
constexpr UINT SelectionOutsideMessage = WM_APP + 72;
constexpr UINT ResponseMessage = WM_APP + 1, PanelDpiMessage = WM_APP + 3, CandidateActionMessage = WM_APP + 4;
constexpr UINT_PTR RefreshTimer = 1, ModeTimer = 2;
constexpr GUID SharedModeId{0x82e8181c, 0xd36a, 0x49da, {0xaf,0x44,0x03,0xc2,0xcb,0x68,0x1d,0x9f}};
constexpr int PageSize = 9;
HMODULE module;
std::atomic<long> objects{0};
ATOM candidateClassAtom = 0;

// Private user32 API: SearchHost keeps its chrome in a high z-band, so a normal
// WS_POPUP from the TIP stays invisible underneath. CreateWindowInBand is how
// in-process IME candidate windows surface above that band.
using CreateWindowInBandFn = HWND (WINAPI*)(DWORD, LPCWSTR, LPCWSTR, DWORD, int, int, int, int,
                                            HWND, HMENU, HINSTANCE, LPVOID, DWORD);
using GetWindowBandFn = BOOL (WINAPI*)(HWND, DWORD*);

CreateWindowInBandFn createWindowInBand = nullptr;
GetWindowBandFn getWindowBand = nullptr;

struct BandEnumState { DWORD pid; DWORD best; };
BOOL CALLBACK bandEnumProc(HWND hwnd, LPARAM param) {
    auto* state = reinterpret_cast<BandEnumState*>(param);
    DWORD owner = 0;
    GetWindowThreadProcessId(hwnd, &owner);
    if (owner != state->pid || !IsWindowVisible(hwnd)) return TRUE;
    DWORD band = 0;
    if (getWindowBand && getWindowBand(hwnd, &band) && band > state->best) state->best = band;
    return TRUE;
}

void resolveBandApis() {
    if (createWindowInBand && getWindowBand) return;
    HMODULE user32 = GetModuleHandleW(L"user32.dll");
    if (!user32) return;
    createWindowInBand = reinterpret_cast<CreateWindowInBandFn>(GetProcAddress(user32, "CreateWindowInBand"));
    getWindowBand = reinterpret_cast<GetWindowBandFn>(GetProcAddress(user32, "GetWindowBand"));
}

DWORD hostWindowBand() {
    resolveBandApis();
    if (!getWindowBand) return 0;
    const DWORD pid = GetCurrentProcessId();
    DWORD best = 0;
    HWND foreground = GetForegroundWindow();
    if (foreground) {
        DWORD owner = 0;
        GetWindowThreadProcessId(foreground, &owner);
        DWORD band = 0;
        if (owner == pid && getWindowBand(foreground, &band) && band > best) best = band;
    }
    BandEnumState data{pid, best};
    EnumWindows(bandEnumProc, reinterpret_cast<LPARAM>(&data));
    return data.best;
}

HWND sameProcessOwner() {
    HWND foreground = GetForegroundWindow();
    if (!foreground) return nullptr;
    DWORD owner = 0;
    GetWindowThreadProcessId(foreground, &owner);
    return owner == GetCurrentProcessId() ? foreground : nullptr;
}

template<class T>
class Com {
    T* pointer = nullptr;
public:
    Com() = default;
    explicit Com(T* value) : pointer(value) { if (pointer) pointer->AddRef(); }
    Com(const Com& value) : Com(value.get()) {}
    Com(Com&& value) noexcept : pointer(std::exchange(value.pointer, nullptr)) {}
    Com& operator=(Com value) noexcept { std::swap(pointer, value.pointer); return *this; }
    ~Com() { if (pointer) pointer->Release(); }
    T* get() const { return pointer; }
    T** put() { *this = {}; return &pointer; }
    T* operator->() const { return pointer; }
    explicit operator bool() const { return pointer != nullptr; }
    template<class U> HRESULT as(Com<U>& value) const {
        return pointer ? pointer->QueryInterface(__uuidof(U), reinterpret_cast<void**>(value.put())) : E_POINTER;
    }
};

bool sameContext(ITfContext* a, ITfContext* b) {
    if (a == b) return true;
    if (!a || !b) return false;
    Com<IUnknown> first, second;
    return SUCCEEDED(a->QueryInterface(IID_IUnknown, reinterpret_cast<void**>(first.put())))
        && SUCCEEDED(b->QueryInterface(IID_IUnknown, reinterpret_cast<void**>(second.put())))
        && first.get() == second.get();
}

void traceEdit(bool enabled, const wchar_t* event, HRESULT result) {
    if (!enabled) return;
    wchar_t line[160]{};
    std::swprintf(line, 160, L"KoreanRomanIME TSF: %ls (HRESULT 0x%08lX)\n", event,
        static_cast<unsigned long>(result));
    OutputDebugStringW(line);
    // Opt-in diagnostics contain event names and HRESULTs only, never typed text.
    wchar_t temporary[MAX_PATH]{}, path[MAX_PATH]{};
    const DWORD count = GetTempPathW(MAX_PATH, temporary);
    if (count == 0 || count >= MAX_PATH) return;
    const int n = std::swprintf(path, MAX_PATH, L"%lsKoreanRomanIME-tsf-%lu.log", temporary,
        static_cast<unsigned long>(GetCurrentProcessId()));
    if (n <= 0 || n >= MAX_PATH) return;
    HANDLE file = CreateFileW(path, FILE_APPEND_DATA, FILE_SHARE_READ | FILE_SHARE_WRITE,
        nullptr, OPEN_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
    if (file == INVALID_HANDLE_VALUE) return;
    DWORD written = 0;
    WriteFile(file, line, static_cast<DWORD>(std::wcslen(line) * sizeof(wchar_t)), &written, nullptr);
    CloseHandle(file);
}

#ifdef KOREAN_ROMAN_PIME_IO
using Edit = pime_io::Edit;
#else
class Edit final : public ITfEditSession {
    std::atomic<ULONG> references{1};
    std::function<HRESULT(TfEditCookie)> callback;
public:
    Edit(ITfContext*, std::atomic<long>&, std::function<HRESULT(TfEditCookie)> value) : callback(std::move(value)) { ++objects; }
    ~Edit() { --objects; }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** result) override {
        if (!result) return E_POINTER;
        *result = nullptr;
        if (iid != IID_IUnknown && iid != __uuidof(ITfEditSession)) return E_NOINTERFACE;
        *result = static_cast<ITfEditSession*>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++references; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG remaining = --references;
        if (!remaining) delete this;
        return remaining;
    }
    HRESULT STDMETHODCALLTYPE DoEditSession(TfEditCookie cookie) override {
        try { return callback(cookie); } catch (...) { return E_FAIL; }
    }
};
#endif

struct Worker {
    std::mutex mutex;
    std::condition_variable_any ready;
    std::optional<Request> pending, dictionaryPending;
    unsigned latest = 0;
    // All four flags are protected by mutex. Cold launches remain serialized.
    bool warm = false, previewPending = false, parallel = false, fullReady = false;
    std::optional<std::pair<Request, std::optional<Reply>>> answer;
    std::jthread thread, dictionaryThread;
    HWND replyWindow = nullptr; // protected by mutex while the worker is running

    void retarget(HWND next) {
        std::scoped_lock lock(mutex);
        replyWindow = next;
        if (answer) PostMessageW(replyWindow, ResponseMessage, 0, 0);
    }
#ifdef KOREAN_ROMAN_SEARCH_RPC
    bool restrictedSearch = false;
#endif

    void start(HWND window) {
#ifdef KOREAN_ROMAN_SEARCH_RPC
        restrictedSearch = search::isSearchPackage();
#endif
        start(window, [this](const Request& request, std::stop_token stop) {
#ifdef KOREAN_ROMAN_SEARCH_RPC
            if (restrictedSearch) return search::query(request);
#endif
            return AskBroker(module, request, stop);
        });
    }

    // The broker can serve composition while its dictionary thread is busy.
    // Overlap the two lanes once the broker is up. Keep just the latest spelling.
    template<class Query>
    void start(HWND window, Query query) {
        replyWindow = window;
        auto run = [this, query](std::stop_token stop, bool dictionary) {
            auto& slot = dictionary ? dictionaryPending : pending;
            while (!stop.stop_requested()) {
                Request request;
                {
                    std::unique_lock lock(mutex);
                    if (!ready.wait(lock, stop, [&] { return slot.has_value(); }) || stop.stop_requested()) return;
                    request = std::move(*slot);
                    slot.reset();
                }
                const bool preview = !dictionary && request.operation == 1 && !request.text.empty();
                if (preview) request.operation = 4;
                std::optional<Reply> reply;
                try { reply = query(request, stop); } catch (...) { }
                std::scoped_lock lock(mutex);
                if (stop.stop_requested()) return;
                if (reply) warm = true;
                if (request.generation != latest) continue;
                if (preview) {
                    previewPending = false;
                    if (fullReady) continue; // never regress from a final list
                } else if (dictionary) {
                    if (!reply && parallel && previewPending) {
                        // A failed speculative lookup gets the serial fallback.
                        parallel = false;
                        warm = false;
                        continue;
                    }
                    fullReady = true;
                }
                if (!preview || reply) {
                    answer.emplace(request, std::move(reply));
                    PostMessageW(replyWindow, ResponseMessage, 0, 0);
                }
                if (preview && !parallel) {
                    request.operation = 1;
                    dictionaryPending = std::move(request);
                    ready.notify_all();
                }
            }
        };
        thread = std::jthread(run, false);
        dictionaryThread = std::jthread(run, true);
    }

    void send(Request request) {
        std::scoped_lock lock(mutex);
        latest = request.generation;
        answer.reset();
        dictionaryPending.reset();
        previewPending = request.operation == 1 && !request.text.empty();
        parallel = warm && previewPending;
        fullReady = false;
        if (parallel) dictionaryPending = request;
        pending = std::move(request);
        ready.notify_all();
    }

    auto take() {
        std::scoped_lock lock(mutex);
        return std::exchange(answer, std::nullopt);
    }

    void stop() {
        if (!thread.joinable()) return;
        thread.request_stop();
        dictionaryThread.request_stop();
#ifdef KOREAN_ROMAN_SEARCH_RPC
        if (restrictedSearch) {
            RpcCancelThreadEx(thread.native_handle(), 0);
            if (dictionaryThread.joinable()) RpcCancelThreadEx(dictionaryThread.native_handle(), 0);
        }
#endif
        thread.join();
        if (dictionaryThread.joinable()) dictionaryThread.join();
        warm = previewPending = parallel = fullReady = false;
        dictionaryPending.reset();
        pending.reset();
        answer.reset();
    }
};

class ModeItem final : public ITfLangBarItemButton, public ITfSource {
    std::atomic<ULONG> references{1};
    Com<ITfLangBarItemSink> sink;
    std::function<void()> toggle, settingsAction;
    unsigned mode = 0;
    static constexpr const wchar_t* Glyphs[] = {L"한", L"자모", L"a", L"A"};
    static constexpr const wchar_t* Names[] = {
        L"Korean input", L"Korean letters", L"English lowercase", L"English uppercase"
    };

public:
    explicit ModeItem(std::function<void()> action, std::function<void()> settings = {})
        : toggle(std::move(action)), settingsAction(std::move(settings)) { ++objects; }
    ~ModeItem() { --objects; }
    void update(unsigned value) {
        if (mode == value) return;
        mode = value;
        notify();
    }
    void notify() {
        if (sink) sink->OnUpdate(TF_LBI_ICON | TF_LBI_TEXT | TF_LBI_TOOLTIP);
    }
    void detach() { toggle = {}; settingsAction = {}; sink = {}; }

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** result) override {
        if (!result) return E_POINTER;
        *result = nullptr;
        if (iid == IID_IUnknown || iid == __uuidof(ITfLangBarItem) || iid == __uuidof(ITfLangBarItemButton))
            *result = static_cast<ITfLangBarItemButton*>(this);
        else if (iid == __uuidof(ITfSource)) *result = static_cast<ITfSource*>(this);
        else return E_NOINTERFACE;
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++references; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG remaining = --references;
        if (!remaining) delete this;
        return remaining;
    }
    HRESULT STDMETHODCALLTYPE GetInfo(TF_LANGBARITEMINFO* info) override {
        if (!info) return E_POINTER;
        *info = {};
        info->clsidService = ServiceId;
        info->guidItem = GUID_LBI_INPUTMODE;
        // Do not set TF_LBI_STYLE_SHOWNINTRAY: that places a second IME button in the
        // notification area. Mode stays on the native input indicator; settings open
        // from the language-bar item menu or ITfFnConfigure.
        info->dwStyle = TF_LBI_STYLE_BTN_BUTTON | TF_LBI_STYLE_BTN_MENU;
        lstrcpynW(info->szDescription, DisplayName, static_cast<int>(std::size(info->szDescription)));
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetStatus(DWORD* status) override {
        if (!status) return E_POINTER;
        *status = 0;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE Show(BOOL) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE GetTooltipString(BSTR* text) override { return copyText(text, Names[mode]); }
    HRESULT STDMETHODCALLTYPE GetText(BSTR* text) override { return copyText(text, Glyphs[mode]); }
    static constexpr UINT SettingsCommand = 1;
    static const wchar_t* settingsLabel() {
        switch (PRIMARYLANGID(GetUserDefaultUILanguage())) {
        case LANG_CHINESE: return SUBLANGID(GetUserDefaultUILanguage()) == SUBLANG_CHINESE_SIMPLIFIED
                                    ? L"设置" : L"設定";
        case LANG_KOREAN: return L"설정";
        case LANG_JAPANESE: return L"設定";
        default: return L"Settings";
        }
    }

    // Some hosts forward right-clicks, others build the menu through InitMenu.
    // The candidate window can be hidden, non-activating or message-only.
    static UINT popup(POINT point) {
        HMENU menu = CreatePopupMenu();
        if (!menu) return SettingsCommand;
        if (!AppendMenuW(menu, MF_STRING, SettingsCommand, settingsLabel())) {
            DestroyMenu(menu);
            return SettingsCommand;
        }
        HWND owner = CreateWindowExW(WS_EX_TOOLWINDOW, L"STATIC", L"", WS_POPUP,
                                     point.x, point.y, 1, 1, nullptr, nullptr, module, nullptr);
        UINT command = SettingsCommand;
        if (owner) {
            SetForegroundWindow(owner);
            command = TrackPopupMenuEx(menu, TPM_RETURNCMD | TPM_RIGHTBUTTON | TPM_NONOTIFY,
                                       point.x, point.y, owner, nullptr);
            DestroyWindow(owner);
        }
        DestroyMenu(menu);
        return command;
    }
    HRESULT STDMETHODCALLTYPE OnClick(TfLBIClick click, POINT point, const RECT*) override {
        try {
            // The modal menu may pump a TSF deactivation. Keep only the independent launcher.
            if (click == TF_LBI_CLK_RIGHT) {
                auto open = settingsAction;
                if (open && popup(point) == SettingsCommand) open();
            } else if (click == TF_LBI_CLK_LEFT) {
                auto action = toggle;
                if (action) action();
            }
        } catch (...) { return E_FAIL; }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE InitMenu(ITfMenu* menu) override {
        if (!menu) return E_POINTER;
        const auto label = settingsLabel();
        return menu->AddMenuItem(SettingsCommand, 0, nullptr, nullptr, label,
                                 static_cast<ULONG>(wcslen(label)), nullptr);
    }
    HRESULT STDMETHODCALLTYPE OnMenuSelect(UINT id) override {
        try {
            if (id == SettingsCommand && settingsAction) settingsAction();
        } catch (...) { return E_FAIL; }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetIcon(HICON* icon) override {
        if (!icon) return E_POINTER;
        *icon = nullptr;
        constexpr int size = 32;
        BITMAPINFO bitmap{};
        bitmap.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
        bitmap.bmiHeader.biWidth = size;
        bitmap.bmiHeader.biHeight = -size;
        bitmap.bmiHeader.biPlanes = 1;
        bitmap.bmiHeader.biBitCount = 32;
        VOID* pixels = nullptr;
        HDC canvas = CreateCompatibleDC(nullptr);
        if (!canvas) return E_OUTOFMEMORY;
        HBITMAP colors = CreateDIBSection(canvas, &bitmap, DIB_RGB_COLORS, &pixels, nullptr, 0);
        BYTE maskBits[size * size / 8]{};
        HBITMAP mask = CreateBitmap(size, size, 1, 1, maskBits);
        HFONT font = CreateFontW(mode == 1 ? -15 : -25, 0, 0, 0, FW_SEMIBOLD, FALSE, FALSE, FALSE, DEFAULT_CHARSET,
            OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, ANTIALIASED_QUALITY, DEFAULT_PITCH, L"Malgun Gothic");
        if (colors && mask && font) {
            HGDIOBJ previous = SelectObject(canvas, colors);
            HGDIOBJ previousFont = SelectObject(canvas, font);
            RECT area{0, 0, size, size};
            FillRect(canvas, &area, GetSysColorBrush(COLOR_WINDOW));
            SetBkMode(canvas, TRANSPARENT);
            SetTextColor(canvas, GetSysColor(COLOR_WINDOWTEXT));
            DrawTextW(canvas, Glyphs[mode], -1, &area, DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_NOPREFIX);
            GdiFlush();
            auto* rgba = static_cast<DWORD*>(pixels);
            for (int i = 0; i < size * size; ++i) rgba[i] |= 0xff000000;
            SelectObject(canvas, previousFont);
            SelectObject(canvas, previous);
            ICONINFO definition{TRUE, 0, 0, mask, colors};
            *icon = CreateIconIndirect(&definition);
        }
        if (font) DeleteObject(font);
        if (mask) DeleteObject(mask);
        if (colors) DeleteObject(colors);
        DeleteDC(canvas);
        return *icon ? S_OK : E_FAIL;
    }
    HRESULT STDMETHODCALLTYPE AdviseSink(REFIID iid, IUnknown* target, DWORD* cookie) override {
        if (!target || !cookie) return E_POINTER;
        if (iid != __uuidof(ITfLangBarItemSink) || sink) return CONNECT_E_ADVISELIMIT;
        HRESULT result = target->QueryInterface(iid, reinterpret_cast<void**>(sink.put()));
        if (SUCCEEDED(result)) *cookie = 1;
        return result;
    }
    HRESULT STDMETHODCALLTYPE UnadviseSink(DWORD cookie) override {
        if (cookie != 1 || !sink) return CONNECT_E_NOCONNECTION;
        sink = {};
        return S_OK;
    }

private:
    static HRESULT copyText(BSTR* target, const wchar_t* value) {
        if (!target) return E_POINTER;
        *target = SysAllocString(value);
        return *target ? S_OK : E_OUTOFMEMORY;
    }
};

// An independent snapshot lets the host retain the element after the
// composition ends without retaining the text service or its input context.
class CandidateElement final : public ITfCandidateListUIElementBehavior,
                               public ITfIntegratableCandidateListUIElement {
    std::atomic<ULONG> refs{1};
    Com<ITfDocumentMgr> document;
    std::vector<std::wstring> strings;
    UINT selection = 0;
    UINT pageSize = PageSize;
    BOOL shown = TRUE;
    std::function<void(int)> action;
    std::function<void()> hide;
public:
    CandidateElement(std::function<void(int)> act, std::function<void()> hideWindow)
        : action(std::move(act)), hide(std::move(hideWindow)) { ++objects; }
    ~CandidateElement() { --objects; }
    void detach() { action = {}; hide = {}; document = {}; }
    void pauseActions() { action = {}; }
    void setAction(std::function<void(int)> act) { action = std::move(act); }
    void snapshot(ITfDocumentMgr* doc, const std::vector<Option>& choices, int selected, int rows,
                  bool menuLabels = false) {
        document = Com<ITfDocumentMgr>(doc);
        strings.clear();
        for (const auto& choice : choices)
            strings.push_back(menuLabels && !choice.label.empty() ? choice.label : choice.output);
        pageSize = static_cast<UINT>(std::max(1, rows));
        selection = static_cast<UINT>(std::max(0, selected));
    }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        if (iid == __uuidof(ITfIntegratableCandidateListUIElement))
            *out = static_cast<ITfIntegratableCandidateListUIElement*>(this);
        else if (iid == IID_IUnknown || iid == __uuidof(ITfUIElement) ||
                 iid == __uuidof(ITfCandidateListUIElement) || iid == __uuidof(ITfCandidateListUIElementBehavior))
            *out = static_cast<ITfCandidateListUIElementBehavior*>(this);
        else return E_NOINTERFACE;
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }
    ULONG STDMETHODCALLTYPE Release() override { ULONG n = --refs; if (!n) delete this; return n; }
    HRESULT STDMETHODCALLTYPE GetDescription(BSTR* out) override {
        if (!out) return E_POINTER;
        *out = SysAllocString(L"Korean Roman IME candidates");
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE GetGUID(GUID* out) override {
        if (!out) return E_POINTER;
        *out = GUID{0x8261bed5, 0x8ac7, 0x4bba, {0x81,0x6f,0x68,0x07,0x1d,0x55,0xa6,0x10}};
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE Show(BOOL show) override {
        shown = show;
        if (!shown && hide) hide();
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE IsShown(BOOL* out) override {
        if (!out) return E_POINTER;
        *out = shown;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetUpdatedFlags(DWORD* out) override {
        if (!out) return E_POINTER;
        *out = TF_CLUIE_DOCUMENTMGR | TF_CLUIE_COUNT | TF_CLUIE_SELECTION |
            TF_CLUIE_STRING | TF_CLUIE_PAGEINDEX | TF_CLUIE_CURRENTPAGE;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetDocumentMgr(ITfDocumentMgr** out) override {
        if (!out) return E_POINTER;
        *out = document.get();
        if (*out) (*out)->AddRef();
        return *out ? S_OK : E_FAIL;
    }
    HRESULT STDMETHODCALLTYPE GetCount(UINT* out) override {
        if (!out) return E_POINTER;
        *out = static_cast<UINT>(strings.size());
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetSelection(UINT* out) override {
        if (!out) return E_POINTER;
        *out = selection;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetString(UINT index, BSTR* out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        if (index >= strings.size()) return E_INVALIDARG;
        *out = SysAllocStringLen(strings[index].data(), static_cast<UINT>(strings[index].size()));
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE GetPageIndex(UINT* indexes, UINT size, UINT* count) override {
        if (!count) return E_POINTER;
        *count = static_cast<UINT>((strings.size() + pageSize - 1) / pageSize);
        if (!indexes) return size ? E_POINTER : S_OK;
        for (UINT i = 0; i < std::min(size, *count); ++i) indexes[i] = i * pageSize;
        return size < *count ? S_FALSE : S_OK;
    }
    HRESULT STDMETHODCALLTYPE SetPageIndex(UINT* indexes, UINT count) override {
        if (!indexes && count) return E_POINTER;
        // The shared navigation engine owns page boundaries.
        if (count != (strings.size() + pageSize - 1) / pageSize) return E_INVALIDARG;
        for (UINT i = 0; i < count; ++i) if (indexes[i] != i * pageSize) return E_INVALIDARG;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetCurrentPage(UINT* out) override {
        if (!out) return E_POINTER;
        *out = selection / pageSize;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE SetSelection(UINT index) override {
        if (index >= strings.size()) return E_INVALIDARG;
        if (!action) return E_FAIL;
        action(static_cast<int>(index));
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE Finalize() override {
        if (!action) return E_FAIL;
        action(-1);
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE Abort() override {
        if (!action) return E_FAIL;
        action(-2);
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE SetIntegrationStyle(GUID style) override {
        constexpr GUID searchBox{0xe6d1bd11, 0x82f7, 0x4903, {0xae,0x21,0x1a,0x63,0x97,0xcd,0xe2,0xeb}};
        return style == searchBox ? S_OK : E_INVALIDARG;
    }
    HRESULT STDMETHODCALLTYPE GetSelectionStyle(TfIntegratableCandidateListSelectionStyle* out) override {
        if (!out) return E_POINTER;
        *out = STYLE_ACTIVE_SELECTION;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnKeyDown(WPARAM key, LPARAM, BOOL* eaten) override {
        if (!eaten) return E_POINTER;
        *eaten = FALSE;
        if (!action || strings.empty() || (GetKeyState(VK_CONTROL) | GetKeyState(VK_MENU)) < 0) return S_OK;
        if (key == VK_UP || key == VK_DOWN) {
            action(key == VK_UP ? -4 : -5);
            *eaten = TRUE;
        }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE ShowCandidateNumbers(BOOL* out) override {
        if (!out) return E_POINTER;
        *out = TRUE;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE FinalizeExactCompositionString() override {
        if (!action) return E_FAIL;
        action(-3);
        return S_OK;
    }
};

template<class Interface>
class SearchCandidateObject : public Interface {
    std::atomic<ULONG> refs{1};
protected:
    SearchCandidateObject() { ++objects; }
    virtual ~SearchCandidateObject() { --objects; }
public:
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        if (iid != IID_IUnknown && iid != __uuidof(Interface)) return E_NOINTERFACE;
        *out = static_cast<Interface*>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++refs; }
    ULONG STDMETHODCALLTYPE Release() override {
        const ULONG count = --refs;
        if (!count) delete this;
        return count;
    }
};

using SearchStrings = std::shared_ptr<const std::vector<std::wstring>>;

class SearchCandidate final : public SearchCandidateObject<ITfCandidateString> {
    SearchStrings strings;
    ULONG index;
public:
    SearchCandidate(SearchStrings values, ULONG i) : strings(std::move(values)), index(i) {}
    HRESULT STDMETHODCALLTYPE GetString(BSTR* out) override {
        if (!out) return E_POINTER;
        const auto& value = (*strings)[index];
        *out = SysAllocStringLen(value.data(), static_cast<UINT>(value.size()));
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE GetIndex(ULONG* out) override {
        if (!out) return E_POINTER;
        *out = index;
        return S_OK;
    }
};

class SearchCandidateEnumerator final : public SearchCandidateObject<IEnumTfCandidates> {
    SearchStrings strings;
    ULONG position;
public:
    SearchCandidateEnumerator(SearchStrings values, ULONG start = 0) : strings(std::move(values)), position(start) {}
    HRESULT STDMETHODCALLTYPE Clone(IEnumTfCandidates** out) override {
        if (!out) return E_POINTER;
        *out = new (std::nothrow) SearchCandidateEnumerator(strings, position);
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE Next(ULONG count, ITfCandidateString** out, ULONG* fetched) override {
        if ((!out && count) || (!fetched && count != 1)) return E_POINTER;
        if (fetched) *fetched = 0;
        ULONG copied = 0;
        while (copied < count && position < strings->size()) {
            out[copied] = new (std::nothrow) SearchCandidate(strings, position);
            if (!out[copied]) {
                position -= copied;
                for (ULONG i = 0; i < copied; ++i) {
                    out[i]->Release();
                    out[i] = nullptr;
                }
                return E_OUTOFMEMORY;
            }
            ++copied;
            ++position;
        }
        if (fetched) *fetched = copied;
        return copied == count ? S_OK : S_FALSE;
    }
    HRESULT STDMETHODCALLTYPE Reset() override { position = 0; return S_OK; }
    HRESULT STDMETHODCALLTYPE Skip(ULONG count) override {
        const ULONG skipped = std::min(count, static_cast<ULONG>(strings->size()) - position);
        position += skipped;
        return skipped == count ? S_OK : S_FALSE;
    }
};

class SearchCandidateList final : public SearchCandidateObject<ITfCandidateList> {
    SearchStrings strings;
public:
    explicit SearchCandidateList(SearchStrings values) : strings(std::move(values)) {}
    HRESULT STDMETHODCALLTYPE EnumCandidates(IEnumTfCandidates** out) override {
        if (!out) return E_POINTER;
        *out = new (std::nothrow) SearchCandidateEnumerator(strings);
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE GetCandidate(ULONG index, ITfCandidateString** out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        if (index >= strings->size()) return E_INVALIDARG;
        *out = new (std::nothrow) SearchCandidate(strings, index);
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE GetCandidateNum(ULONG* out) override {
        if (!out) return E_POINTER;
        *out = static_cast<ULONG>(strings->size());
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE SetResult(ULONG index, TfCandidateResult) override {
        return index < strings->size() ? S_OK : E_INVALIDARG;
    }
};

#ifdef KOREAN_ROMAN_PIME_IO
class TextService final : public Ime::TextService,
#else
class TextService final : public ITfTextInputProcessorEx, public ITfKeyEventSink,
                          public ITfThreadMgrEventSink, public ITfCompositionSink,
#endif
                          public ITfFunctionProvider, public ITfFnSearchCandidateProvider,
                          public ITfFnConfigure {
    std::atomic<ULONG> references{1};
    Com<ITfThreadMgr> manager;
    Com<ITfLangBarItemMgr> languageBar;
    Com<ModeItem> modeItem;
    Com<ITfCompartment> sharedMode;
    Com<ITfUIElementMgr> uiManager;
    Com<ITfSourceSingle> functionSource;
    Com<CandidateElement> candidateElement;
    DWORD candidateElementId = TF_INVALID_COOKIE;
    unsigned candidateGeneration = 0;
    UINT_PTR candidateActionRevision = 0;
    bool uiLess = false, immersive = false, messageOnly = false;
    bool bandWindow = false;
    DWORD windowBand = 0;
    Com<ITfContext> declinedInlineContext;
    bool startingInline = false, endedWhileStarting = false, finishingInline = false;
    std::wstring inlineWritten;
    Com<ITfRange> detachedSelection;
    bool detachedHasAcp = false;
    LONG detachedAcpStart = 0;
    LONG detachedAcpLength = 0;
    bool modeRegistered = false;
    Com<ITfContext> context;
    TfClientId client = 0;
#ifndef KOREAN_ROMAN_PIME_IO
    Com<ITfComposition> composition;
    DWORD threadSink = TF_INVALID_COOKIE;
#endif
    HWND window = nullptr;
    Worker worker;

    std::wstring input, rendered;
    std::vector<Option> options, baseOptions;
    std::vector<std::vector<Option>> tabOptions;
    std::vector<int> tabSelection;
    std::vector<std::wstring> styles;
    std::wstring styleHelp, actionHelp, originsTab;
    int styleIndex = 0;
    int baseSelection = 0;
    bool english = false, jamo = false, shiftTap = false, shiftHeld = false;
    unsigned generation = 0;
    Shortcuts shortcuts;
    CandidatePagingKeys candidatePagingKeys;
    std::wstring separationKeys = L"'";
    bool tsfTrace = false, tracedKeyTest = false, tracedKeyDown = false, tracedBrokerFailure = false;
    std::shared_ptr<std::atomic<unsigned>> focusEpoch = std::make_shared<std::atomic<unsigned>>(0);
    std::shared_ptr<std::atomic<unsigned>> preeditEpoch = std::make_shared<std::atomic<unsigned>>(0);
    ULONGLONG nextShortcutRead = 0;
    unsigned deferredMenu = 0;
    bool openingMenu = false;
    int selection = 0, deferredDigit = -1, deferredPage = 0;
    bool menu = false, awaiting = false, pendingCommit = false, foreground = true;
    bool needsRender = false, caretAway = false, popupOnly = false, updatingInput = false;
    bool fastCandidates = false;
    std::wstring suffix;
    RECT anchor{};
    unsigned popupRetries = 0;
    bool hasAnchor = false;
    int rowHeight = 36, panelHeader = 0, panelFooter = 0;
    HFONT candidateFont = nullptr;
    int paintedFontSize = 0;
    RECT popupBounds{};
    HDC paintBuffer = nullptr;
    HBITMAP paintBitmap = nullptr;
    int paintWidth = 0, paintHeight = 0;

    template<class Action>
    HRESULT edit(ITfContext* target, DWORD flags, Action&& action) {
        if (!target || client == 0) return E_FAIL;
#ifdef KOREAN_ROMAN_PIME_IO
        // The PIME key callback already owns the edit lock on this context.
        if (keySession_ && sameContext(target, keySession_->context()))
            return action(keySession_->editCookie());
#endif
        Edit* session = new (std::nothrow) Edit(target, objects, std::forward<Action>(action));
        if (!session) return E_OUTOFMEMORY;
        HRESULT result = E_FAIL;
        HRESULT request = target->RequestEditSession(client, session, TF_ES_SYNC | flags, &result);
        session->Release();
        return FAILED(request) ? request : result;
    }

    // Keep the language-bar menu item in sync for hosts that still show the
    // desktop language bar. Never fall back to a Shell_NotifyIcon tray icon.
    void updateModeIcon() {
        if (modeItem)
            modeItem->update(english ? (GetKeyState(VK_CAPITAL) & 1 ? 3u : 2u) : jamo ? 1u : 0u);
    }

    void publishConversionMode() {
        if (!foreground || !manager) return;
        Com<ITfCompartmentMgr> compartments;
        Com<ITfCompartment> conversion;
        if (FAILED(manager.as(compartments)) ||
            FAILED(compartments->GetCompartment(GUID_COMPARTMENT_KEYBOARD_INPUTMODE_CONVERSION, conversion.put())))
            return;
        VARIANT value{};
        value.vt = VT_I4;
        value.lVal = english ? TF_CONVERSIONMODE_ALPHANUMERIC : TF_CONVERSIONMODE_NATIVE;
        conversion->SetValue(client, &value);
        // Keep the text service open even in our internal English pass-through mode.
        Com<ITfCompartment> open;
        if (SUCCEEDED(compartments->GetCompartment(GUID_COMPARTMENT_KEYBOARD_OPENCLOSE, open.put()))) {
            VARIANT current{};
            if (FAILED(open->GetValue(&current)) || current.vt != VT_I4 || current.lVal == 0) {
                value.lVal = TRUE;
                open->SetValue(client, &value);
            }
            VariantClear(&current);
        }
    }

    void writeMode() {
        if (sharedMode) {
            VARIANT value{};
            value.vt = VT_I4;
            value.lVal = (english ? 1 : 0) | (jamo ? 2 : 0);
            sharedMode->SetValue(client, &value);
        }
        publishConversionMode();
        updateModeIcon();
    }

    void syncMode() {
        bool previousEnglish = english;
        if (sharedMode && input.empty() && !shiftHeld) {
            VARIANT value{};
            if (SUCCEEDED(sharedMode->GetValue(&value)) && value.vt == VT_I4) {
                english = (value.lVal & 1) != 0;
                jamo = (value.lVal & 2) != 0;
            }
            VariantClear(&value);
        }
        if (english != previousEnglish) publishConversionMode();
        updateModeIcon();
    }

    void toggleEnglish() {
        if (!input.empty() && !finish(selectedText())) return;
        english = !english;
        writeMode();
    }

    void installModeItem() {
        Com<ITfCompartmentMgr> compartments;
        if (SUCCEEDED(manager->GetGlobalCompartment(compartments.put())))
            compartments->GetCompartment(SharedModeId, sharedMode.put());
        *modeItem.put() = new ModeItem([this] { syncMode(); toggleEnglish(); }, [] { StartSettings(module); });
        if (SUCCEEDED(manager.as(languageBar))) {
            const HRESULT hr = languageBar->AddItem(modeItem.get());
            modeRegistered = SUCCEEDED(hr);
            traceEdit(tsfTrace, L"Register input mode button", hr);
        }
        syncMode();
        publishConversionMode();
        SetTimer(window, ModeTimer, 300, nullptr);
    }

    static bool blocked(ITfContext* target, bool trace = false) {
        TF_STATUS status{};
        if (target && SUCCEEDED(target->GetStatus(&status)) && (status.dwDynamicFlags & TF_SD_READONLY)) {
            traceEdit(trace, L"read-only context", TS_E_READONLY);
            return true;
        }
        Com<ITfCompartmentMgr> compartments;
        if (!target || FAILED(target->QueryInterface(__uuidof(ITfCompartmentMgr),
                reinterpret_cast<void**>(compartments.put())))) return false;
        for (const GUID* id : {&GUID_COMPARTMENT_KEYBOARD_DISABLED, &GUID_COMPARTMENT_EMPTYCONTEXT}) {
            Com<ITfCompartment> compartment;
            if (FAILED(compartments->GetCompartment(*id, compartment.put()))) continue;
            VARIANT value;
            VariantInit(&value);
            HRESULT read = compartment->GetValue(&value);
            bool disabled = SUCCEEDED(read) && value.vt == VT_I4 && value.lVal != 0;
            VariantClear(&value);
            if (disabled) {
                traceEdit(trace, id == &GUID_COMPARTMENT_KEYBOARD_DISABLED ?
                    L"keyboard disabled" : L"empty context", S_FALSE);
                return true;
            }
        }
        return false;
    }

    static bool nearView(HWND viewWindow, HWND candidate) {
        return candidate && (!viewWindow || viewWindow == candidate || IsChild(viewWindow, candidate)
            || IsChild(candidate, viewWindow));
    }

    void fallbackAnchor(ITfContext* target) {
        if (!target) return;
        Com<ITfContextView> view;
        HWND viewWindow = nullptr;
        if (SUCCEEDED(target->GetActiveView(view.put())) && view) view->GetWnd(&viewWindow);
        GUITHREADINFO gui{sizeof(gui)};
        DWORD thread = viewWindow ? GetWindowThreadProcessId(viewWindow, nullptr) : GetCurrentThreadId();
        if (thread && GetGUIThreadInfo(thread, &gui)) {
            if (gui.hwndCaret && nearView(viewWindow, gui.hwndCaret) && gui.rcCaret.bottom > gui.rcCaret.top) {
                MapWindowPoints(gui.hwndCaret, nullptr, reinterpret_cast<POINT*>(&gui.rcCaret), 2);
                anchor = gui.rcCaret;
                hasAnchor = true;
                return;
            }
            // Qt chat editors often omit a Win32 caret. Prefer the focused control,
            // which is usually the composer, over the whole document view rectangle.
            if (gui.hwndFocus && nearView(viewWindow, gui.hwndFocus)) {
                DWORD focusThread = GetWindowThreadProcessId(gui.hwndFocus, nullptr);
                const DWORD self = GetCurrentThreadId();
                const bool attached = focusThread && focusThread != self
                    && AttachThreadInput(self, focusThread, TRUE);
                POINT caretPos{};
                const bool gotCaret = GetCaretPos(&caretPos) && (caretPos.x || caretPos.y);
                if (attached) AttachThreadInput(self, focusThread, FALSE);
                if (gotCaret) {
                    MapWindowPoints(gui.hwndFocus, nullptr, &caretPos, 1);
                    anchor = {caretPos.x, caretPos.y, caretPos.x, caretPos.y + 1};
                    hasAnchor = true;
                    return;
                }
                RECT client{};
                if (GetClientRect(gui.hwndFocus, &client) && client.bottom > client.top) {
                    const LONG inset = std::max<LONG>(1, (client.bottom - client.top) / 20);
                    RECT strip{client.left + inset, client.bottom - inset - 1,
                               client.left + inset + 1, client.bottom - 1};
                    MapWindowPoints(gui.hwndFocus, nullptr, reinterpret_cast<POINT*>(&strip), 2);
                    anchor = strip;
                    hasAnchor = true;
                    return;
                }
            }
        }
        if (hasAnchor || !view) return;
        RECT bounds{};
        if (SUCCEEDED(view->GetScreenExt(&bounds)) && bounds.left < bounds.right && bounds.top < bounds.bottom) {
            // Detached chat preedit has no native caret in some Qt text stores.
            // Use the lower edge only when the text range itself has no layout.
            const LONG y = popupOnly ? bounds.bottom - 1 : bounds.top;
            anchor = {bounds.left + (bounds.right - bounds.left) / 4, y,
                      bounds.left + (bounds.right - bounds.left) / 4, y + 1};
            hasAnchor = true;
        }
    }

    void position(TfEditCookie cookie, ITfRange* range) {
        Com<ITfContextView> view;
        if (FAILED(context->GetActiveView(view.put())) || !view) return;

        RECT screen{};
        const bool haveScreen = SUCCEEDED(view->GetScreenExt(&screen))
            && screen.left < screen.right && screen.top < screen.bottom;
        auto anchorTo = [&](RECT bounds) {
            anchor = bounds;
            hasAnchor = true;
        };
        auto usable = [&](const RECT& bounds) {
            const bool inlineDesktop = composition && !uiLess && !immersive && !messageOnly
                && !popupOnly;
            return ime::usableCandidateAnchor(bounds.right - bounds.left, bounds.bottom - bounds.top,
                haveScreen ? screen.right - screen.left : 0,
                haveScreen ? screen.bottom - screen.top : 0, inlineDesktop);
        };

        Com<ITfRange> end;
        BOOL clipped = FALSE;
        RECT bounds{};
        if (SUCCEEDED(range->Clone(end.put())) && SUCCEEDED(end->Collapse(cookie, TF_ANCHOR_END))
            && SUCCEEDED(view->GetTextExt(cookie, end.get(), &bounds, &clipped))
            && !clipped && usable(bounds)) {
            anchorTo(bounds);
            return;
        }
        // Some text stores expose a composition rectangle before they expose a collapsed caret.
        if (SUCCEEDED(view->GetTextExt(cookie, range, &bounds, &clipped))
            && !clipped && usable(bounds)) {
            bounds.left = bounds.right;
            anchorTo(bounds);
            return;
        }

        if (SUCCEEDED(range->Clone(end.put())) && SUCCEEDED(end->Collapse(cookie, TF_ANCHOR_START))
            && SUCCEEDED(view->GetTextExt(cookie, end.get(), &bounds, &clipped))
            && !clipped && usable(bounds)) {
            anchorTo(bounds);
            return;
        }

        HWND viewWindow = nullptr;
        view->GetWnd(&viewWindow);
        GUITHREADINFO gui{sizeof(gui)};
        DWORD thread = viewWindow ? GetWindowThreadProcessId(viewWindow, nullptr) : GetCurrentThreadId();
        if (thread && GetGUIThreadInfo(thread, &gui) && gui.hwndCaret
            && nearView(viewWindow, gui.hwndCaret)
            && gui.rcCaret.bottom > gui.rcCaret.top) {
            MapWindowPoints(gui.hwndCaret, nullptr, reinterpret_cast<POINT*>(&gui.rcCaret), 2);
            anchorTo(gui.rcCaret);
            return;
        }
        if (popupOnly) fallbackAnchor(context.get());
        // Keep this composition's last anchor while its editor has no current layout.
    }

    static HRESULT writeAtRange(ITfContext* target, TfEditCookie cookie, ITfRange* range,
                                const std::wstring& text) {
        const HRESULT result = range->SetText(cookie, 0, text.data(), static_cast<LONG>(text.size()));
        if (SUCCEEDED(result) && SUCCEEDED(range->Collapse(cookie, TF_ANCHOR_END))) {
            TF_SELECTION selection{};
            selection.range = range;
            selection.style.ase = TF_AE_NONE;
            target->SetSelection(cookie, 1, &selection);
        }
        // A failed caret update must not retry a successful text write.
        return result;
    }

    static HRESULT insertAtSelection(ITfContext* target, TfEditCookie cookie, const std::wstring& text) {
        if (text.empty()) return S_OK;
        Com<ITfInsertAtSelection> insert;
        HRESULT result = target->QueryInterface(__uuidof(ITfInsertAtSelection), reinterpret_cast<void**>(insert.put()));
        if (FAILED(result)) return result;
        result = insert->InsertTextAtSelection(cookie, TF_IAS_NOQUERY, text.data(),
            static_cast<LONG>(text.size()), nullptr);
        // Not all text stores expose the same selection API. Only use this
        // alternative when the first operation declares itself unsupported.
        if (result != E_NOTIMPL) return result;
        TF_SELECTION selection{};
        ULONG read = 0;
        result = target->GetSelection(cookie, TF_DEFAULT_SELECTION, 1, &selection, &read);
        if (FAILED(result) || read != 1 || !selection.range) return FAILED(result) ? result : E_FAIL;
        Com<ITfRange> range;
        *range.put() = selection.range; // Transfer GetSelection's reference.
        return writeAtRange(target, cookie, range.get(), text);
    }

    static bool unchangedPreedit(ITfRange* range, TfEditCookie cookie, const std::wstring& text, bool finish) {
        if (finish) return false;
        // An extra code unit distinguishes an exact match from a matching prefix.
        std::wstring current(text.size() + 1, L'\0');
        ULONG read = 0;
        HRESULT result = range->GetText(cookie, 0, current.data(), static_cast<ULONG>(current.size()), &read);
        return ime::samePreedit(false, SUCCEEDED(result) && read <= current.size(),
            std::wstring_view(current).substr(0, read), text);
    }

    static HRESULT readSelection(ITfContext* target, TfEditCookie cookie, Com<ITfRange>& range) {
        TF_SELECTION selected{};
        ULONG count = 0;
        HRESULT hr = target->GetSelection(cookie, TF_DEFAULT_SELECTION, 1, &selected, &count);
        *range.put() = selected.range;
        if (SUCCEEDED(hr) && count == 1 && range) return S_OK;
        // Some transient text stores expose only the insertion range.
        // Query it without replacing the user's current selection.
        Com<ITfInsertAtSelection> insert;
        if (FAILED(target->QueryInterface(__uuidof(ITfInsertAtSelection), reinterpret_cast<void**>(insert.put())))) return E_FAIL;
        hr = insert->InsertTextAtSelection(cookie, TF_IAS_QUERYONLY, nullptr, 0, range.put());
        return FAILED(hr) ? hr : range ? S_OK : E_FAIL;
    }

    static ime::SelectionState selectionState(ITfContext* target, TfEditCookie cookie, ITfRange* anchor,
                                 bool hasAcp, LONG expectedAcpStart, LONG expectedAcpLength) {
        Com<ITfRange> current;
        if (!anchor || FAILED(readSelection(target, cookie, current))) return ime::SelectionState::Unknown;
        Com<ITfRangeACP> acp;
        LONG start = 0, length = 0, left = 0, right = 0;
        const bool measured = hasAcp && SUCCEEDED(current.as(acp)) && SUCCEEDED(acp->GetExtent(&start, &length));
        const bool compared = !measured && SUCCEEDED(current->CompareStart(cookie, anchor, TF_ANCHOR_START, &left))
            && SUCCEEDED(current->CompareEnd(cookie, anchor, TF_ANCHOR_END, &right));
        return ime::matchSelection(measured, expectedAcpStart, expectedAcpLength, start, length, compared, left, right);
    }

    static HRESULT commitDetached(ITfContext* target, TfEditCookie cookie, ITfRange* anchor,
                                  const std::wstring& text, bool hasAcp, LONG acpStart, LONG acpLength,
                                  bool trace) {
        if (!anchor) return insertAtSelection(target, cookie, text);
        if (text.empty()) return S_OK;
        const bool matched = selectionState(target, cookie, anchor, hasAcp, acpStart, acpLength) == ime::SelectionState::Same;
        if (!matched) {
            // Never move a pending commit to a different caret.
            traceEdit(trace, L"detached selection mismatch; cancel stale commit", E_ABORT);
            return E_ABORT;
        }
        // Replace the whole validated selection. Collapsing it before a
        // fallback insertion would append the original file name to the result.
        BOOL empty = FALSE;
        const bool selected = hasAcp ? acpLength > 0 :
            SUCCEEDED(anchor->IsEmpty(cookie, &empty)) && !empty;
        Com<ITfRange> range;
        if (selected || FAILED(anchor->Clone(range.put())) || !range)
            return insertAtSelection(target, cookie, text);
        const HRESULT result = writeAtRange(target, cookie, range.get(), text);
        if (SUCCEEDED(result)) return result;
        traceEdit(trace, L"detached SetText", result);
        if (selectionState(target, cookie, anchor, hasAcp, acpStart, acpLength) != ime::SelectionState::Same)
            return result;
        const HRESULT inserted = insertAtSelection(target, cookie, text);
        traceEdit(trace, L"detached InsertTextAtSelection", inserted);
        return SUCCEEDED(inserted) ? inserted : result;
    }

    static HRESULT editDetached(ITfContext* target, ITfComposition* composition, ITfRange* selection,
                                TfEditCookie cookie, const std::wstring& text, bool finish, bool trace,
                                bool hasAcp, LONG acpStart, LONG acpLength) {
        if (!composition) return finish ? commitDetached(target, cookie, selection, text,
            hasAcp, acpStart, acpLength, trace) : E_ABORT;
        Com<ITfRange> range;
        HRESULT result = composition->GetRange(range.put());
        if (FAILED(result) || !range) return FAILED(result) ? result : E_FAIL;
        if (unchangedPreedit(range.get(), cookie, text, finish)) return S_OK;
        // Do not drag the caret back if the user moved it within the same
        // editor while TSF was waiting for a write lock.
        const bool followCaret = finish || caretAtCompositionEnd(target, cookie, range.get(), false);
        result = range->SetText(cookie, 0, text.data(), static_cast<LONG>(text.size()));
        if (FAILED(result)) return result;
        if (followCaret && SUCCEEDED(range->Collapse(cookie, TF_ANCHOR_END))) {
            TF_SELECTION selected{};
            selected.range = range.get();
            selected.style.ase = TF_AE_NONE;
            target->SetSelection(cookie, 1, &selected);
        }
        if (finish) traceEdit(trace, L"async EndComposition", composition->EndComposition(cookie));
        // If EndComposition fails, the text has already been written.
        return S_OK;
    }

    bool topContext(ITfContext* target) const {
        Com<ITfDocumentMgr> doc;
        Com<ITfContext> top;
        return manager && target && SUCCEEDED(manager->GetFocus(doc.put())) && doc
            && SUCCEEDED(doc->GetTop(top.put())) && sameContext(top.get(), target);
    }

    bool focusedContext(ITfContext* target) const {
        return foreground && topContext(target);
    }

    HRESULT captureDetached(TfEditCookie cookie) {
        detachedSelection = {};
        detachedHasAcp = false;
        detachedAcpStart = detachedAcpLength = 0;
        if (!context) return E_FAIL;
        Com<ITfRange> range;
        const HRESULT hr = readSelection(context.get(), cookie, range);
        traceEdit(tsfTrace, L"capture detached selection", hr);
        if (FAILED(hr)) return hr;
        // GetSelection already transferred a reference. Retain it if this
        // provider implements comparisons but not Clone.
        if (FAILED(range->Clone(detachedSelection.put())) || !detachedSelection)
            detachedSelection = std::move(range);
        Com<ITfRangeACP> acp;
        if (SUCCEEDED(detachedSelection.as(acp))
            && SUCCEEDED(acp->GetExtent(&detachedAcpStart, &detachedAcpLength))) detachedHasAcp = true;
        popupOnly = true;
        position(cookie, detachedSelection.get());
        return S_OK;
    }

    bool beginPreedit() {
        if (!context || blocked(context.get(), tsfTrace)) return false;
        // IMM bridging can expose a transient TSF buffer. A successful
        // StartComposition there need not survive the first preedit write.
        TF_STATUS status{};
        const bool transient = SUCCEEDED(context->GetStatus(&status))
            && (status.dwStaticFlags & TS_SS_TRANSITORY) != 0;
        traceEdit(tsfTrace, L"text store static flags", static_cast<HRESULT>(status.dwStaticFlags));
        // A native child control can manage its own IMM buffer separately
        // from the document. A top-level view may expose the same flag but
        // still render preedit inline, so keep probing those views.
        const HWND focused = GetFocus();
        const bool childEditor = focused && (GetWindowLongPtrW(focused, GWL_STYLE) & WS_CHILD);
        traceEdit(tsfTrace, L"focused child editor", childEditor ? S_OK : S_FALSE);
        if ((transient && childEditor) || sameContext(context.get(), declinedInlineContext.get())) {
            const HRESULT captured = edit(context.get(), TF_ES_READ, [&](TfEditCookie cookie) { return captureDetached(cookie); });
            if (SUCCEEDED(captured)) return true;
            // A transitory control may only permit querying its insertion
            // range inside a write session. Try that path before passing keys through.
            if (!context) return false;
        }
        // Start with an empty composition, not the raw Latin key. A text store
        // may immediately end an inline composition; in that case the draft
        // is still entirely ours and there is no stray Latin text to retract.
        auto target = context;
        startingInline = true;
        endedWhileStarting = false;
        const HRESULT hr = edit(target.get(), TF_ES_READWRITE, [&](TfEditCookie cookie) {
            Com<ITfInsertAtSelection> insert;
            Com<ITfContextComposition> owner;
            Com<ITfRange> range;
            if (FAILED(target.as(insert)) || FAILED(target.as(owner))) return E_FAIL;
            HRESULT result = insert->InsertTextAtSelection(cookie, TF_IAS_QUERYONLY, nullptr, 0, range.put());
            if (FAILED(result) || !range) return E_FAIL;
            BOOL empty = FALSE;
            if (FAILED(range->IsEmpty(cookie, &empty)) || !empty) {
                // Keep selected document text intact until an explicit commit.
                return captureDetached(cookie);
            }
#ifdef KOREAN_ROMAN_PIME_IO
            result = startComposition(target.get(), cookie, range.get());
            traceEdit(tsfTrace, L"PIME StartComposition", result);
            if (FAILED(result) || !composition || endedWhileStarting) {
                composition = nullptr;
                declinedInlineContext = target;
                return captureDetached(cookie);
            }
#else
            Com<ITfComposition> started;
            result = owner->StartComposition(cookie, range.get(), this, started.put());
            traceEdit(tsfTrace, L"StartComposition probe", result);
            if (FAILED(result) || !started || endedWhileStarting) {
                declinedInlineContext = target;
                return captureDetached(cookie);
            }
            composition = std::move(started);
            // libIME2/PIME resets the selection immediately after starting a
            // composition; do the same before attempting any preedit write.
            TF_SELECTION selected{};
            selected.range = range.get();
            selected.style.ase = TF_AE_NONE;
            target->SetSelection(cookie, 1, &selected);
#endif
            if (composition && context) position(cookie, range.get());
            return S_OK;
        });
        startingInline = false;
        if (SUCCEEDED(hr) && (composition || popupOnly)) return true;
        if (!context || !sameContext(context.get(), target.get())) return false;
        const HRESULT captured = edit(target.get(), TF_ES_READ, [&](TfEditCookie cookie) { return captureDetached(cookie); });
        return SUCCEEDED(captured);
    }

    HRESULT updateText(TfEditCookie cookie, const std::wstring& text, bool finish) {
        if (popupOnly) {
            if (!finish) return S_OK;
            return commitDetached(context.get(), cookie, detachedSelection.get(), text,
                detachedHasAcp, detachedAcpStart, detachedAcpLength, tsfTrace);
        }
        Com<ITfRange> range;
        if (composition) {
            HRESULT result = composition->GetRange(range.put());
            if (FAILED(result) || !range) return FAILED(result) ? result : E_FAIL;
            if (unchangedPreedit(range.get(), cookie, text, finish)) {
                position(cookie, range.get());
                return S_OK;
            }
            const auto previousInline = inlineWritten;
            if (!finish) inlineWritten = text;
            finishingInline = finish;
#ifdef KOREAN_ROMAN_PIME_IO
            result = setCompositionString(cookie, range.get(), text.data(), static_cast<LONG>(text.size()), finish);
#else
            result = range->SetText(cookie, finish ? 0 : TF_ST_CORRECTION, text.data(), static_cast<LONG>(text.size()));
#endif
            finishingInline = false;
            if (FAILED(result)) {
                if (composition && !finish) inlineWritten = previousInline;
                return result;
            }
            if (!context) return E_ABORT;
            if (!finish && popupOnly) return S_OK;
        } else {
            if (text.empty()) return S_OK;
            Com<ITfInsertAtSelection> insert;
            HRESULT result = context.as(insert);
            if (FAILED(result)) return result;
            result = insert->InsertTextAtSelection(cookie, TF_IAS_QUERYONLY, nullptr, 0, range.put());
            if (FAILED(result)) return result;
            if (!finish) return E_ABORT; // Preedit must first pass beginPreedit().
            result = range->SetText(cookie, 0, text.data(), static_cast<LONG>(text.size()));
            if (FAILED(result)) return result;
        }
        Com<ITfRange> caret;
        if (SUCCEEDED(range->Clone(caret.put())) && SUCCEEDED(caret->Collapse(cookie, TF_ANCHOR_END))) {
            TF_SELECTION selected{};
            selected.range = caret.get();
            selected.style.ase = TF_AE_NONE;
            context->SetSelection(cookie, 1, &selected);
        }
        if (!finish && context && !popupOnly) position(cookie, range.get());
        if (finish && composition) {
#ifdef KOREAN_ROMAN_PIME_IO
            traceEdit(tsfTrace, L"PIME EndComposition", endComposition(cookie));
#else
            auto active = std::move(composition);
            traceEdit(tsfTrace, L"EndComposition", active->EndComposition(cookie));
#endif
        }
        return S_OK;
    }

    bool replace(const std::wstring& text, bool finish) {
        if (popupOnly && !finish) return true;
        const unsigned revision = ++*preeditEpoch;
        bool ran = false;
        auto result = edit(context.get(), TF_ES_READWRITE, [&](TfEditCookie cookie) {
            ran = true;
            return updateText(cookie, text, finish);
        });
        traceEdit(tsfTrace, finish ? L"sync commit" : L"sync preedit", result);
        if (SUCCEEDED(result)) return true;
        if (!finish) return false; // timer retries on the owning thread; no stale async preedit writes
        auto failure = result == TF_E_SYNCHRONOUS ? ime::CommitFailure::SynchronousLockDenied
            : result == TS_E_NOLOCK ? ime::CommitFailure::NoLock
            : result == E_FAIL ? ime::CommitFailure::Unspecified : ime::CommitFailure::Other;
        const bool retry = finish
            ? (composition || !text.empty()) && ime::retryCommitAsync(failure, ran)
            : ime::retryPreeditAsync(failure, ran, static_cast<bool>(composition));
        if (!retry || !context || blocked(context.get(), tsfTrace)) return false;
        auto target = context;
        auto active = composition;
        auto owner = manager;
        auto session = new (std::nothrow) Edit(target.get(), objects, [target, active, owner, text, finish, trace = tsfTrace,
                selection = detachedSelection, hasAcp = detachedHasAcp,
                acpStart = detachedAcpStart, acpLength = detachedAcpLength,
                focus = focusEpoch, expectedFocus = focusEpoch->load(),
                preedit = preeditEpoch, revision](TfEditCookie cookie) {
            Com<ITfDocumentMgr> focused;
            Com<ITfContext> top;
            if (!ime::editStillCurrent(expectedFocus, focus->load(), revision, preedit->load(), finish)
                || !owner || FAILED(owner->GetFocus(focused.put())) || !focused
                || FAILED(focused->GetTop(top.put())) || !sameContext(top.get(), target.get())
                || blocked(target.get(), trace)) {
                traceEdit(trace, finish ? L"async commit cancelled" : L"stale async preedit cancelled", E_ABORT);
                return E_ABORT;
            }
            HRESULT hr = editDetached(target.get(), active.get(), selection.get(), cookie, text, finish, trace,
                hasAcp, acpStart, acpLength);
            traceEdit(trace, finish ? L"async commit" : L"async preedit", hr);
            return hr;
        });
        if (!session) return false;
        HRESULT accepted = E_FAIL;
        HRESULT requested = target->RequestEditSession(client, session, TF_ES_ASYNC | TF_ES_READWRITE, &accepted);
        session->Release();
        traceEdit(tsfTrace, finish ? L"queue commit" : L"queue preedit", FAILED(requested) ? requested : accepted);
        return SUCCEEDED(requested) && accepted == TF_S_ASYNC;
    }

    void endCandidateElement() {
        ++candidateActionRevision;
        if (!candidateElement) return;
        candidateElement->detach();
        const DWORD id = std::exchange(candidateElementId, TF_INVALID_COOKIE);
        if (uiManager && id != TF_INVALID_COOKIE) uiManager->EndUIElement(id);
        candidateElement = {};
    }

    bool publishCandidateElement() {
        if (!uiManager || !context) return false;
        Com<ITfDocumentMgr> document;
        if (FAILED(context->GetDocumentMgr(document.put()))) return false;
        const UINT_PTR revision = candidateActionRevision;
        auto action = [this, revision](int request) {
            if (window) PostMessageW(window, CandidateActionMessage, revision, request);
        };
        if (!candidateElement) {
            *candidateElement.put() = new (std::nothrow) CandidateElement(std::move(action),
                [this] { if (window) ShowWindow(window, SW_HIDE); });
            if (!candidateElement) return false;
            candidateElement->snapshot(document.get(), options, selection, pageSize, menu);
            BOOL show = TRUE;
            DWORD id = TF_INVALID_COOKIE;
            const HRESULT hr = uiManager->BeginUIElement(candidateElement.get(), &show, &id);
            traceEdit(tsfTrace, L"begin candidate UI element", hr);
            if (FAILED(hr)) { endCandidateElement(); return false; }
            candidateElementId = id;
            traceEdit(tsfTrace, show ? L"TSF requested service candidate UI" : L"host accepted candidate UI", S_OK);
            // Only mark the element hidden when the host claimed ownership.
            // UI-less SearchHost often accepts the element but never paints it;
            // keeping IsShown true lets us still draw our fallback popup.
            if (!show) candidateElement->Show(FALSE);
        } else {
            candidateElement->setAction(std::move(action));
            candidateElement->snapshot(document.get(), options, selection, pageSize, menu);
            traceEdit(tsfTrace, L"update candidate UI element", uiManager->UpdateUIElement(candidateElementId));
        }
        BOOL show = TRUE;
        candidateElement->IsShown(&show);
        return !show;
    }

    void reset() {
        detachedSelection = {};
        detachedHasAcp = false;
        detachedAcpStart = detachedAcpLength = 0;
        inlineWritten.clear();
        ++generation;
        ++*preeditEpoch;
        input.clear();
        rendered.clear();
        options.clear();
        baseOptions.clear();
        tabOptions.clear();
        tabSelection.clear();
        caretAway = false;
        styles.clear();
        suffix.clear();
        context = {};
        composition = decltype(composition){};
        pendingCommit = awaiting = menu = hasAnchor = needsRender = popupOnly = updatingInput = false;
        selection = 0;
        deferredPage = 0;
        deferredDigit = -1;
        deferredMenu = 0;
        openingMenu = false;
        endCandidateElement();
        if (window) {
            KillTimer(window, RefreshTimer);
            ShowWindow(window, SW_HIDE);
        }
    }

    bool finish(const std::wstring& text) {
        if (!replace(text, true)) return false;
        reset();
        return true;
    }

    std::wstring selectedText() const {
        return !updatingInput && selection >= 0 && selection < static_cast<int>(options.size())
            ? options[selection].output : rendered;
    }

    void refresh() {
        popupRetries = 0;
        ++candidateActionRevision;
        if (candidateElement) candidateElement->pauseActions();
        ++*preeditEpoch;
        if (menu) {
            options = std::move(baseOptions);
            selection = baseSelection;
        }
        menu = false;
        deferredMenu = 0;
        openingMenu = false;
        baseOptions.clear();
        tabOptions.clear();
        tabSelection.clear();
        caretAway = false;
        styles.clear();
        fastCandidates = false;
        deferredPage = 0;
        updatingInput = awaiting = true;
        worker.send({++generation, jamo ? 8u : 1u, input, -1, {}});
    }

    void openMenu(unsigned operation) {
        if (menu || jamo || pendingCommit) return;
        if (openingMenu) return;
        if (awaiting) { deferredMenu = operation; return; }
        if (options.empty()) return;
        ++candidateActionRevision;
        if (candidateElement) candidateElement->pauseActions();
        openingMenu = true;
        awaiting = true;
        worker.send({++generation, operation == 6 ? ConjugationGrid : CandidateGrid,
                     input, selection, options[selection].label});
    }

    static std::wstring_view formLabel(const Option& option) {
        const std::wstring_view label(option.label);
        return label.substr(0, label.rfind(L" · "));
    }

    void selectStyle(int index) {
        if (index == styleIndex) return;
        const auto previousForm = options.empty() ? std::wstring_view{} : formLabel(options[selection]);
        if (styleIndex >= 0) {
            tabSelection[styleIndex] = selection;
            options.swap(tabOptions[styleIndex]);
        }
        styleIndex = index;
        options.swap(tabOptions[index]);
        selection = tabSelection[index];
        if (selection >= 0) return;
        auto match = std::find_if(options.begin(), options.end(),
            [&](const Option& option) { return formLabel(option) == previousForm; });
        selection = match == options.end() ? 0 : static_cast<int>(match - options.begin());
    }

    void onReply() {
        auto envelope = worker.take();
        if (!envelope || envelope->first.generation != generation || input.empty()) return;
        bool partial = envelope->first.operation == 4;
        awaiting = partial;
        if (!partial) updatingInput = false;
        if (envelope->first.operation == CandidateGrid || envelope->first.operation == ConjugationGrid)
            openingMenu = false;
        auto& answer = envelope->second;
        if (!answer) {
            if (tsfTrace && !tracedBrokerFailure) {
                tracedBrokerFailure = true;
                traceEdit(true, L"broker produced no matching reply", E_FAIL);
            }
            if (envelope->first.operation == 1 || envelope->first.operation == 8) {
                if (!fastCandidates && candidateGeneration != generation) {
                    options.clear();
                    selection = 0;
                } else if (deferredDigit >= 0 && deferredDigit < static_cast<int>(options.size())) {
                    selection = deferredDigit;
                }
                deferredDigit = -1;
                if (const int direction = std::exchange(deferredPage, 0))
                    selection = panel::movePage(selection, static_cast<int>(options.size()), pageSize, direction);
                showCandidates();
            }
            if (pendingCommit) finish(selectedText() + suffix);
            else if (!options.empty() && deferredMenu) openMenu(std::exchange(deferredMenu, 0));
            return;
        }
        bool menuReply = envelope->first.operation == CandidateGrid
                      || envelope->first.operation == ConjugationGrid;
        if (menuReply && answer->options.empty()) {
            deferredMenu = 0;
            candidateGeneration = generation;
            if (pendingCommit) finish(selectedText() + suffix);
            else showCandidates();
            return;
        }
        const size_t fixedCount = answer->composition == envelope->first.text ? 1 : 2;
        if (partial && answer->options.size() > fixedCount) fastCandidates = true;
        if (partial && answer->options.empty() && !options.empty()) {
            rendered = std::move(answer->composition);
            needsRender = !replace(rendered, false);
            SetTimer(window, RefreshTimer, 150, nullptr);
            return;
        }
        const auto previousLabel = !menuReply && !options.empty() ? options[selection].label : L"";
        ++candidateActionRevision;
        menu = menuReply;
        if (menu) {
            baseOptions = std::move(options);
            options.clear();
            baseSelection = selection;
            styleHelp = std::move(answer->styleHelp);
            actionHelp = std::move(answer->actionHelp);
            originsTab = std::move(answer->originsTab);
            styles.clear();
            tabOptions.clear();
            for (auto& option : answer->options) {
                if (styles.empty() || styles.back() != option.style) {
                    styles.push_back(option.style);
                    tabOptions.emplace_back();
                }
                tabOptions.back().push_back(std::move(option));
            }
            tabSelection.assign(styles.size(), -1);
            styleIndex = -1;
            auto preferred = std::find(styles.begin(), styles.end(), answer->preferredStyle);
            selectStyle(preferred == styles.end() ? 0 : static_cast<int>(preferred - styles.begin()));
        } else {
            options = std::move(answer->options);
            selection = 0;
        }
        if (!previousLabel.empty()) {
            auto previous = std::find_if(options.begin(), options.end(),
                [&](const Option& candidate) { return candidate.label == previousLabel; });
            if (previous != options.end()) selection = static_cast<int>(previous - options.begin());
        }
        if (!partial && deferredDigit >= 0 && deferredDigit < static_cast<int>(options.size()))
            selection = deferredDigit;
        if (!partial) {
            deferredDigit = -1;
            if (const int direction = std::exchange(deferredPage, 0); direction && !menu && !pendingCommit)
                selection = panel::movePage(selection, static_cast<int>(options.size()), pageSize, direction);
        }
        // A successful preview has already installed this exact preedit. A
        // failed lock, detached selection or new generation still needs an edit.
        const bool samePreedit = !partial && !menuReply && candidateGeneration == generation
            && composition && !needsRender && !caretAway && rendered == answer->composition;
        candidateGeneration = generation;
        rendered = std::move(answer->composition);
        if (pendingCommit && !partial) {
            if (!finish(selectedText() + suffix)) SetTimer(window, RefreshTimer, 100, nullptr);
            return;
        }
        if (menuReply) {
            showCandidates();
            return;
        }
        if (!samePreedit) needsRender = !replace(rendered, false);
        // A host that temporarily declines a preedit lock must not also hide
        // the independent candidate UI. Obtain an anchor from the focused view.
        if (!hasAnchor) fallbackAnchor(context.get());
        showCandidates();
        SetTimer(window, RefreshTimer, 150, nullptr);
        if (!partial && !menuReply && deferredMenu) openMenu(std::exchange(deferredMenu, 0));
    }

    static bool caretAtCompositionEnd(ITfContext* context, TfEditCookie cookie, ITfRange* range, bool fallback) {
        TF_SELECTION selection{};
        ULONG count = 0;
        if (FAILED(context->GetSelection(cookie, TF_DEFAULT_SELECTION, 1, &selection, &count)) || !count)
            return fallback;
        Com<ITfRange> selected;
        *selected.put() = selection.range; // GetSelection returns an owned reference.
        LONG start = 0, end = 0;
        if (FAILED(selected->CompareStart(cookie, range, TF_ANCHOR_END, &start))
            || FAILED(selected->CompareEnd(cookie, range, TF_ANCHOR_END, &end))) return fallback;
        return start == 0 && end == 0;
    }

    void tick() {
        if (input.empty() || !foreground) return;
        const RECT oldAnchor = anchor;
        const bool wasAnchored = hasAnchor;
        if (detachedSelection) {
            bool moved = false;
            edit(context.get(), TF_ES_READ, [&](TfEditCookie cookie) {
                moved = selectionState(context.get(), cookie, detachedSelection.get(),
                    detachedHasAcp, detachedAcpStart, detachedAcpLength) == ime::SelectionState::Moved;
                if (!moved) position(cookie, detachedSelection.get());
                return S_OK;
            });
            if (moved) { reset(); return; }
        }
        if (pendingCommit) {
            if (!awaiting) finish(selectedText() + suffix);
            return;
        }
        if (needsRender) needsRender = !replace(rendered, false);
        // Ask TSF for the position again after the editor has laid out the composition.
        const bool wasAway = caretAway;
        unsigned oldFontSize = shortcuts.fontSize;
        if (composition) edit(context.get(), TF_ES_READ, [&](TfEditCookie cookie) {
            Com<ITfRange> range;
            if (SUCCEEDED(composition->GetRange(range.put()))) {
                if (menu) caretAway = !caretAtCompositionEnd(context.get(), cookie, range.get(), !caretAway);
                if (!caretAway) position(cookie, range.get());
            }
            return S_OK;
        });
        if (!hasAnchor) fallbackAnchor(context.get());
        refreshPreferences();
        const bool retryPopup = !caretAway && !messageOnly && !options.empty() && popupRetries < 4
            && !panelOnScreen() && focusedContext(context.get()) && sameProcessOwner();
        if (retryPopup) ++popupRetries;
        if (wasAnchored != hasAnchor || wasAway != caretAway || !EqualRect(&oldAnchor, &anchor)
            || oldFontSize != shortcuts.fontSize || retryPopup)
            showCandidates();
    }

    int pageSize = PageSize;
    bool styleTabs() const { return menu && styles.size() > 1; }
    int firstRow() const { return panel::firstRow(selection, pageSize); }
    int visibleRows() const { return panel::visibleRows(static_cast<int>(options.size()), selection, pageSize); }

    // The menu data was returned as one grid. Switching styles normally
    // requires only a repaint, not another monitor/layout calculation.
    void switchMenuStyle(int next) {
        if (next == styleIndex) return;
        const int oldRows = visibleRows();
        ++candidateActionRevision;
        selectStyle(next);
        if (foreground && hasAnchor && !caretAway && !input.empty() &&
            !options.empty() && IsWindowVisible(window) && oldRows == visibleRows()) {
            InvalidateRect(window, nullptr, FALSE);
            UpdateWindow(window);
        } else {
            showCandidates(true);
        }
    }

    bool ensureCandidateClass() {
        if (candidateClassAtom) return true;
        WNDCLASSEXW definition{sizeof(definition)};
        definition.hInstance = module;
        definition.lpfnWndProc = windowProc;
        definition.lpszClassName = WindowClass;
        definition.hCursor = LoadCursorW(nullptr, IDC_ARROW);
        candidateClassAtom = RegisterClassExW(&definition);
        if (candidateClassAtom) return true;
        return GetLastError() == ERROR_CLASS_ALREADY_EXISTS;
    }

    LPCWSTR candidateClassName() const {
        return candidateClassAtom ? reinterpret_cast<LPCWSTR>(static_cast<ULONG_PTR>(candidateClassAtom))
                                  : WindowClass;
    }

    HWND createBandCandidateWindow(DWORD band) {
        resolveBandApis();
        if (!createWindowInBand || !ensureCandidateClass()) return nullptr;
        const DWORD exStyle = WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_TOPMOST | WS_EX_LAYERED;
        HWND owner = sameProcessOwner();
        HWND created = createWindowInBand(exStyle, candidateClassName(), DisplayName,
            WS_POPUP | WS_BORDER, 0, 0, 1, 1, owner, nullptr, module, this, band);
        if (!created && band != 0) {
            created = createWindowInBand(exStyle, candidateClassName(), DisplayName,
                WS_POPUP | WS_BORDER, 0, 0, 1, 1, owner, nullptr, module, this, 0);
            band = 0;
        }
        if (created) {
            SetLayeredWindowAttributes(created, 0, 255, LWA_ALPHA);
            bandWindow = true;
            windowBand = band;
            if (getWindowBand) getWindowBand(created, &windowBand);
            traceEdit(tsfTrace, L"create band candidate window", S_OK);
        } else {
            traceEdit(tsfTrace, L"create band candidate window", HRESULT_FROM_WIN32(GetLastError()));
        }
        return created;
    }

    void ensureCandidateAnchor() {
        if (hasAnchor) return;
        if (context) fallbackAnchor(context.get());
        if (hasAnchor) return;
        HWND host = sameProcessOwner();
        RECT bounds{};
        if (host && GetWindowRect(host, &bounds) && bounds.right > bounds.left && bounds.bottom > bounds.top) {
            const LONG x = bounds.left + (bounds.right - bounds.left) / 4;
            anchor = {x, bounds.bottom - 2, x, bounds.bottom};
            hasAnchor = true;
            return;
        }
        POINT cursor{};
        if (GetCursorPos(&cursor)) {
            anchor = {cursor.x, cursor.y + 16, cursor.x, cursor.y + 17};
            hasAnchor = true;
        }
    }

    void recreateBandWindowIfNeeded() {
        if (messageOnly || !window) return;
        DWORD band = hostWindowBand();
        if (!uiLess && !immersive && band <= 1) return;
        if (band <= 1) band = 13; // ZBID_IMMERSIVE_SEARCH
        if (bandWindow && (windowBand == band || ((windowBand == 0 || windowBand == 6) && popupRetries != 1))) return;
        const HWND previous = window;
        HWND created = createBandCandidateWindow(band);
        if (!created && band != 6) created = createBandCandidateWindow(6);
        if (!created) return;
        window = created;
        worker.retarget(window);
        if (previous && previous != created) DestroyWindow(previous);
        SetTimer(window, ModeTimer, 300, nullptr);
        if (!input.empty()) SetTimer(window, RefreshTimer, 150, nullptr);
    }

    bool panelOnScreen() const {
        if (!window || messageOnly || !IsWindowVisible(window)) return false;
        RECT bounds{};
        if (!GetWindowRect(window, &bounds)) return false;
        POINT center{bounds.left + (bounds.right - bounds.left) / 2,
                     bounds.top + (bounds.bottom - bounds.top) / 2};
        return WindowFromPoint(center) == window;
    }

    void showCandidates(bool immediate = false) {
        refreshPreferences();
        if (!foreground || caretAway || options.empty() || input.empty()) {
            endCandidateElement();
            if (IsWindowVisible(window)) ShowWindow(window, SW_HIDE);
            return;
        }
        if (uiLess || immersive || messageOnly) {
            if (candidateGeneration != generation) return;
            pageSize = PageSize;
            publishCandidateElement();
            // Message-only windows cannot paint. Visible popups still act as a
            // fallback when SearchHost or immersive hosts skip third-party UI.
            if (messageOnly) {
                if (IsWindowVisible(window)) ShowWindow(window, SW_HIDE);
                return;
            }
        }
        if (uiLess || immersive || popupRetries == 1) recreateBandWindowIfNeeded();
        ensureCandidateAnchor();
        if (!hasAnchor) {
            if (IsWindowVisible(window)) ShowWindow(window, SW_HIDE);
            return;
        }
        UINT dpi = GetDpiForWindow(window);
        const int scale = dpi ? dpi : 96;
        rowHeight = MulDiv(static_cast<int>(shortcuts.fontSize) + 14, scale, 96);
        panelHeader = menu ? MulDiv(styleTabs() ? 65 : 38, scale, 96) : 0;
        MONITORINFO info{sizeof(info)};
        GetMonitorInfoW(MonitorFromRect(&anchor, MONITOR_DEFAULTTONEAREST), &info);
        int width = std::min<int>(MulDiv(styleTabs() ? 550 : 375, scale, 96), info.rcWork.right - info.rcWork.left);
        const int available = static_cast<int>(info.rcWork.bottom - info.rcWork.top - panelHeader);
        pageSize = std::clamp(available / rowHeight, 1, PageSize);
        panelFooter = !menu && panel::pageCount(static_cast<int>(options.size()), pageSize) > 1
            ? MulDiv(24, scale, 96) : 0;
        if (panelFooter) pageSize = std::clamp((available - panelFooter) / rowHeight, 1, PageSize);
        int visible = visibleRows();
        int height = rowHeight * visible + panelHeader + panelFooter;
        if (width <= 0 || height <= 0) return;
        int x = std::clamp(static_cast<int>(anchor.left), static_cast<int>(info.rcWork.left),
                           static_cast<int>(info.rcWork.right - width));
        int y = anchor.bottom + height <= info.rcWork.bottom ? anchor.bottom : anchor.top - height;
        y = std::max(y, static_cast<int>(info.rcWork.top));
        RECT bounds{x, y, x + width, y + height};
        if (!IsWindowVisible(window) || !EqualRect(&bounds, &popupBounds) || !panelOnScreen()) {
            if (!SetWindowPos(window, HWND_TOPMOST, x, y, width, height, SWP_NOACTIVATE | SWP_SHOWWINDOW))
                traceEdit(tsfTrace, L"candidate popup failed", HRESULT_FROM_WIN32(GetLastError()));
            popupBounds = bounds;
        }
        InvalidateRect(window, nullptr, FALSE);
        if (immediate) UpdateWindow(window);
    }

    void redrawSelection(int previous) {
        if (candidateElement || panel::firstRow(previous, pageSize) != firstRow() || !IsWindowVisible(window)) {
            showCandidates(menu);
            return;
        }
        RECT area{};
        GetClientRect(window, &area);
        int first = firstRow();
        for (int index : {previous, selection}) {
            RECT row{0, panelHeader + (index - first) * rowHeight, area.right,
                panelHeader + (index - first + 1) * rowHeight};
            InvalidateRect(window, &row, FALSE);
        }
        // WM_PAINT is low priority and can be delayed by a stream of input
        // messages. Paint the two dirty rows now, only in the open menu.
        if (menu) UpdateWindow(window);
    }

    void releasePaintBuffer() {
        if (paintBitmap) DeleteObject(paintBitmap);
        if (paintBuffer) DeleteDC(paintBuffer);
        paintBitmap = nullptr;
        paintBuffer = nullptr;
        paintWidth = paintHeight = 0;
    }

    bool ensurePaintBuffer(HDC destination, int width, int height) {
        if (width <= 0 || height <= 0) return false;
        if (paintBuffer && paintBitmap && paintWidth == width && paintHeight == height)
            return true;
        releasePaintBuffer();
        paintBuffer = CreateCompatibleDC(destination);
        paintBitmap = paintBuffer ? CreateCompatibleBitmap(destination, width, height) : nullptr;
        if (!paintBitmap) { releasePaintBuffer(); return false; }
        paintWidth = width;
        paintHeight = height;
        return true;
    }

    void paint() {
        PAINTSTRUCT paint{};
        HDC destination = BeginPaint(window, &paint);
        RECT area{};
        GetClientRect(window, &area);
        if (IsRectEmpty(&paint.rcPaint)) { EndPaint(window, &paint); return; }
        const bool buffered = ensurePaintBuffer(destination, area.right, area.bottom);
        HGDIOBJ previousFrame = buffered ? SelectObject(paintBuffer, paintBitmap) : nullptr;
        const bool useBuffer = previousFrame && previousFrame != HGDI_ERROR;
        HDC canvas = useBuffer ? paintBuffer : destination;
        // Only the dirty part needs to be cleared/drawn. Keep the compatible
        // bitmap for the lifetime of this size, avoiding GDI allocation churn.
        FillRect(canvas, &paint.rcPaint, GetSysColorBrush(COLOR_WINDOW));
        HGDIOBJ oldFont = SelectObject(canvas, GetStockObject(DEFAULT_GUI_FONT));
        SetBkMode(canvas, TRANSPARENT);
        UINT dpi = GetDpiForWindow(window);
        int scale = dpi ? dpi : 96;
        int fontSize = MulDiv(shortcuts.fontSize, scale, 96);
        if (!candidateFont || fontSize != paintedFontSize) {
            if (candidateFont) DeleteObject(candidateFont);
            candidateFont = CreateFontW(-fontSize, 0, 0, 0, FW_SEMIBOLD, FALSE, FALSE, FALSE,
                DEFAULT_CHARSET, OUT_DEFAULT_PRECIS, CLIP_DEFAULT_PRECIS, CLEARTYPE_QUALITY,
                DEFAULT_PITCH, L"Malgun Gothic");
            paintedFontSize = fontSize;
        }
        if (menu && paint.rcPaint.top < panelHeader) {
            const int headingHeight = styleTabs() ? MulDiv(38, scale, 96) : panelHeader;
            const int pad = MulDiv(10, scale, 96);
            RECT headingArea{0, 0, area.right, headingHeight};
            FillRect(canvas, &headingArea, GetSysColorBrush(COLOR_BTNFACE));
            RECT heading{pad, MulDiv(4, scale, 96), area.right - pad, headingHeight};
            SetTextColor(canvas, GetSysColor(COLOR_BTNTEXT));
            DrawTextW(canvas, styleTabs() ? styleHelp.c_str() : actionHelp.c_str(),
                      -1, &heading, DT_WORDBREAK | DT_END_ELLIPSIS | DT_NOPREFIX);
            if (styleTabs()) {
                const int count = static_cast<int>(styles.size());
                for (int i = 0; i < count; ++i) {
                    RECT tab{area.right * i / count, headingHeight, area.right * (i + 1) / count, panelHeader};
                    bool selected = i == styleIndex;
                    FillRect(canvas, &tab, GetSysColorBrush(selected ? COLOR_HIGHLIGHT : COLOR_BTNFACE));
                    SetTextColor(canvas, GetSysColor(selected ? COLOR_HIGHLIGHTTEXT : COLOR_BTNTEXT));
                    DrawTextW(canvas, styles[i].empty() ? originsTab.c_str() : styles[i].c_str(), -1, &tab,
                              DT_SINGLELINE | DT_CENTER | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX);
                }
            }
        }
        int first = firstRow();
        int count = std::min(pageSize, static_cast<int>(options.size()) - first);
        for (int i = 0; i < count; ++i) {
            RECT row{0, panelHeader + i * rowHeight, area.right, panelHeader + (i + 1) * rowHeight};
            if (row.bottom <= paint.rcPaint.top || row.top >= paint.rcPaint.bottom) continue;
            bool active = first + i == selection;
            FillRect(canvas, &row, GetSysColorBrush(active ? COLOR_HIGHLIGHT : COLOR_WINDOW));
            SetTextColor(canvas, GetSysColor(active ? COLOR_HIGHLIGHTTEXT : COLOR_WINDOWTEXT));
            row.left += MulDiv(8, scale, 96);
            row.right -= MulDiv(7, scale, 96);
            constexpr UINT style = DT_SINGLELINE | DT_VCENTER | DT_END_ELLIPSIS | DT_NOPREFIX;
            const auto& option = options[first + i];
            const auto& label = option.label;
            auto separator = menu && !option.style.empty() ? label.rfind(L" · ") : label.find(L" · ");
            auto meta = separator == std::wstring::npos ? std::wstring{} :
                menu ? label.substr(0, separator) : label.substr(separator + 3);
            auto text = separator == std::wstring::npos ? label :
                menu ? label.substr(separator + 3) : label.substr(0, separator);
            auto number = std::to_wstring(i + 1);
            RECT badge = row;
            badge.right = badge.left + MulDiv(21, scale, 96);
            DrawTextW(canvas, number.c_str(), -1, &badge, style);
            row.left = badge.right;
            if (!meta.empty()) {
                RECT detail = row;
                detail.left = row.left + (row.right - row.left) * (menu ? 55 : 67) / 100;
                DrawTextW(canvas, meta.c_str(), -1, &detail, style);
                row.right = detail.left - MulDiv(8, scale, 96);
            }
            HGDIOBJ normal = candidateFont ? SelectObject(canvas, candidateFont) : nullptr;
            DrawTextW(canvas, text.c_str(), -1, &row, style);
            if (normal) SelectObject(canvas, normal);
        }
        if (panelFooter && paint.rcPaint.bottom > area.bottom - panelFooter) {
            RECT footer{0, area.bottom - panelFooter, area.right, area.bottom};
            FillRect(canvas, &footer, GetSysColorBrush(COLOR_BTNFACE));
            SetTextColor(canvas, GetSysColor(COLOR_BTNTEXT));
            const auto number = std::to_wstring(firstRow() / pageSize + 1)
                + L" / " + std::to_wstring(panel::pageCount(static_cast<int>(options.size()), pageSize))
                + L"   ·   " + std::to_wstring(options.size());
            DrawTextW(canvas, number.c_str(), -1, &footer, DT_SINGLELINE | DT_VCENTER | DT_CENTER | DT_NOPREFIX);
        }
        SelectObject(canvas, oldFont);
        if (useBuffer) {
            const RECT& dirty = paint.rcPaint;
            BitBlt(destination, dirty.left, dirty.top, dirty.right - dirty.left, dirty.bottom - dirty.top,
                   paintBuffer, dirty.left, dirty.top, SRCCOPY);
            SelectObject(paintBuffer, previousFrame);
        }
        EndPaint(window, &paint);
    }

    void chooseMouse(int x, int y, bool right) {
        if (awaiting || y >= panelHeader + visibleRows() * rowHeight) return;
        if (y < panelHeader) {
            RECT area{};
            UINT dpi = GetDpiForWindow(window);
            const int headerHeight = MulDiv(38, dpi ? dpi : 96, 96);
            if (!right && styleTabs() && y >= headerHeight && GetClientRect(window, &area)
                && x >= 0 && x < area.right) {
                switchMenuStyle(x * static_cast<int>(styles.size()) / area.right);
            }
            return;
        }
        int row = firstRow() + (y - panelHeader) / rowHeight;
        if (row >= static_cast<int>(options.size())) return;
        selection = row;
        if (right) openMenu(2); else finish(selectedText());
    }

    static LRESULT CALLBACK windowProc(HWND hwnd, UINT message, WPARAM wparam, LPARAM lparam) {
        auto* service = reinterpret_cast<TextService*>(GetWindowLongPtrW(hwnd, GWLP_USERDATA));
        if (message == WM_NCCREATE) {
            service = static_cast<TextService*>(reinterpret_cast<CREATESTRUCTW*>(lparam)->lpCreateParams);
            SetWindowLongPtrW(hwnd, GWLP_USERDATA, reinterpret_cast<LONG_PTR>(service));
        }
        if (!service) return DefWindowProcW(hwnd, message, wparam, lparam);
        try {
            switch (message) {
            case WM_ERASEBKGND: return 1; // WM_PAINT draws the background and rows together.
            case WM_MOUSEACTIVATE: return MA_NOACTIVATE;
            case WM_PAINT: service->paint(); return 0;
            // Re-layout after moving to another monitor, avoiding recursive
            // SetWindowPos calls inside the DPI notification.
            case WM_DPICHANGED: PostMessageW(hwnd, PanelDpiMessage, 0, 0); return 0;
            case PanelDpiMessage: service->showCandidates(); return 0;
            case WM_LBUTTONUP: service->chooseMouse(GET_X_LPARAM(lparam), GET_Y_LPARAM(lparam), false); return 0;
            case WM_RBUTTONUP: service->chooseMouse(GET_X_LPARAM(lparam), GET_Y_LPARAM(lparam), true); return 0;
#ifdef KOREAN_ROMAN_PIME_IO
            case SelectionOutsideMessage:
                if (service->generation == wparam && service->composition && service->context &&
                    service->focusedContext(service->context.get())) {
                    service->edit(service->context.get(), TF_ES_READWRITE, [&](TfEditCookie cookie) {
                        Com<ITfRange> range;
                        if (service->composition && SUCCEEDED(service->composition->GetRange(range.put()))
                            && range && !caretAtCompositionEnd(service->context.get(), cookie, range.get(), true)) {
                            // End the draft without moving the user's new selection.
                            if (SUCCEEDED(service->endComposition(cookie))) service->reset();
                        }
                        return S_OK;
                    });
                }
                return 0;
#endif
            case WM_TIMER:
                if (wparam == ModeTimer) service->syncMode();
                else if (wparam == RefreshTimer) service->tick();
                return 0;
            case CandidateActionMessage:
                if (wparam == service->candidateActionRevision && service->foreground && service->candidateElement
                    && !service->input.empty() && !service->updatingInput) {
                    const int action = static_cast<int>(lparam);
                    if (action == -1) service->finish(service->selectedText());
                    else if (action == -2) service->finish(L"");
                    else if (action == -3) service->finish(service->rendered);
                    else if (action == -4 || action == -5)
                        service->process(service->context.get(), action == -4 ? VK_UP : VK_DOWN, 0);
                    else if (action >= 0 && action < static_cast<int>(service->options.size()))
                        service->redrawSelection(std::exchange(service->selection, action));
                }
                return 0;
            case ResponseMessage: service->onReply(); return 0;
            default: return DefWindowProcW(hwnd, message, wparam, lparam);
            }
        } catch (...) { return 0; }
    }

    bool shiftDown() const { return shiftHeld || GetKeyState(VK_SHIFT) < 0; }

    std::wstring character(WPARAM key, LPARAM lparam) const {
        if (key == VK_ADD || key == VK_SUBTRACT)
            return std::wstring(1, key == VK_ADD ? L'+' : L'-');
        if (key >= 'A' && key <= 'Z') {
            bool uppercase = shiftDown();
            return std::wstring(1, static_cast<wchar_t>(uppercase ? key : key + (L'a' - L'A')));
        }
        wchar_t text[8]{};
        HKL layout = GetKeyboardLayout(0);
#ifdef KOREAN_ROMAN_PIME_IO
        Ime::KeyEvent event(WM_KEYDOWN, key, lparam, shiftDown());
        text[0] = static_cast<wchar_t>(event.charCode());
        const int length = event.translationLength();
#else
        BYTE keyboard[256]{};
        const bool haveState = GetKeyboardState(keyboard);
        if (shiftDown()) keyboard[VK_SHIFT] |= 0x80;
        const int length = haveState
            ? ToUnicodeEx(static_cast<UINT>(key), (lparam >> 16) & 0xff, keyboard, text, 8, 4, layout) : 0;
#endif
        // Some text stores deliver the base OEM key even with Shift held.
        // Only apply the fallback when the active layout confirms Shift+key means +.
        if (shiftDown() && key == VK_OEM_PLUS && (length == 0 || (length == 1 && text[0] == L'='))) {
            const SHORT plus = VkKeyScanExW(L'+', layout);
            if (plus != -1 && LOBYTE(plus) == key && HIBYTE(plus) == 1) return L"+";
        }
        if (length == 1 && text[0] >= L' ') return std::wstring(text, 1);
        // Preserve dead keys/other layouts. Only recover an unshifted hyphen
        // when Windows independently confirms this layout maps OEM_MINUS to '-'.
        if (length == 0 && key == VK_OEM_MINUS && !shiftDown()
            && MapVirtualKeyExW(VK_OEM_MINUS, MAPVK_VK_TO_CHAR, layout) == L'-') return L"-";
        return {};
    }

    static bool commandModified() {
        return (GetKeyState(VK_CONTROL) | GetKeyState(VK_MENU) | GetKeyState(VK_LWIN) | GetKeyState(VK_RWIN)) < 0;
    }

    static bool shiftKey(WPARAM key) {
        return key == VK_SHIFT || key == VK_LSHIFT || key == VK_RSHIFT;
    }

    static bool modifierKey(WPARAM key) {
        return key == VK_SHIFT || key == VK_CONTROL || key == VK_MENU || key == VK_LWIN || key == VK_RWIN
            || (key >= VK_LSHIFT && key <= VK_RMENU);
    }

    void refreshPreferences() {
        auto now = GetTickCount64();
        if (now < nextShortcutRead) return;
        shortcuts = ReadShortcuts();
        separationKeys = ReadSeparationKeys();
        candidatePagingKeys = ReadPagingKeys();
        // Do not allow a configured paging key to enter the Roman buffer.
        // This also fixes retained hyphen separators on in-place upgrades.
        for (wchar_t symbol : std::wstring(L"-_=+")) {
            const auto physical = (symbol == L'-' || symbol == L'_')
                ? panel::PagingKey::MainMinus : panel::PagingKey::MainPlus;
            if (panel::pagingBinding(physical, symbol, candidatePagingKeys.previous, candidatePagingKeys.next))
                separationKeys.erase(std::remove(separationKeys.begin(), separationKeys.end(), symbol), separationKeys.end());
        }
        for (unsigned binding : {candidatePagingKeys.previous, candidatePagingKeys.next}) {
            if (binding < 0x10000) {
                const auto symbol = static_cast<wchar_t>(binding);
                separationKeys.erase(std::remove(separationKeys.begin(), separationKeys.end(), symbol), separationKeys.end());
            }
        }
        tsfTrace = TsfTraceEnabled() || IsDebuggerPresent();
        nextShortcutRead = now + 750;
    }

    unsigned shortcut(WPARAM key) {
        if (modifierKey(key) || key > 255 || GetKeyState(VK_LWIN) < 0 || GetKeyState(VK_RWIN) < 0
            || GetKeyState(VK_RMENU) < 0) return 0;
        refreshPreferences();
        auto chord = static_cast<unsigned>(key);
        if (GetKeyState(VK_CONTROL) < 0) chord |= ModifierCtrl;
        if (GetKeyState(VK_MENU) < 0) chord |= ModifierAlt;
        if (shiftDown()) chord |= ModifierShift;
        if (chord == shortcuts.settings) return 7;
        if (input.empty()) return 0;
        if (!jamo && chord == shortcuts.action) return 2;
        return 0;
    }

    int pagingDirection(WPARAM key, LPARAM lparam) const {
        if (english || !foreground || caretAway || input.empty() || menu || openingMenu || deferredMenu)
            return 0;
        if (key == VK_PRIOR || key == VK_NEXT) {
            if (shiftDown()) return 0;
            return panel::pagingBinding(panel::PagingKey::Other,
                key == VK_PRIOR ? PageUpBinding : PageDownBinding, candidatePagingKeys.previous, candidatePagingKeys.next);
        }
        if (key >= 'A' && key <= 'Z') return 0;
        const auto flags = static_cast<unsigned long>(lparam);
        const auto physical = panel::physicalPagingKey(static_cast<unsigned>(key), (flags >> 16) & 0xff,
            (flags & (1UL << 24)) != 0);
        // Decode text only for custom mappings/separators. A missing character
        // must not prevent the standard top-row keys from paging.
        const auto text = character(key, lparam);
        const wchar_t typed = text.size() == 1 ? text.front() : L'\0';
        // An active paging binding takes precedence over legacy separator
        // settings (e.g. a retained hyphen from an older installation).
        return panel::pagingBinding(physical, typed, candidatePagingKeys.previous, candidatePagingKeys.next);
    }

    bool wants(ITfContext* target, WPARAM key, LPARAM lparam) {
        if (shiftKey(key)) return true;
        refreshPreferences();
        if (sameContext(target, context.get()) && !commandModified() && !caretAway
            && (menu || openingMenu || deferredMenu)
            && (key == VK_LEFT || key == VK_RIGHT || key == VK_UP || key == VK_DOWN)) return true;
        if (blocked(target, tsfTrace) || (caretAway && sameContext(target, context.get()))) return false;
        if (shortcut(key) == 7) return true;
        if (english) return false;
        if (shortcut(key)) return true;
        if (key == VK_CAPITAL && !commandModified() && GetKeyState(VK_SHIFT) >= 0) return true;
        if (commandModified() || modifierKey(key)) return false;
        if (sameContext(target, context.get()) && pagingDirection(key, lparam)) return true;
        if (key >= 'A' && key <= 'Z') return !character(key, lparam).empty();
        if (input.empty()) return false;
        if (key == VK_LEFT || key == VK_RIGHT) return false;
        if (key == VK_DELETE || key == VK_HOME || key == VK_END)
            return false;
        return key == VK_ESCAPE || key == VK_BACK || key == VK_UP || key == VK_DOWN
            || key == VK_SPACE || key == VK_RETURN || !character(key, lparam).empty();
    }

    bool process(ITfContext* target, WPARAM key, LPARAM lparam) {
        // Fast focus changes within one document manager may omit a
        // foreground notification. Require both TSF and Win32 focus.
        if (!foreground && sameProcessOwner() && topContext(target)) {
            foreground = true;
            publishConversionMode();
        }
        if (shiftKey(key)) {
            if ((lparam & (1L << 30)) == 0) {
                shiftTap = !shiftHeld && !commandModified();
                shiftHeld = true;
            }
            return false; // Let the application observe the modifier down.
        }
        unsigned action = shortcut(key);
        if (action == 7) {
            if ((lparam & (1L << 30)) == 0) StartSettings(module);
            return true;
        }
        if (context && !sameContext(target, context.get())) {
            // This key belongs to the new editor even if the old one refuses
            // to complete its inline composition. Never write popup text off-focus.
            if (popupOnly || !finish(rendered)) reset();
            ++*focusEpoch;
        }
        if (key == VK_CAPITAL && !action) {
            if ((lparam & (1L << 30)) == 0 && (input.empty() || finish(selectedText()))) {
                jamo = !jamo;
                writeMode();
            }
            return true;
        }
        if (input.empty() && (key == VK_RETURN || key == VK_ESCAPE || key == VK_BACK || key == VK_SPACE
                || key == VK_LEFT || key == VK_RIGHT || key == VK_UP || key == VK_DOWN)) return false;
        if (key == VK_ESCAPE) {
            if (menu) {
                options = std::move(baseOptions);
                selection = baseSelection;
                menu = false;
                caretAway = false;
                showCandidates();
                return true;
            }
            return finish(L"");
        }
        if (action) { openMenu(action); return true; }
        if (const int direction = pagingDirection(key, lparam)) {
            if (awaiting || updatingInput) {
                if (!pendingCommit) deferredPage = direction;
                return true;
            }
            const int next = panel::movePage(selection, static_cast<int>(options.size()), pageSize, direction);
            if (next != selection) redrawSelection(std::exchange(selection, next));
            return true;
        }
        if (key == VK_LEFT || key == VK_RIGHT) {
            if (styleTabs()) {
                int next = std::clamp(styleIndex + (key == VK_RIGHT ? 1 : -1), 0, static_cast<int>(styles.size()) - 1);
                switchMenuStyle(next);
            }
            return true;
        }
        if (key == VK_UP || key == VK_DOWN) {
            if (!updatingInput && !options.empty() && !openingMenu && !deferredMenu) {
                int count = static_cast<int>(options.size());
                int next = panel::moveSelection(selection, count, key == VK_DOWN ? 1 : -1, menu);
                if (next != selection) redrawSelection(std::exchange(selection, next));
            }
            return true;
        }
        if (key == VK_SPACE) {
            if (menu) return true;
            if (awaiting) { pendingCommit = true; suffix = L" "; return true; }
            return finish(selectedText() + L" ");
        }
        if (key == VK_RETURN) {
            if (awaiting && !menu) { pendingCommit = true; suffix.clear(); return true; }
            // A failed explicit commit must not pass Enter to the host: it
            // may be a submit/send key. Keep the composition available to retry.
            finish(selectedText());
            return true;
        }
        auto text = character(key, lparam);
        if (text.size() == 1 && text[0] >= L'1' && text[0] <= L'9') {
            int index = (updatingInput ? 0 : firstRow()) + text[0] - L'1';
            if (updatingInput) { deferredDigit = index; pendingCommit = true; return true; }
            if (index < static_cast<int>(options.size())) {
                // A failed selection must never leak a digit to the document.
                finish(options[index].output);
                return true;
            }
            if (awaiting) { deferredDigit = index; pendingCommit = true; return true; }
        }
        if (pendingCommit) {
            if (!finish(rendered + suffix)) return false;
        }
        bool letter = key >= 'A' && key <= 'Z';
        bool boundary = !input.empty() && text.size() == 1
            && separationKeys.find(text[0]) != std::wstring::npos;
        if (key == VK_BACK || letter || boundary) {
            if (!context) context = Com<ITfContext>(target);
            auto next = input;
            if (key == VK_BACK) {
                if (!next.empty()) next.pop_back();
                if (next.empty()) return finish(L"");
            } else if (next.size() < 160) next += text;
            else return true;
            input = next;
            rendered = next;
            if (!composition && !popupOnly && !beginPreedit()) {
                reset();
                return false;
            }
            refresh();
            return true;
        }
        if (!input.empty() && !text.empty()) {
            if (awaiting && !menu) { pendingCommit = true; suffix = text; return true; }
            return finish(selectedText() + text);
        }
        return false;
    }

public:
    TextService()
#ifdef KOREAN_ROMAN_PIME_IO
        : Ime::TextService(ServiceId)
#endif
    { ++objects; }
    ~TextService() {
        worker.stop();
        if (window) DestroyWindow(window);
        if (candidateFont) DeleteObject(candidateFont);
        releasePaintBuffer();
        --objects;
    }

    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** result) override {
        if (!result) return E_POINTER;
        *result = nullptr;
        if (iid == IID_IUnknown || iid == __uuidof(ITfTextInputProcessor)
            || iid == __uuidof(ITfTextInputProcessorEx))
            *result = static_cast<ITfTextInputProcessorEx*>(this);
        else if (iid == __uuidof(ITfKeyEventSink)) *result = static_cast<ITfKeyEventSink*>(this);
        else if (iid == __uuidof(ITfThreadMgrEventSink)) *result = static_cast<ITfThreadMgrEventSink*>(this);
        else if (iid == __uuidof(ITfCompositionSink)) *result = static_cast<ITfCompositionSink*>(this);
#ifdef KOREAN_ROMAN_PIME_IO
        else if (iid == __uuidof(ITfTextEditSink)) *result = static_cast<ITfTextEditSink*>(this);
        else if (iid == __uuidof(ITfCompartmentEventSink)) *result = static_cast<ITfCompartmentEventSink*>(this);
        else if (iid == __uuidof(ITfActiveLanguageProfileNotifySink)) *result = static_cast<ITfActiveLanguageProfileNotifySink*>(this);
#endif
        else if (iid == __uuidof(ITfFunctionProvider)) *result = static_cast<ITfFunctionProvider*>(this);
        else if (iid == __uuidof(ITfFnConfigure))
            *result = static_cast<ITfFnConfigure*>(this);
        else if (iid == __uuidof(ITfFunction) || iid == __uuidof(ITfFnSearchCandidateProvider))
            *result = static_cast<ITfFnSearchCandidateProvider*>(this);
        else return E_NOINTERFACE;
        AddRef();
        return S_OK;
    }

    ULONG STDMETHODCALLTYPE AddRef() override { return ++references; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG remaining = --references;
        if (!remaining) delete this;
        return remaining;
    }

    HRESULT STDMETHODCALLTYPE GetType(GUID* out) override {
        if (!out) return E_POINTER;
        *out = ServiceId;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetDescription(BSTR* out) override { return GetDisplayName(out); }
    HRESULT STDMETHODCALLTYPE GetDisplayName(BSTR* out) override {
        if (!out) return E_POINTER;
        *out = SysAllocString(DisplayName);
        return *out ? S_OK : E_OUTOFMEMORY;
    }
    HRESULT STDMETHODCALLTYPE GetFunction(REFGUID function, REFIID iid, IUnknown** out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        if (function != GUID_NULL) return E_NOINTERFACE;
        if (iid != __uuidof(ITfFnSearchCandidateProvider) && iid != __uuidof(ITfFnConfigure))
            return E_NOINTERFACE;
        return QueryInterface(iid, reinterpret_cast<void**>(out));
    }
    HRESULT STDMETHODCALLTYPE Show(HWND, LANGID, REFGUID) override {
        try { StartSettings(module); } catch (...) { return E_FAIL; }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE GetSearchCandidates(BSTR query, BSTR, ITfCandidateList** out) override {
        if (!out) return E_POINTER;
        *out = nullptr;
        try {
            auto results = std::make_shared<std::vector<std::wstring>>();
            const std::wstring_view requested(query ? query : L"", SysStringLen(query));
            if (!input.empty() && !menu && candidateGeneration == generation &&
                (requested == input || requested == rendered)) {
                for (const auto& option : options)
                    if (!option.output.empty() && std::find(results->begin(), results->end(), option.output) == results->end())
                        results->push_back(option.output);
            }
            traceEdit(tsfTrace, L"search host requested matching candidates", results->empty() ? S_FALSE : S_OK);
            if (results->empty()) return S_FALSE;
            *out = new SearchCandidateList(std::move(results));
            return S_OK;
        } catch (const std::bad_alloc&) { return E_OUTOFMEMORY; }
    }
    HRESULT STDMETHODCALLTYPE SetResult(BSTR, BSTR, BSTR) override { return S_OK; }

#ifdef KOREAN_ROMAN_PIME_IO
    HRESULT onActivate(ITfThreadMgr* owner, TfClientId id, DWORD flags) override {
        try {
            manager = Com<ITfThreadMgr>(owner);
            client = id;
            foreground = true;
            refreshPreferences();
            uiLess = (flags & TF_TMF_UIELEMENTENABLEDONLY) != 0;
            immersive = (flags & TF_TMF_IMMERSIVEMODE) != 0;
            traceEdit(tsfTrace, L"PIME TextService activation", static_cast<HRESULT>(flags));
#else
    HRESULT STDMETHODCALLTYPE Activate(ITfThreadMgr* owner, TfClientId id) override {
        try {
            manager = Com<ITfThreadMgr>(owner);
            client = id;
            refreshPreferences();
            Com<ITfThreadMgrEx> extended;
            DWORD flags = 0;
            if (SUCCEEDED(manager.as(extended)) && SUCCEEDED(extended->GetActiveFlags(&flags))) {
                uiLess = (flags & TF_TMF_UIELEMENTENABLEDONLY) != 0;
                immersive = (flags & TF_TMF_IMMERSIVEMODE) != 0;
                traceEdit(tsfTrace, L"thread activation flags", static_cast<HRESULT>(flags));
            }
#endif
            manager.as(uiManager);
            if (!ensureCandidateClass()) {
                const HRESULT hr = HRESULT_FROM_WIN32(GetLastError());
                Deactivate();
                return FAILED(hr) ? hr : E_FAIL;
            }
            // SearchHost / immersive hosts place chrome above normal popups.
            // Prefer a matching z-band window so our fallback candidate UI can show.
            if (uiLess || immersive) {
                DWORD band = hostWindowBand();
                if (band <= 1) band = 13; // ZBID_IMMERSIVE_SEARCH
                window = createBandCandidateWindow(band);
                if (!window) window = createBandCandidateWindow(6); // ZBID_IMMERSIVE_MOGO
            }
            if (!window)
                window = CreateWindowExW(WS_EX_TOOLWINDOW | WS_EX_NOACTIVATE | WS_EX_TOPMOST, WindowClass,
                                         DisplayName, WS_POPUP | WS_BORDER, 0, 0, 1, 1,
                                         nullptr, nullptr, module, this);
            if (!window && uiManager) {
                // Keep async broker replies and timers independent from the popup.
                window = CreateWindowExW(0, WindowClass, DisplayName, 0,
                                         0, 0, 0, 0, HWND_MESSAGE, nullptr, module, this);
                messageOnly = window != nullptr;
            }
            if (!window) {
                const HRESULT hr = HRESULT_FROM_WIN32(GetLastError());
                traceEdit(tsfTrace, L"create service window", hr);
                Deactivate();
                return FAILED(hr) ? hr : E_FAIL;
            }
#ifndef KOREAN_ROMAN_PIME_IO
            Com<ITfKeystrokeMgr> keys;
            Com<ITfSource> events;
            HRESULT result = manager.as(keys);
            if (SUCCEEDED(result)) result = manager.as(events);
            if (SUCCEEDED(result)) result = keys->AdviseKeyEventSink(client, this, TRUE);
            if (SUCCEEDED(result)) result = events->AdviseSink(__uuidof(ITfThreadMgrEventSink),
                    static_cast<ITfThreadMgrEventSink*>(this), &threadSink);
            traceEdit(tsfTrace, L"activate and subscribe to TSF", result);
            if (FAILED(result)) { Deactivate(); return result; }
#endif
            if (SUCCEEDED(manager.as(functionSource)) &&
                FAILED(functionSource->AdviseSingleSink(client, __uuidof(ITfFunctionProvider),
                    static_cast<ITfFunctionProvider*>(this)))) functionSource = {};
            installModeItem();
            worker.start(window);
            worker.send({0, 1, {}, -1, {}});
            return S_OK;
        } catch (...) { Deactivate(); return E_FAIL; }
    }

#ifdef KOREAN_ROMAN_PIME_IO
    void onDeactivate() override {
#else
    HRESULT STDMETHODCALLTYPE ActivateEx(ITfThreadMgr* owner, TfClientId id, DWORD flags) override {
        uiLess = (flags & TF_TMF_UIELEMENTENABLEDONLY) != 0;
        immersive = (flags & TF_TMF_IMMERSIVEMODE) != 0;
        traceEdit(tsfTrace, L"ActivateEx flags", static_cast<HRESULT>(flags));
        return Activate(owner, id);
    }

    HRESULT STDMETHODCALLTYPE Deactivate() override {
#endif
        try { if (context) finish(rendered); } catch (...) { }
        ++*focusEpoch;
        reset();
        worker.stop();
        if (modeItem) {
            if (modeRegistered) languageBar->RemoveItem(modeItem.get());
            modeItem->detach();
            modeItem = {};
        }
        modeRegistered = false;
        languageBar = {};
        sharedMode = {};
        uiManager = {};
        if (functionSource) {
            functionSource->UnadviseSingleSink(client, __uuidof(ITfFunctionProvider));
            functionSource = {};
        }
        uiLess = immersive = messageOnly = bandWindow = false;
        declinedInlineContext = {};
        windowBand = 0;
        if (window) { DestroyWindow(window); window = nullptr; }
        releasePaintBuffer();
#ifndef KOREAN_ROMAN_PIME_IO
        Com<ITfKeystrokeMgr> keys;
        if (SUCCEEDED(manager.as(keys))) keys->UnadviseKeyEventSink(client);
        Com<ITfSource> events;
        if (threadSink != TF_INVALID_COOKIE && SUCCEEDED(manager.as(events))) events->UnadviseSink(threadSink);
        threadSink = TF_INVALID_COOKIE;
#endif
        manager = {};
#ifdef KOREAN_ROMAN_PIME_IO
        client = 0;
    }
    bool filterKeyDown(ITfContext* target, const Ime::KeyEvent& event) override {
        if (!shiftKey(event.keyCode())) shiftTap = false;
        if (manager && input.empty() && !shiftHeld) syncMode();
        return wants(target, event.keyCode(), event.lParam());
    }
    bool onKeyDown(ITfContext* target, const Ime::KeyEvent& event) override {
        if (tsfTrace && !tracedKeyDown && !modifierKey(event.keyCode())) {
            tracedKeyDown = true;
            traceEdit(true, L"PIME key dispatch", keySession_ ? S_OK : S_FALSE);
        }
        return process(target, event.keyCode(), event.lParam());
    }
    void onUnhandledKey(const Ime::KeyEvent& event) override {
        const WPARAM key = event.keyCode();
        if (!input.empty() && !modifierKey(key) && !caretAway
            && !(menu && (key == VK_LEFT || key == VK_RIGHT || key == VK_UP || key == VK_DOWN))
            && (commandModified() || key == VK_LEFT || key == VK_RIGHT
                || key == VK_HOME || key == VK_END || key == VK_DELETE)) finish(rendered);
    }
    bool filterKeyUp(const Ime::KeyEvent& event) override {
        return shiftKey(event.keyCode()) && shiftHeld;
    }
    bool onKeyUp(const Ime::KeyEvent&) override {
        const bool toggle = shiftTap && !commandModified();
        shiftHeld = shiftTap = false;
        if (toggle) toggleEnglish();
        return false;
    }
    void onKeyboardStatusChanged() override {
        if (modeItem) modeItem->notify();
    }
    void onSelectionOutside(ITfContext* target) override {
        // OnEndEdit is read-only. Recheck focus and caret after the lock is released.
        if (window && context && sameContext(context.get(), target))
            PostMessageW(window, SelectionOutsideMessage, generation, 0);
    }
    void onSetFocus(bool foreground) override {
#else
        client = 0;
        return S_OK;
    }

    HRESULT STDMETHODCALLTYPE OnTestKeyDown(ITfContext* target, WPARAM key, LPARAM flags, BOOL* eaten) override {
        if (!eaten) return E_POINTER;
        try {
            if (!shiftKey(key)) shiftTap = false;
            if (manager && input.empty() && !shiftHeld) syncMode();
            *eaten = wants(target, key, flags);
            if (tsfTrace && !tracedKeyTest && !modifierKey(key)) {
                tracedKeyTest = true;
                traceEdit(true, english ? L"first TSF key tested in internal English mode" :
                    L"first TSF key tested in internal Korean/Jamo mode", *eaten ? S_OK : S_FALSE);
            }
        } catch (...) { *eaten = FALSE; }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnKeyDown(ITfContext* target, WPARAM key, LPARAM flags, BOOL* eaten) override {
        if (!eaten) return E_POINTER;
        *eaten = FALSE;
        try {
            // Hosts can deliver OnKeyDown without a preceding OnTestKeyDown.
            if (manager && input.empty() && !shiftHeld) syncMode();
            if (wants(target, key, flags)) *eaten = process(target, key, flags);
            else if (!input.empty() && !modifierKey(key) && !caretAway
                    && !(menu && (key == VK_LEFT || key == VK_RIGHT || key == VK_UP || key == VK_DOWN))
                    && (commandModified() || key == VK_LEFT || key == VK_RIGHT
                        || key == VK_HOME || key == VK_END || key == VK_DELETE)) finish(rendered);
            if (tsfTrace && !tracedKeyDown && !modifierKey(key)) {
                tracedKeyDown = true;
                traceEdit(true, L"first TSF key delivered to the service", *eaten ? S_OK : S_FALSE);
            }
        } catch (...) { }
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnTestKeyUp(ITfContext*, WPARAM key, LPARAM, BOOL* eaten) override {
        if (!eaten) return E_POINTER;
        *eaten = shiftKey(key) && shiftHeld;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnKeyUp(ITfContext* target, WPARAM key, LPARAM flags, BOOL* eaten) override {
        HRESULT result = OnTestKeyUp(target, key, flags, eaten);
        if (SUCCEEDED(result) && *eaten) {
            const bool toggle = shiftTap && !commandModified();
            shiftHeld = shiftTap = false;
            if (toggle) toggleEnglish();
            *eaten = FALSE; // Deliver the matching key-up to the application.
        }
        return result;
    }
    HRESULT STDMETHODCALLTYPE OnPreservedKey(ITfContext*, REFGUID, BOOL* eaten) override {
        if (!eaten) return E_POINTER;
        *eaten = FALSE;
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnSetFocus(BOOL foreground) override {
#endif
        this->foreground = foreground != FALSE;
        tracedKeyTest = tracedKeyDown = tracedBrokerFailure = false;
        if (!this->foreground) {
            ++*focusEpoch;
            shiftTap = shiftHeld = false;
            endCandidateElement();
            ShowWindow(window, SW_HIDE);
        } else {
            syncMode();
            if (modeItem) modeItem->notify();
            publishConversionMode();
            if (!input.empty()) showCandidates();
        }
#ifdef KOREAN_ROMAN_PIME_IO
    }
    void onDocumentFocus(ITfDocumentMgr* next, ITfDocumentMgr* previous) override {
#else
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnSetFocus(ITfDocumentMgr* next, ITfDocumentMgr* previous) override {
#endif
        try {
            Com<ITfContext> top;
            const bool hasTop = next && SUCCEEDED(next->GetTop(top.put())) && top;
            if (next != previous || hasTop) {
                if (declinedInlineContext && !sameContext(top.get(), declinedInlineContext.get())) declinedInlineContext = {};
                if ((context && !sameContext(top.get(), context.get())) || (!context && next != previous)) {
                    traceEdit(tsfTrace, L"focus context changed", S_OK);
                    if (context && (popupOnly || !finish(rendered))) reset();
                    ++*focusEpoch;
                }
            }
            syncMode();
            if (hasTop && !blocked(top.get(), tsfTrace)) publishConversionMode();
        } catch (...) { reset(); }
#ifdef KOREAN_ROMAN_PIME_IO
    }
    void onPopContext(ITfContext* popped) override {
#else
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnInitDocumentMgr(ITfDocumentMgr*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE OnUninitDocumentMgr(ITfDocumentMgr*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE OnPushContext(ITfContext*) override { return S_OK; }
    HRESULT STDMETHODCALLTYPE OnPopContext(ITfContext* popped) override {
#endif
        if (context && sameContext(context.get(), popped)) {
            ++*focusEpoch;
            reset();
        }
#ifdef KOREAN_ROMAN_PIME_IO
    }
    HRESULT onCompositionTerminated(TfEditCookie cookie, ITfComposition* stopped) override {
#else
        return S_OK;
    }
    HRESULT STDMETHODCALLTYPE OnCompositionTerminated(TfEditCookie cookie, ITfComposition* stopped) override {
#endif
        if (startingInline && !composition) { endedWhileStarting = true; return S_OK; }
        if (composition.get() != stopped) return S_OK;
        traceEdit(tsfTrace, L"host ended composition", S_OK);
        auto active = std::move(composition);
        if (finishingInline) return S_OK; // The explicit commit is already in progress.
        auto target = context;
        const bool sameFocus = focusedContext(target.get());
        const bool wrote = !inlineWritten.empty();
        if (sameFocus) declinedInlineContext = target;
        ++*preeditEpoch;
        Com<ITfRange> owned;
        bool exact = false, atEnd = false;
        if (sameFocus && wrote && SUCCEEDED(active->GetRange(owned.put())) && owned) {
            exact = unchangedPreedit(owned.get(), cookie, inlineWritten, false);
            atEnd = caretAtCompositionEnd(target.get(), cookie, owned.get(), false);
        }
        if (!ime::recoverForcedEnd(sameFocus, wrote, exact, atEnd)) { reset(); return S_OK; }
        // Only remove a verified, still-owned preedit range. Never erase
        // arbitrary surrounding text or replay a commit after focus moved.
        if (wrote && FAILED(writeAtRange(target.get(), cookie, owned.get(), L""))) { reset(); return S_OK; }
        inlineWritten.clear();
        if (FAILED(captureDetached(cookie))) { reset(); return S_OK; }
        traceEdit(tsfTrace, L"inline composition declined; detached preedit", S_OK);
        if (!input.empty()) {
            needsRender = false;
            if (window) SetTimer(window, RefreshTimer, 100, nullptr);
        }
        return S_OK;
    }
};

class Factory final : public IClassFactory {
    std::atomic<ULONG> references{1};
public:
    Factory() { ++objects; }
    ~Factory() { --objects; }
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** result) override {
        if (!result) return E_POINTER;
        *result = nullptr;
        if (iid != IID_IUnknown && iid != IID_IClassFactory) return E_NOINTERFACE;
        *result = static_cast<IClassFactory*>(this);
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return ++references; }
    ULONG STDMETHODCALLTYPE Release() override {
        ULONG remaining = --references;
        if (!remaining) delete this;
        return remaining;
    }
    HRESULT STDMETHODCALLTYPE CreateInstance(IUnknown* outer, REFIID iid, void** result) override {
        if (!result) return E_POINTER;
        *result = nullptr;
        if (outer) return CLASS_E_NOAGGREGATION;
        auto* service = new (std::nothrow) TextService;
        if (!service) return E_OUTOFMEMORY;
        HRESULT status = service->QueryInterface(iid, result);
        service->Release();
        return status;
    }
    HRESULT STDMETHODCALLTYPE LockServer(BOOL lock) override { if (lock) ++objects; else --objects; return S_OK; }
};

std::wstring RegistryPath() {
    wchar_t guid[40]{};
    StringFromGUID2(ServiceId, guid, 40);
    return std::wstring(L"Software\\Classes\\CLSID\\") + guid;
}

HRESULT RegisterClassServer() {
    auto keyName = RegistryPath() + L"\\InprocServer32";
    auto path = ModuleDirectory(module) / L"KoreanRomanTIP.dll";
    HKEY key = nullptr;
    LONG status = RegCreateKeyExW(HKEY_LOCAL_MACHINE, keyName.c_str(), 0, nullptr, 0,
                                  KEY_SET_VALUE, nullptr, &key, nullptr);
    if (status != ERROR_SUCCESS) return HRESULT_FROM_WIN32(status);
    status = RegSetValueExW(key, nullptr, 0, REG_SZ, reinterpret_cast<const BYTE*>(path.c_str()),
                            static_cast<DWORD>((path.native().size() + 1) * sizeof(wchar_t)));
    if (status == ERROR_SUCCESS) {
        constexpr wchar_t model[] = L"Apartment";
        status = RegSetValueExW(key, L"ThreadingModel", 0, REG_SZ,
                                reinterpret_cast<const BYTE*>(model), sizeof(model));
    }
    RegCloseKey(key);
    return HRESULT_FROM_WIN32(status);
}

HRESULT RegisterProfiles(bool add) {
    HRESULT apartment = CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED);
    if (FAILED(apartment) && apartment != RPC_E_CHANGED_MODE) return apartment;
    HRESULT status;
    {
        Com<ITfInputProcessorProfiles> profiles;
        Com<ITfCategoryMgr> categories;
        status = CoCreateInstance(CLSID_TF_InputProcessorProfiles, nullptr, CLSCTX_INPROC_SERVER,
                                  __uuidof(ITfInputProcessorProfiles), reinterpret_cast<void**>(profiles.put()));
        if (SUCCEEDED(status)) status = CoCreateInstance(CLSID_TF_CategoryMgr, nullptr, CLSCTX_INPROC_SERVER,
                                  __uuidof(ITfCategoryMgr), reinterpret_cast<void**>(categories.put()));
        if (SUCCEEDED(status) && add) {
            status = profiles->Register(ServiceId);
            if (SUCCEEDED(status)) status = profiles->AddLanguageProfile(
                ServiceId, Korean, ProfileId, DisplayName, static_cast<ULONG>(std::size(DisplayName) - 1),
                (ModuleDirectory(module) / L"KoreanRomanTIP.dll").c_str(),
                static_cast<ULONG>((ModuleDirectory(module) / L"KoreanRomanTIP.dll").native().size()), 0);
            if (SUCCEEDED(status)) status = categories->RegisterCategory(ServiceId, GUID_TFCAT_TIP_KEYBOARD, ServiceId);
            if (SUCCEEDED(status)) status = categories->RegisterCategory(ServiceId, GUID_TFCAT_TIPCAP_SYSTRAYSUPPORT, ServiceId);
            if (SUCCEEDED(status)) status = categories->RegisterCategory(ServiceId, GUID_TFCAT_TIPCAP_IMMERSIVESUPPORT, ServiceId);
            if (SUCCEEDED(status)) status = categories->RegisterCategory(ServiceId, GUID_TFCAT_TIPCAP_UIELEMENTENABLED, ServiceId);
            if (SUCCEEDED(status)) status = categories->RegisterCategory(
                ServiceId, GUID_TFCAT_TIPCAP_INPUTMODECOMPARTMENT, ServiceId);
            if (SUCCEEDED(status)) status = profiles->EnableLanguageProfileByDefault(ServiceId, Korean, ProfileId, TRUE);
            if (SUCCEEDED(status)) status = profiles->EnableLanguageProfile(ServiceId, Korean, ProfileId, TRUE);
        } else if (SUCCEEDED(status)) {
            categories->UnregisterCategory(ServiceId, GUID_TFCAT_TIP_KEYBOARD, ServiceId);
            categories->UnregisterCategory(ServiceId, GUID_TFCAT_TIPCAP_SYSTRAYSUPPORT, ServiceId);
            categories->UnregisterCategory(ServiceId, GUID_TFCAT_TIPCAP_IMMERSIVESUPPORT, ServiceId);
            categories->UnregisterCategory(ServiceId, GUID_TFCAT_TIPCAP_UIELEMENTENABLED, ServiceId);
            categories->UnregisterCategory(ServiceId, GUID_TFCAT_TIPCAP_INPUTMODECOMPARTMENT, ServiceId);
            profiles->RemoveLanguageProfile(ServiceId, Korean, ProfileId);
            status = profiles->Unregister(ServiceId);
        }
    }
    if (SUCCEEDED(apartment)) CoUninitialize();
    return status;
}
}

BOOL WINAPI DllMain(HINSTANCE instance, DWORD reason, LPVOID) {
    if (reason == DLL_PROCESS_ATTACH) { module = instance; DisableThreadLibraryCalls(instance); }
    return TRUE;
}
extern "C" HRESULT WINAPI DllCanUnloadNow() {
    return objects == 0 ? S_OK : S_FALSE;
}
extern "C" HRESULT WINAPI DllGetClassObject(REFCLSID clsid, REFIID iid, void** result) {
    if (!result) return E_POINTER;
    *result = nullptr;
    if (clsid != ServiceId) return CLASS_E_CLASSNOTAVAILABLE;
    auto* factory = new (std::nothrow) Factory;
    if (!factory) return E_OUTOFMEMORY;
    HRESULT status = factory->QueryInterface(iid, result);
    factory->Release();
    return status;
}
extern "C" HRESULT WINAPI DllUnregisterServer() {
#ifdef _WIN64
    HRESULT profile = RegisterProfiles(false);
#else
    HRESULT profile = S_OK;
#endif
    LONG registry = RegDeleteTreeW(HKEY_LOCAL_MACHINE, RegistryPath().c_str());
    if (registry != ERROR_SUCCESS && registry != ERROR_FILE_NOT_FOUND) return HRESULT_FROM_WIN32(registry);
    return profile;
}
extern "C" HRESULT WINAPI DllRegisterServer() {
    HRESULT status = RegisterClassServer();
#ifdef _WIN64
    if (SUCCEEDED(status)) status = RegisterProfiles(true);
#endif
    if (FAILED(status)) DllUnregisterServer();
    return status;
}
