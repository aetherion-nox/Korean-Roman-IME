#include "tsf.cpp"
#include <cstdio>

struct MenuProbe final : ITfMenu {
    unsigned count = 0;
    HRESULT STDMETHODCALLTYPE QueryInterface(REFIID iid, void** out) override {
        if (!out) return E_POINTER;
        *out = iid == IID_IUnknown || iid == __uuidof(ITfMenu) ? static_cast<ITfMenu*>(this) : nullptr;
        if (!*out) return E_NOINTERFACE;
        AddRef();
        return S_OK;
    }
    ULONG STDMETHODCALLTYPE AddRef() override { return 2; }
    ULONG STDMETHODCALLTYPE Release() override { return 1; }
    HRESULT STDMETHODCALLTYPE AddMenuItem(UINT id, DWORD flags, HBITMAP, HBITMAP,
        const WCHAR* label, ULONG size, ITfMenu**) override {
        ++count;
        return id == 1 && !flags && label && std::wstring_view(label, size) == ModeItem::settingsLabel()
            ? S_OK : E_FAIL;
    }
};

static bool sawPopup;
static int ticks;
static void CALLBACK chooseSettings(HWND, UINT, UINT_PTR, DWORD) {
    GUITHREADINFO info{sizeof(info)};
    if (++ticks > 40) { EndMenu(); return; }
    if (sawPopup || !GetGUIThreadInfo(GetCurrentThreadId(), &info) ||
        !(info.flags & GUI_INMENUMODE) || !info.hwndMenuOwner) return;
    sawPopup = true;
    for (UINT key : {VK_DOWN, VK_RETURN}) {
        PostMessageW(info.hwndMenuOwner, WM_KEYDOWN, key, 1);
        PostMessageW(info.hwndMenuOwner, WM_KEYUP, key, 0xc0000001);
    }
}

static int testInstalledMenu() {
    Com<ITfThreadMgr> manager;
    TfClientId client{};
    if (FAILED(CoCreateInstance(CLSID_TF_ThreadMgr, nullptr, CLSCTX_INPROC_SERVER,
        __uuidof(ITfThreadMgr), reinterpret_cast<void**>(manager.put()))) ||
        FAILED(manager->Activate(&client))) return 40;
    Com<ITfInputProcessorProfileMgr> profiles;
    if (FAILED(CoCreateInstance(CLSID_TF_InputProcessorProfiles, nullptr, CLSCTX_INPROC_SERVER,
        __uuidof(ITfInputProcessorProfileMgr), reinterpret_cast<void**>(profiles.put())))) return 41;
    HRESULT hr = profiles->ActivateProfile(TF_PROFILETYPE_INPUTPROCESSOR, Korean, ServiceId,
        ProfileId, nullptr, TF_IPPMF_FORPROCESS | TF_IPPMF_DONTCARECURRENTINPUTLANGUAGE |
                            TF_IPPMF_ENABLEPROFILE);
    std::printf("ActivateProfile 0x%08lx\n", hr);
    if (FAILED(hr)) return 42;
    Com<ITfLangBarItemMgr> bar;
    if (FAILED(manager.as(bar))) return 43;
    Com<ITfLangBarItem> item;
    TF_LANGBARITEMINFO info{};
    for (int i = 0; i < 100; ++i) {
        MSG msg{};
        while (PeekMessageW(&msg, nullptr, 0, 0, PM_REMOVE)) {
            TranslateMessage(&msg);
            DispatchMessageW(&msg);
        }
        hr = bar->GetItem(GUID_LBI_INPUTMODE, item.put());
        if (SUCCEEDED(hr) && item && SUCCEEDED(item->GetInfo(&info)) && info.clsidService == ServiceId) break;
        Sleep(50);
    }
    std::printf("Input mode button lookup 0x%08lx, CLSID %08lx, style 0x%lx\n",
                hr, info.clsidService.Data1, info.dwStyle);
    if (!item || info.clsidService != ServiceId) return 44;
    Com<ITfLangBarItemButton> button;
    if (FAILED(item.as(button))) return 45;
    MenuProbe menu;
    if (FAILED(button->InitMenu(&menu)) || menu.count != 1) return 46;
    UINT_PTR timer = SetTimer(nullptr, 0, 100, chooseSettings);
    if (!timer) return 47;
    RECT area{100, 100, 128, 128};
    hr = button->OnClick(TF_LBI_CLK_RIGHT, {112, 112}, &area);
    KillTimer(nullptr, timer);
    std::printf("Right-click 0x%08lx, popup %d, ticks %d\n", hr, sawPopup, ticks);
    button = {};
    item = {};
    manager->Deactivate();
    return SUCCEEDED(hr) && sawPopup && ticks <= 40 ? 0 : 48;
}

