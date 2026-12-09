#include "tsf.cpp"
#include <array>

int wmain() {
    int opened = 0;
    int popup = 0;
    POINT location{};
    ModeItem item([&](POINT point) { ++popup; location = point; }, [&] { ++opened; });
    if (FAILED(item.OnMenuSelect(SettingsCommand)) || opened != 1) return 5;
    if (FAILED(item.OnMenuSelect(SettingsCommand + 1)) || opened != 1) return 6;
    if (FAILED(item.OnClick(TF_LBI_CLK_LEFT, {7, 9}, nullptr)) || popup != 0) return 41;
    if (FAILED(item.OnClick(TF_LBI_CLK_RIGHT, {7, 9}, nullptr)) || popup != 1 ||
            location.x != 7 || location.y != 9) return 42;
    item.detach();
    if (FAILED(item.OnClick(TF_LBI_CLK_RIGHT, {9, 7}, nullptr)) || popup != 1 ||
            FAILED(item.OnMenuSelect(SettingsCommand)) || opened != 1) return 43;
    TF_LANGBARITEMINFO info{};
    if (FAILED(item.GetInfo(&info)) || info.guidItem != GUID_LBI_INPUTMODE) return 1;
    if ((info.dwStyle & TF_LBI_STYLE_SHOWNINTRAY) != 0) return 31;
    if (info.dwStyle != (TF_LBI_STYLE_BTN_BUTTON | TF_LBI_STYLE_BTN_MENU)) return 32;
    constexpr const wchar_t* expected[] = {L"한", L"자모", L"a", L"A"};
    // Compare the rendered GDI pixels, not ICO assets. The production
    // mode item creates a fresh HICON for each specific mode.
    std::array<std::array<DWORD, 32 * 32>, std::size(expected)> glyphs{};
    for (unsigned mode = 0; mode < std::size(expected); ++mode) {
        item.update(mode);
        BSTR text = nullptr;
        if (FAILED(item.GetText(&text))) return 2;
        bool matches = wcscmp(text, expected[mode]) == 0;
        SysFreeString(text);
        if (!matches) return 3;
        HICON icon = nullptr;
        if (FAILED(item.GetIcon(&icon)) || !icon) return 4;
        ICONINFO details{};
        if (!GetIconInfo(icon, &details)) { DestroyIcon(icon); return 33; }
        DestroyIcon(icon);
        BITMAPINFO pixels{};
        pixels.bmiHeader.biSize = sizeof(BITMAPINFOHEADER);
        pixels.bmiHeader.biWidth = 32;
        pixels.bmiHeader.biHeight = -32;
        pixels.bmiHeader.biPlanes = 1;
        pixels.bmiHeader.biBitCount = 32;
        HDC dc = GetDC(nullptr);
        const int scanlines = dc && details.hbmColor
            ? GetDIBits(dc, details.hbmColor, 0, 32, glyphs[mode].data(), &pixels, DIB_RGB_COLORS) : 0;
        if (dc) ReleaseDC(nullptr, dc);
        if (details.hbmColor) DeleteObject(details.hbmColor);
        if (details.hbmMask) DeleteObject(details.hbmMask);
        if (scanlines != 32) return 34;
        const auto color = glyphs[mode][0] & 0x00ffffffu;
        if (std::all_of(glyphs[mode].begin(), glyphs[mode].end(),
                [&](DWORD pixel) { return (pixel & 0x00ffffffu) == color; })) return 35;
        for (unsigned prior = 0; prior < mode; ++prior)
            if (glyphs[mode] == glyphs[prior]) return 36;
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
