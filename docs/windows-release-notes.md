# Korean Roman IME for Windows 1.0.5

- Stop bare Hangul jamo (ㄲ, ㄴ, …) from flooding ordinary Korean-mode candidates when typing short roman input such as `a` or `eu`.
- Prefer prefix matches for short roman needles so letter-name keys like `ssanggiyeok` / `nieun` are not substring hits.
- Keep standalone jamo dictionary rows out of the normal candidate list; use jamo mode when those letters are wanted.
- The Windows installer is unsigned, as in prior releases; verify its SHA-256 against the attached checksum. Android is not part of this release.
