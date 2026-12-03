# Korean Roman IME for Windows

- Compatibility: capability-driven TSF commit fallback for inline and popup composition. Deferred writes are constrained to the original active editor. No application-name bypass or synthesized key injection.
- Input: apostrophe is the default separator in Korean and Jamo modes, and hyphen is ordinary punctuation by default. Configure multiple boundary symbols, independently of Android.
- Settings: fine-grained Pinyin, English, Korean Romanization and Japanese fuzzy matching, retaining the old master preference and existing exact matching. Updated settings layout and candidate panel DPI behavior.
- The x64 installer contains both x64 and x86 text service binaries, and includes the existing offline runtime and dictionary resources. Your existing settings and dictionaries are kept on upgrade.
- The release build validates the installer, an upgrade with a locked DLL, registration and uninstall. These checks do not establish interactive compatibility with WeChat or other third-party editor hosts.

- As with prior Windows releases, the installer is not Authenticode-signed. The release includes its SHA-256 checksum.
