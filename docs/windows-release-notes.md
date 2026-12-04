# Korean Roman IME for Windows 1.0.2

- Reduce composition flicker caused by redundant writes of unchanged TSF preedit text.
- While composing, use `-` for the previous candidate page and `=` or `+` for the next one without pressing Shift. If there is no destination page, the composition stays open without inserting punctuation. After composing, the keys type normally. Configured syllable boundary symbols still take precedence.
- Conjugation, endings, candidates, and word origins now share one editable shortcut (Space by default). Open settings has its own shortcut. Key changes save automatically, and there is one Reset defaults control. Compatible existing shortcuts and candidate font size are preserved.
- The Windows installer is unsigned, as in prior releases; verify its SHA-256 against the attached checksum. Android is not part of this release. Automated Windows checks do not verify interactive input in WeChat or Windows Search.