int wmain(int argc, wchar_t** argv) {
    if (argc == 2 && wcscmp(argv[1], L"--installed") == 0) {
        if (FAILED(CoInitializeEx(nullptr, COINIT_APARTMENTTHREADED))) return 39;
        const int result = testInstalledMenu();
        CoUninitialize();
        return result;
    }
    int opened = 0, toggled = 0;
    ModeItem item([&] { ++toggled; }, [&] { ++opened; });
    MenuProbe menu;
    if (FAILED(item.InitMenu(&menu)) || menu.count != 1 || opened || toggled) return 33;
    if (FAILED(item.OnMenuSelect(1)) || opened != 1 || toggled) return 5;
    if (FAILED(item.OnMenuSelect(2)) || toggled || opened != 1) return 6;
    if (FAILED(item.OnClick(TF_LBI_CLK_LEFT, {}, nullptr)) || toggled != 1 || opened != 1) return 34;
    TF_LANGBARITEMINFO info{};
    if (FAILED(item.GetInfo(&info)) || info.guidItem != GUID_LBI_INPUTMODE) return 1;
    if ((info.dwStyle & TF_LBI_STYLE_SHOWNINTRAY) != 0) return 31;
    if ((info.dwStyle & TF_LBI_STYLE_BTN_MENU) == 0) return 32;
    if ((info.dwStyle & TF_LBI_STYLE_BTN_BUTTON) == 0) return 35;
    item.detach();
    if (FAILED(item.OnClick(TF_LBI_CLK_LEFT, {}, nullptr)) ||
        FAILED(item.OnMenuSelect(1)) || toggled != 1 || opened != 1) return 36;
    constexpr const wchar_t* expected[] = {L"한", L"자모", L"a", L"A"};
    for (unsigned mode = 0; mode < std::size(expected); ++mode) {
        item.update(mode);
        BSTR text = nullptr;
        if (FAILED(item.GetText(&text))) return 2;
        bool matches = wcscmp(text, expected[mode]) == 0;
        SysFreeString(text);
        if (!matches) return 3;
        HICON icon = nullptr;
        if (FAILED(item.GetIcon(&icon)) || !icon) return 4;
        DestroyIcon(icon);
    }
    int requested = -3;
    bool hidden = false;
    Com<CandidateElement> element;
    *element.put() = new CandidateElement([&](int value) { requested = value; }, [&] { hidden = true; });
    std::vector<Option> options;
    for (int i = 0; i < 20; ++i)
        options.push_back({L"candidate", std::to_wstring(i), {}});
    element->snapshot(nullptr, options, 10, 9);
    Com<ITfCandidateListUIElementBehavior> behavior;
    if (FAILED(element.as(behavior))) return 7;
    UINT count = 0, selection = 0, page = 0, pages[3]{};
    if (FAILED(behavior->GetCount(&count)) || count != 20) return 8;
    if (FAILED(behavior->GetSelection(&selection)) || selection != 10) return 9;
    if (FAILED(behavior->GetCurrentPage(&page)) || page != 1) return 10;
    if (FAILED(behavior->GetPageIndex(pages, 3, &count)) ||
        count != 3 || pages[0] != 0 || pages[1] != 9 || pages[2] != 18) return 11;
    BSTR candidate = nullptr;
    if (FAILED(behavior->GetString(10, &candidate))) return 12;
    const bool textMatches = wcscmp(candidate, L"10") == 0;
    SysFreeString(candidate);
    if (!textMatches) return 13;
    if (FAILED(behavior->Show(FALSE)) || !hidden) return 14;
    if (FAILED(behavior->SetSelection(18)) || requested != 18) return 15;
    if (SUCCEEDED(behavior->SetSelection(20))) return 16;
    if (FAILED(behavior->Finalize()) || requested != -1) return 17;
    if (FAILED(behavior->Abort()) || requested != -2) return 18;
    Com<ITfIntegratableCandidateListUIElement> integrated;
    if (FAILED(element.as(integrated))) return 20;
    if (FAILED(integrated->FinalizeExactCompositionString()) || requested != -3) return 21;
    BOOL eaten = FALSE;
    if (FAILED(integrated->OnKeyDown(VK_DOWN, 0, &eaten)) || !eaten || requested != -5) return 27;
    element->pauseActions();
    if (behavior->Finalize() != E_FAIL) return 28;
    if (FAILED(behavior->GetCount(&count)) || count != 20) return 29;
    element->setAction([&](int value) { requested = value; });
    if (FAILED(behavior->SetSelection(2)) || requested != 2) return 30;
    element->snapshot(nullptr, options, 10, 9, true);
    if (FAILED(behavior->GetString(10, &candidate))) return 22;
    const bool labelMatches = wcscmp(candidate, L"candidate") == 0;
    SysFreeString(candidate);
    if (!labelMatches) return 23;
#ifdef KOREAN_ROMAN_SEARCH_RPC
    Reply reply;
    reply.composition = L"먹다";
    reply.originsTab = L"词源";
    reply.preferredStyle = L"해요체";
    reply.options.push_back({L"现在 · 먹어요", L"먹어요", L"해요체"});
    auto encoded = search::encodeReply(reply);
    const auto decoded = search::decodeReply(encoded);
    if (!decoded || decoded->composition != reply.composition || decoded->originsTab != reply.originsTab ||
        decoded->preferredStyle != reply.preferredStyle || decoded->options.size() != 1 ||
        decoded->options.front().output != reply.options.front().output ||
        decoded->options.front().style != reply.options.front().style) return 24;
    encoded.pop_back();
    if (search::decodeReply(encoded)) return 25;
    if (search::supportsOperation(3) || search::supportsOperation(5) || search::supportsOperation(7) ||
        !search::supportsOperation(CandidateGrid) || !search::supportsOperation(ConjugationGrid)) return 26;
#endif
    element->detach();
    if (SUCCEEDED(behavior->Finalize())) return 19;
    return 0;
}
