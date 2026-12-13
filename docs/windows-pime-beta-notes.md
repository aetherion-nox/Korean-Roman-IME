# Windows 1.2.2-beta.2 — PIME TextService

This Windows-only prerelease uses an adapted PIME libIME2 TextService for activation, focus and document tracking, keyboard dispatch, synchronous edit sessions, inline composition and termination. It tracks the focused text store and reuses the active key edit cookie. The adapter preserves deferred commits, selection validation and detached preedit for transitory child controls.

The original Korean Roman candidate UI, settings, shortcuts, Java engine and dictionaries remain in place. This installer does not require the PIME launcher, its language packs or its backend protocol.

Release checks cover x64 and x86 native builds, upgrading from 1.2.1, settings and uninstall, WPF, a Chrome webpage input, Windows Search and Notepad++. WeChat, Chrome's address bar and Explorer rename were not tested in this run. The Windows 1.2.1 stable release remains available.

The attached native source archive includes the modified libIME2 sources, rebuild instructions and LGPL license. SHA256SUMS.txt covers the installer, source archive and license.
