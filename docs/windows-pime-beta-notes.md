# Windows 1.2.2-beta.3 — PIME TextService

This Windows prerelease improves selection handling for temporary editors, including file rename. It queries the insertion range when a text store cannot return the selection and keeps the entire selected name intact until a candidate is committed. A temporary read failure no longer counts as a caret move.

Candidate popups can recover after focus changes or occlusion. Replacing the popup now preserves pending engine replies. No executable-name rules were added. The Korean Roman UI, keyboard shortcuts, dictionaries and engine are unchanged.

The installer checks both 32-bit and 64-bit registrations before retiring the previous files. If an old DLL remains in use, reopen affected apps. For File Explorer, save your work and sign out and back in to refresh the session. The installer does not force-close programs.

Release checks include locked-DLL upgrades from 1.2.1 and 1.2.2-beta.2, desktop editor, Chrome webpage input, Windows Search, Notepad++, Explorer rename and folder search on the CI desktop. WeChat and the Chrome address bar were not tested here. Different Windows builds may behave differently.

The native source archive includes modified libIME2 sources, rebuild instructions and the LGPL license. See SHA256SUMS.txt for checksums.
