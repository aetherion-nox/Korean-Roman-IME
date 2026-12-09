# Legacy Windows TSF compatibility investigation

This internal build uses Windows v1.2.0 source
`9c8439dee7cd844ff1324454814eef8e91b9437f`. No separately tagged or referenced
Windows v1.2.0 beta was found. The nearest separately tagged beta,
`windows-v1.2.1-beta.1`, has the same mode UI, engine, and conjugation
implementation, with unrelated candidate-placement adjustments.

No Weasel UI, server, engine, registration identity or preferences are included.
Legacy Arabic digits, Hangul, action tabs, colors, GDI icon drawing and menu
remain in their original Windows code. The gestures `Shift` (English/Korean)
and `Caps Lock` (separate Jamo in Korean, letter case in English) are unchanged.

Reference GPL-3.0 upstream: [Weasel 0.17.4](https://github.com/rime/weasel/tree/9cc96e20dc71b80876b12f689bb5863c76c2a7ed).
The narrowed integration uses upstream's Test/Key coalescing from
`WeaselTSF/KeyEventSink.cpp` and its host-scheduled
`TF_ES_ASYNCDONTCARE` edits and selected-range writes from
`WeaselTSF/Composition.cpp`. It retains the old TIP's focus and expiry guards
around deferred work. An unambiguous, unsupported write may use the original
alternative API; an ambiguous write is never attempted twice. Detached
composition no longer requires the host to grant a synchronous read lock just
to accept the first letter.

## Acceptance (disposable Windows test VM only)

1. Install the verified official v1.2.0, run
   `powershell.exe -STA -File qa/windows-tsf-transplant-editor.ps1 -Arm baseline`.
2. Install candidate, verify exact x64/x86 registrations point to its new
   payload, restart the tested host process (not Windows), run the same
   script with `-Arm candidate`. Keep the exact candidate package/checksum
   internal for review; the use of the original identity is deliberate.
3. Compare actual Korean/Jamo popup crops and the four on-screen mode images.
   Tests prove exact candidate commitment, no duplicate, Escape, and mode
   behavior. PNGs are evidence for the OS indicator, not an assertion about
   which pixels Windows draws. The native ModeIndicator test separately
   inspects four distinct actual bitmaps from the production GDI method.
4. Repeat normal typing, second-candidate commitment and Escape in Chrome,
   classic Notepad and Windows Search. Their successful use is separate from
   the WeChat gate.
5. In actual desktop WeChat, use the same unsent compose box for both arms.
   Verify mode, visible popup, second-candidate commitment and Escape. Record
   the Windows client build and exact candidate SHA-256; do not enter any
   credentials for this QA or send a message. No real WeChat pass is inferred
   from the internal runner or source.

This is a staged I/O hypothesis, not a proven WeChat repair or public release.
