# Korean Roman IME for Windows 1.0.1

- When a desktop TSF text store refuses a synchronous write lock, the IME can defer updates to an already active composition. Focus and composition checks prevent stale writes from replacing current input.
- Windows candidate pages show up to nine results. Use the configurable minus/plus keys to go to the previous or next page; single-page lists and English typing keep their normal key behavior. Explicit boundary settings take precedence.
- Optional TSF diagnostics now separate activation, key routing, preedit/commit failures, and broker availability. They do not capture input text.
- Windows Search profile eligibility has not changed. The build and registration tests do not exercise interactive input in WeChat, Windows Search, or other desktop applications.
- As with prior Windows releases, the installer is not Authenticode-signed. Its SHA-256 checksum is attached.
