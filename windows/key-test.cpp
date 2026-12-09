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

    auto test = [&](WPARAM key) {
        BOOL eaten = FALSE;
        return SUCCEEDED(sink->OnTestKeyDown(nullptr, key, 0, &eaten)) && eaten;
    };
    auto down = [&](WPARAM key) {
        BOOL eaten = FALSE;
        return SUCCEEDED(sink->OnKeyDown(nullptr, key, 0, &eaten)) && eaten;
    };
    auto shiftUp = [&] {
        BOOL tested = TRUE, eaten = TRUE;
        return SUCCEEDED(sink->OnTestKeyUp(nullptr, VK_SHIFT, 0, &tested)) && !tested
            && SUCCEEDED(sink->OnKeyUp(nullptr, VK_SHIFT, 0, &eaten)) && !eaten;
    };

    // No text store in this DLL-loading test: ordinary letters must not be
    // swallowed just because TSF asked to test one.
    bool valid = !test('A') && test(VK_CAPITAL) && down(VK_CAPITAL);
    valid = valid && !test(VK_SHIFT) && !down(VK_SHIFT) && shiftUp();
    valid = valid && !test('A') && !test(VK_CAPITAL) && !test(VK_SPACE);
    valid = valid && !test(VK_OEM_MINUS) && !test(VK_OEM_PLUS) && !test(VK_SUBTRACT) && !test(VK_ADD);
    valid = valid && !down(VK_OEM_MINUS) && !down(VK_OEM_PLUS) && !down(VK_SUBTRACT) && !down(VK_ADD);
    valid = valid && !test(VK_SHIFT) && !down(VK_SHIFT) && !test('A') && shiftUp();
    valid = valid && !test(VK_CAPITAL); // Shift used with another key keeps English mode.
    valid = valid && !test(VK_SHIFT) && !down(VK_SHIFT) && shiftUp() && test(VK_CAPITAL) && down(VK_CAPITAL);
    valid = valid && !test(VK_OEM_MINUS) && !test(VK_OEM_PLUS); // No composition: ordinary punctuation.
    sink->Release();
    FreeLibrary(library);
    if (valid) std::puts("Native Shift taps, Shift chords, English pass-through and Korean Caps Lock routing passed.");
    return valid ? 0 : 5;
}
