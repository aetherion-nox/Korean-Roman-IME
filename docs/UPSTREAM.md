# 上游代码复用清单

| 仓库及 main 分支 commit | 上游文件 / 行为 | Android 对应实现 |
| --- | --- | --- |
| [Roman2Hangul-IME-Bridge · ee12268420eb08f9f9cb9b4c2dc5e7407e538db3](https://github.com/aetherion-nox/Roman2Hangul-IME-Bridge/commit/ee12268420eb08f9f9cb9b4c2dc5e7407e538db3) | `Roman2Hangul_IME.ahk` 的 `ParseRoman`、`SolveRoman`、三类字母表、计分、分隔符和 Unicode 组字 | `core/Romanizer.java`、`core/Hangul.java`。通过自底向上的动态规划重现最少音节、空声母与收音优先级。 |
| [Roman2Hangul-IME-Bridge · 同一 commit](https://github.com/aetherion-nox/Roman2Hangul-IME-Bridge/commit/ee12268420eb08f9f9cb9b4c2dc5e7407e538db3) | `JamoTable`、`FeedJamo`、`DrainJamo`；回车确认和显式音节边界 | 从同样的字母数据生成最长匹配的独立字母映射，并扩展到 2000 式。Android 用 `InputConnection` 维护并提交组合。 |
| [korean-web-annotator · b02b8391580bdee8e593ccb4ec7140826141c4b6](https://github.com/aetherion-nox/korean-web-annotator/commit/b02b8391580bdee8e593ccb4ec7140826141c4b6) | `python/backend/upstream/scripts/import_dictionary.py`：`LexicalResource.Lexicon.LexicalEntry`、对象／数组兼容、重复 feat、`Lemma`、`Sense`、`WordForm`、`FormRepresentation` | `dict/DictionarySources.java`。用 Android `JsonReader` 流式抽取。独立保存词条记录及义项，源 ZIP 可用于重建。 |
| [korean-web-annotator · 同一 commit](https://github.com/aetherion-nox/korean-web-annotator/commit/b02b8391580bdee8e593ccb4ec7140826141c4b6) | `python/backend/upstream/app/schema.py` 和 `python/browser-support/browser_bridge.py`：词典 DB v1，`import_metadata`、`entries`、`senses`、`word_forms`、`form_representations`，完整性检查，再切换数据库 | `dict/DictionarySources.java`、`DictionaryStore.java`、`DictionaryIndex.java`。DB 以只读方式打开，按 ID 分批读取，源库与派生索引一起随版本切换。 |
| [korean-web-annotator · 同一 commit](https://github.com/aetherion-nox/korean-web-annotator/commit/b02b8391580bdee8e593ccb4ec7140826141c4b6) | `python/backend/mixed_origins.py`：`_align_origin`、`_align_units`、`_align_native_loanword`。汉字逐音节、固有语字面锚定、外来语覆盖正数音节，以及全词唯一对齐 | `core/Origin.java`。保留上述条件，用数组动态规划计数。扩展了简短多词词条的空白处理和可独立对齐的汉字斜杠变体。 |
| [korean-web-annotator · 同一 commit](https://github.com/aetherion-nox/korean-web-annotator/commit/b02b8391580bdee8e593ccb4ec7140826141c4b6) | `python/backend/loanwords.py` 的脚本识别和来源限制，以及 `content.js` 的 `conversionHTML`、`conversionFragment`、`loanwordDisplay` | `core/Origin.java`、`core/Candidate.java`、`ime/RubyView.java`。汉字作主体、谚文在上，外来语谚文作主体、原文在上。Android Canvas 让同一栏候选共享基线。 |

## Android 中新增的逻辑

- Android 服务、系统文件选择器、QWERTY 布局、提交模式以及长按菜单。
- 基于真实词源的反向查询。简繁和拼音读取 [Unicode Unihan 17.0](https://www.unicode.org/Public/17.0.0/ucd/Unihan.zip) 的 `kMandarin`、`kTGHZ2013`、`kXHC1983`、`kHanyuPinlu`、`kHanyuPinyin`、`kTraditionalVariant` 和 `kSimplifiedVariant`。随 APK 提供 Unicode 许可证。
- 韩语活用。优先利用 `활용` 及其 `FormRepresentation` 判断不规则类型，再用本地规则生成常用时态、语体和敬语等形式。
- 词典里的原始 ZIP 或 DB 随索引保留。派生索引抽取输入法所需字段，媒体、译文和例句等附属数据仍在源文件中。

这套实现采用新的 Java 源码。Windows 键盘注入、浏览器 DOM、Kiwi、Pyodide、网页上下文消歧和模型调用无需作为输入法依赖。两个上游分支通过只读检出确认，对应仓库没有提交或发布变更。

## 词组组成部分

参考网页标注器 main 的 [284d809](https://github.com/aetherion-nox/korean-web-annotator/commit/284d80930ecc2fb8189c6b7597a3ab462b8ce116)。词条中的单个 Unicode 标点、空格或 `^` 可用作边界。独立查词缺少整词时，输入法将可严格对齐的部分加入候选，保留完整来源词条，并注明释义属于完整词条。对应的 Java 实现位于 `core/PhraseComponents.java` 和 `dict/DictionaryIndex.java`。
