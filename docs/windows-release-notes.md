# Korean Roman IME for Windows 1.0.3

- Fix Windows Search candidate visibility by drawing the fallback panel in the SearchHost z-band with `CreateWindowInBand`, while still publishing host UI elements.
- Broker Search dictionary queries through the installed search agent so immersive SearchHost keeps full dictionary, origins, and conjugation results.
- Improve WeChat detached composition: keep preedit in the candidate panel, commit Hangul through validated selection/ACP writes with insertion fallback, and prefer the focused composer for panel placement.
- The Windows installer is unsigned, as in prior releases; verify its SHA-256 against the attached checksum. Android is not part of this release.
