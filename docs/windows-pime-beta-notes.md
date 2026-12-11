# Windows 1.2.2-beta.1 — PIME I/O experiment

Experimental Windows-only build based on Windows 1.2.1. Retains the Korean Roman IME candidate UI, Java engine, dictionaries, settings, and shortcuts. Reuses selected libIME2 primitives from PIME for key events, edit sessions and event subscription; this is not a full replacement of the original TSF frontend. Improves fallback candidate anchoring and synchronizes mode at real key callbacks. Opt-in diagnostic traces contain event names and HRESULTs only.

The build is gated on native x64/x86 compilation, upgrade/uninstall, unit tests, actual WPF editor, Chrome, Windows Search and Notepad++ candidate/commit tests. WeChat has not been tested. This is a prerelease and compatibility is not guaranteed. Stable Windows 1.2.1 remains available.

Includes the LGPL-2.1 license and corresponding native source archive for modification/relinking of libIME2; see `windows/third_party/libIME2/README.KoreanRomanIME.md` inside the archive. SHA-256 checksums are provided.

The inline preedit path now probes the focused text store without inserting a raw Roman letter and falls back according to the composition lifecycle, not executable names. Forced termination is recovered only in the still-focused context with a verified owned range or no text written. The restricted Windows Search IPC remains separately authorized by AppContainer identity; it is not used to select a composition strategy.
