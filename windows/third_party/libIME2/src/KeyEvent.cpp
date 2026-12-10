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

#include "KeyEvent.h"

namespace Ime {

// Korean Roman IME adaptation (2026-12-10): Unicode decoding without altering dead-key state.
KeyEvent::KeyEvent(UINT type, WPARAM wp, LPARAM lp, bool forceShift):
    type_(type),
    keyCode_(wp),
    lParam_(lp) {

    const bool haveState = ::GetKeyboardState(keyStates_) != FALSE;
    if(!haveState) ::memset(keyStates_, 0, sizeof(keyStates_));

    if(forceShift) keyStates_[VK_SHIFT] |= 0x80;
    wchar_t result[8]{};
    translationLength_ = haveState ? ::ToUnicodeEx(keyCode_, scanCode(), keyStates_, result, 8, 4, ::GetKeyboardLayout(0)) : 0;
    charCode_ = translationLength_ == 1 ? static_cast<UINT>(result[0]) : 0;
}

KeyEvent::~KeyEvent(void) {
}

} // namespace Ime
