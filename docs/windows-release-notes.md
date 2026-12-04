# Korean Roman IME for Windows 1.0.4

- Remove the dictionary-engine system tray icon. Open settings from the saved hotkey, Start menu shortcut, or the system IME configuration entry instead.
- Keep the language-bar mode control out of the notification area (`TF_LBI_STYLE_SHOWNINTRAY` removed) and expose settings through `ITfFnConfigure`.
- The Windows installer is unsigned, as in prior releases; verify its SHA-256 against the attached checksum. Android is not part of this release.
