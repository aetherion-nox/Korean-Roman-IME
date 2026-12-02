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
    return 0;
}
