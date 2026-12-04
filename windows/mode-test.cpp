#include "tsf.cpp"

int wmain() {
    bool opened = false, toggled = false;
    ModeItem item([&] { toggled = true; }, [&] { opened = true; });
    if (FAILED(item.OnClick(TF_LBI_CLK_RIGHT, {}, nullptr)) || !opened) return 5;
    if (FAILED(item.OnClick(TF_LBI_CLK_LEFT, {}, nullptr)) || !toggled) return 6;
    TF_LANGBARITEMINFO info{};
    if (FAILED(item.GetInfo(&info)) || info.guidItem != GUID_LBI_INPUTMODE) return 1;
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
    element->detach();
    if (SUCCEEDED(behavior->Finalize())) return 19;
    return 0;
}
