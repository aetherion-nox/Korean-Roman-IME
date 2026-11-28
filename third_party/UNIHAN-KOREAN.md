# Sino-Korean reading data

`app/src/main/assets/unihan-korean.tsv` contains the Hangul readings from Unicode 17.0.0
Unihan `kHangul`. The TSV keeps each code point and its distinct readings. Source:
https://github.com/unicode-org/unicodetools/blob/013a5971c6dd7b2129a4048a58a0db38d289f2dd/unicodetools/data/ucd/17.0.0/Unihan/kHangul.txt

See `app/src/main/assets/UNICODE-LICENSE.txt` for the Unicode data license.

The contextual initial-sound check in `CustomEntryValidator` was adapted from
`hanja-reading-check.js` in `aetherion-nox/korean-web-annotator` at
`4ed17b903b14158dfc8319780b65233a941ff3b8`. The annotator's XeTeX-ko-derived
dataset is not included in this project.
