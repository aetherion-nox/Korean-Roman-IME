# Changelog

## Android 1.2.3-beta.2

- Expand in-memory exact Korean romanization preview from 1–3 letters to 1–5 letters (up to 4096 keys) so more short inputs show candidates immediately.
- Delay the fuzzy pass by ~48 ms after exact results are posted, giving the candidate strip a head start without changing intended final ranking or any features.
- Independent experiment based on official Android 1.2.2, not beta.1. Windows unchanged.

## Android 1.2.2

- Precompute short exact Korean romanization previews when opening or building the Android dictionary. Complete searches keep the existing ranking.
- Keep visible compact candidates from changing positions while new matches arrive.
- Open the expanded panel immediately and fill remaining space in its last row before wrapping newly received candidates.
- Windows does not enable preview preparation and is not updated.

## Android 1.2.1

- Show the expanded candidate panel as one complete list while keeping the compact strip responsive.
- Show direct input feedback before a cold dictionary lookup and avoid refreshing every letter key when composition starts or ends.
- Candidate ranking, dictionary formats and Windows are unchanged.

## Android and Windows 1.2.0

- Prioritize full dictionary-key matches over partial matches in the same tier, regardless of input channel.
- Group candidates with the same Hangul reading inside each ranking band, while retaining the original source badges.
- Keep literal input, direct transcription and existing mode-specific alternatives pinned.

## Android 1.1.0

- Match short Roman input with the current shared engine, without changing ranking priorities or standalone Jamo mode.
- Reuse completed candidate searches and retain unchanged tiles during candidate updates.
- [Android 1.1.0 release notes](docs/android-release-notes/v1.1.0.md). Windows is unchanged.

## Windows 1.0.5

- Keep bare Hangul jamo out of ordinary Korean-mode candidates for short roman input such as `a` / `eu`.
- Use prefix matching for short roman needles so letter-name keys are not substring hits.
- Filter standalone jamo dictionary rows from the normal candidate list.

## Windows 1.0.4

- Remove the dictionary-engine system tray icon; open settings from the hotkey, Start menu, or IME configuration entry.
- Keep the language-bar mode control out of the notification area and expose settings through `ITfFnConfigure`.

## Windows 1.0.2

- Avoid rewriting identical TSF preedit text when fast and full candidate responses agree, reducing redundant redraws.
- During composition, use minus for the previous page and equals or plus for the next page without holding Shift. At the first or last page, or with no destination, preserve composition without outputting punctuation. Configured syllable boundaries take precedence.
- Combine conjugation, endings, candidates, and word origins under one editable shortcut (Space by default). Keep Open settings separate. Changes save automatically, and a single Reset defaults control restores input keys. Preserve compatible existing preferences.
- Android is unchanged. Interactive behavior in WeChat and Windows Search has not been verified.

## Windows 1.0.1

- Permit a focus- and revision-checked asynchronous TSF edit for existing desktop inline composition when the host refuses a synchronous edit lock.
- Add customizable Windows candidate page keys (minus/plus by default), keeping nine candidates per page and exposing an overall count.
- Add opt-in event diagnostics to tell whether the host delivered keys or denied the edit, or the local broker did not reply. No keystroke content is logged.
- Windows Search profile eligibility is not changed; the release still supports desktop TSF hosts only. Third-party host compatibility requires interactive verification.

## Windows 1.0.0

- Rework TSF commit fallback without app-name special cases or injecting keystrokes.
- Support multiple configurable syllable-boundary symbols in Korean and standalone Jamo modes. Default apostrophe; ordinary hyphen.
- Match Android's independent fuzzy configuration, with a dedicated Windows settings tab and effective lookup settings.
- Improve Windows settings layout and candidate panel positioning at different DPI scales.
- Use independent Windows release versioning, with Windows installation and registration checks and a SHA-256 installer checksum.
- Android: version unchanged. Historical Windows changes are recorded in the earlier GitHub release notes.
