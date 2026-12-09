// SPDX-License-Identifier: GPL-3.0-only
// Same four glyphs and GDI treatment as the original Korean Roman IME.
#pragma once
#include <windows.h>

namespace koreanimemode {
inline constexpr const wchar_t* Glyphs[] = {L"한", L"자모", L"a", L"A"};

inline HRESULT DrawIcon(unsigned mode, HICON* icon) {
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
}
