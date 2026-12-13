#include <windows.h>
#include <msctf.h>
#include <cstdio>

int wmain(int argc, wchar_t** argv) {
    if (argc != 2) return 1;
    HMODULE library = LoadLibraryW(argv[1]);
    if (!library) return 2;
    auto factoryFor = reinterpret_cast<HRESULT (WINAPI*)(REFCLSID, REFIID, void**)>(
        GetProcAddress(library, "DllGetClassObject"));
    const CLSID service{0xf0303ca7, 0xda96, 0x4eb2, {0xaa,0xe9,0x9a,0xad,0x5b,0x66,0x80,0x09}};
    IClassFactory* factory = nullptr;
    if (!factoryFor || FAILED(factoryFor(service, __uuidof(IClassFactory), reinterpret_cast<void**>(&factory)))) return 3;
    ITfKeyEventSink* sink = nullptr;
    auto created = factory->CreateInstance(nullptr, __uuidof(ITfKeyEventSink), reinterpret_cast<void**>(&sink));
    factory->Release();
    if (FAILED(created)) return 4;

#ifdef KOREAN_ROMAN_PIME_IO
    // Verify the packaged TIP exposes the new PIME lifecycle on both architectures.
    ITfTextEditSink* edits = nullptr;
    ITfActiveLanguageProfileNotifySink* profiles = nullptr;
    ITfCompartmentEventSink* modes = nullptr;
    if (FAILED(sink->QueryInterface(IID_PPV_ARGS(&edits))) ||
        FAILED(sink->QueryInterface(IID_PPV_ARGS(&profiles))) ||
        FAILED(sink->QueryInterface(IID_PPV_ARGS(&modes)))) return 6;
    edits->Release();
    profiles->Release();
    modes->Release();
    std::puts("PIME TextService edit, profile and compartment sinks available.");
#endif
    auto wants = [&](WPARAM key) {
        BOOL eaten = FALSE;
        return SUCCEEDED(sink->OnTestKeyDown(nullptr, key, 0, &eaten)) && eaten;
    };
    auto down = [&](WPARAM key) {
        BOOL eaten = FALSE;
        return SUCCEEDED(sink->OnKeyDown(nullptr, key, 0, &eaten)) && eaten;
    };
    auto modifierDown = [&](WPARAM key) {
        BOOL eaten = TRUE;
        return SUCCEEDED(sink->OnKeyDown(nullptr, key, 0, &eaten)) && !eaten;
    };
    auto up = [&](WPARAM key) {
        BOOL tested = FALSE, eaten = TRUE;
        return SUCCEEDED(sink->OnTestKeyUp(nullptr, key, 0, &tested)) && tested
            && SUCCEEDED(sink->OnKeyUp(nullptr, key, 0, &eaten)) && !eaten;
    };

    bool valid = wants('A') && wants(VK_CAPITAL) && down(VK_CAPITAL);
    valid = valid && wants(VK_SHIFT) && modifierDown(VK_SHIFT) && up(VK_SHIFT);
    valid = valid && !wants('A') && !wants(VK_CAPITAL) && !wants(VK_SPACE);
    valid = valid && !wants(VK_OEM_MINUS) && !wants(VK_OEM_PLUS) && !wants(VK_SUBTRACT) && !wants(VK_ADD);
    valid = valid && !down(VK_OEM_MINUS) && !down(VK_OEM_PLUS) && !down(VK_SUBTRACT) && !down(VK_ADD);
    valid = valid && wants(VK_SHIFT) && modifierDown(VK_SHIFT) && !wants('A') && up(VK_SHIFT);
    valid = valid && !wants('A'); // Shift used with another key keeps English mode.
    valid = valid && wants(VK_SHIFT) && modifierDown(VK_SHIFT) && up(VK_SHIFT) && wants('A') && down(VK_CAPITAL);
    valid = valid && !wants(VK_OEM_MINUS) && !wants(VK_OEM_PLUS); // No composition: ordinary punctuation.
    sink->Release();
    FreeLibrary(library);
    if (valid) std::puts("Native Shift taps, Shift chords, English pass-through and Korean Caps Lock routing passed.");
    return valid ? 0 : 5;
}
