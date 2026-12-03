# Korean Roman IME: Hangul keyboard for Windows and Android

[简体中文](../README.md) · [繁體中文](README.zh-Hant.md) · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

**Korean Roman IME** is a Korean input method for typing Hangul with Latin letters on a QWERTY keyboard. Type `hanguk`, choose **한국**, and enter it directly in a supported app. Unlike a web romanization converter, it works as a system keyboard; unlike the standard Dubeolsik layout, it takes Korean romanization as input.

**Downloads:** [Windows 11 x64 desktop installer](https://github.com/aetherion-nox/Korean-Roman-IME/releases?q=windows-v) (native Text Services Framework, or TSF) · [Android APKs](https://github.com/aetherion-nox/Korean-Roman-IME/releases/latest) (Android 7.0+, with or without a bundled dictionary). See the [Windows installation and keyboard guide](../README.md#windows-11-x64) for setup and host limitations.

Choose the with-dictionary or without-dictionary APK. Both retain Japanese reading data for use with your own Korean dictionary. Each of the three lookup channels and each of their fuzzy modes has its own switch, enabled by default.

## Install and switch languages

1. Install the [APK](https://github.com/aetherion-nox/Korean-Roman-IME/releases/latest). Open the app, tap **Enable keyboard**, and choose it under **Switch keyboard**.
2. Under **Interface language / Language**, select 简体中文, 繁體中文, English, 日本語, or 한국어. Open the same list with **UI** in the toolbar or by holding the Korean/English key. A short tap still switches Korean and English typing.
3. Type `hanguk` for 한국, `jingji` for 경제, `hatten` for 발전 (發展), or `computer` for 컴퓨터.

## Dictionary and lookup

- The GitHub APK includes the exact Web Annotator dictionary archive (56,555 entries). Initial setup unpacks and indexes it locally. Entries become searchable as they are imported. The APK is about 168 MiB. Indexing needs additional storage.
- Use **Import or replace dictionary** to load an official NIKL JSON ZIP or an extracted `hanja_dict.db`. Use **Restore built-in dictionary** to return to the included dataset. Same-signer updates keep your selected dictionary and preferences.
- Pinyin, Japanese romaji, and Latin loanword lookup are enabled by default and can be switched off separately. 「拼」, 「日」, and 「外」 identify their respective lookup channels.
- Japanese romaji looks up shared kanji and offers the corresponding Korean entry. For example, `kekkon` and fuzzy `kekon` can find 결혼 (結婚), and `tokyo` can find 동경 (東京). Geminate consonants, the katakana long mark, and hiragana long vowels have separate fuzzy switches. Coverage depends on matching kanji in the Korean dictionary.

## Typing controls

[See Android typing screenshots](../README.md#android-实际输入效果)

Choose the 1959 or 2000 Korean romanization, use separate jamo or strict transliteration, and use the **Split** key to choose a Hangul syllable boundary. Hold a candidate to select its origin or conjugation where available. Use a short tap to commit its default form. Hold backspace to repeat, or drag **↕** to raise the keyboard.

[Data sources and licenses](../README.md#内置数据来源) · [Tests](TEST_RESULTS.md)

### Personal dictionary

Open **Personal dictionary** in the dictionary settings. Enter a Korean headword in Hangul and its origin. The definition is optional. You can search, edit, delete, import, and export entries. The personal dictionary works in both APK variants and is kept when you replace or rebuild the main dictionary.

Entries use the existing lookup and fuzzy options. Hanja readings and origin alignment are validated on edit and import. You can confirm a warning if the reading cannot be verified. JSON import validates each entry, skips invalid or identical entries, and reports why. Backup format example

```json
{
  "version": 1,
  "entries": [
    {
      "prototype": "두통",
      "origin": "頭痛",
      "definition": "headache"
    },
    {
      "prototype": "인터넷은행",
      "origin": "Internet銀行"
    }
  ]
}
```

## License

The project’s own source code is licensed under the [GNU GPL, version 3 only](../LICENSE). Third-party components and dictionary data remain under their respective licenses.
