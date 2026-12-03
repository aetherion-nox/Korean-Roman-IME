# 韓語羅馬字輸入法 · Korean Roman IME

[简体中文](../README.md) · [繁體中文](README.zh-Hant.md) · [English](README.en.md) · [日本語](README.ja.md) · [한국어](README.ko.md)

Korean Roman IME 是 Windows 和 Android 的韓語羅馬字系統輸入法。使用熟悉的拉丁字母 QWERTY 鍵盤鍵入 `hanguk`，在支援的應用程式中直接輸入 **한국**（한글／諺文）。它不是網頁轉寫工具，也不必記住韓文二式鍵盤配置。候選與詞典檢索皆可離線使用。

**下載：** [Windows 11 x64 桌面安裝程式](https://github.com/aetherion-nox/Korean-Roman-IME/releases?q=windows-v)（原生 TSF） · [Android APK](https://github.com/aetherion-nox/Korean-Roman-IME/releases/latest)（Android 7.0 以上）。Windows 安裝與限制見[操作指南](../README.md#windows-11-x64)。

可選帶詞典版或不帶詞典版。後者仍保留日語讀音資料，可搭配自行匯入的韓語詞典。三種聯想與各自的模糊音開關都可獨立設定，預設為開啟。

## 安裝及語言切換

1. 安裝 [APK](https://github.com/aetherion-nox/Korean-Roman-IME/releases/latest)，在應用程式中點「啟用輸入法」，再用「切換輸入法」選取。
2. 在「介面語言 / Language」可選简体中文、繁體中文、English、日本語、한국어。按鍵盤工具列的 **UI** 或長按韓語／英文鍵，也會開啟相同選單。短按韓語／英文鍵可切換輸入模式。
3. 試試 `hanguk`（한국）、`jingji`（경제）、`hatten`（發展／발전）、`computer`（컴퓨터）。

## 詞典及檢索

- GitHub APK 內建網頁標註器 詞典原檔，共 56,555 筆。首次啟用時會在裝置上解壓縮及建立索引，已匯入的詞條可先查詢。安裝包約 168 MiB，解壓縮及索引須額外空間。
- 「匯入或替換詞典」支援國立國語院 JSON ZIP 或解壓縮後的 `hanja_dict.db`。「還原內建詞典」可切回預裝詞典。同簽名覆蓋安裝會保留詞典及設定。
- 拼音、日語羅馬音、外來語拉丁字原文預設開啟，都可各自關閉。對應角標為「拼」、「日」、「外」。
- 日語羅馬音以日語漢字找對應韓語詞，例如 `kekkon` 或模糊輸入 `kekon` 可找結婚（결혼），`tokyo` 可找東京（동경）。促音、片假名長音和平假名長音可獨立設定，結果取決於目前韓語詞典收錄的漢字詞。

## 鍵盤操作

[查看 Android 實際輸入截圖](../README.md#android-实际输入效果)

可選 1959／2000 式、獨立字母模式與嚴格轉寫。「分字」可選不同的諺文音節切法。長按候選可選詞源或活用形式。長按退格連續刪除，按住 **↕** 可拖曳鍵盤。

[資料來源及授權](../README.md#内置数据来源) · [測試](TEST_RESULTS.md)

### 自建詞典

在設定的「詞典」中開啟「自建詞典」。輸入韓語諺文原型與詞源，釋義選填。可搜尋、編輯、刪除詞條，並以系統檔案選擇器匯入或匯出 JSON。兩種安裝包均支援自建詞典，更換或重建主詞典後仍可使用。

詞條沿用既有聯想及模糊比對開關。編輯及匯入時會驗證漢字音與詞源分段，缺少可靠讀音時可在確認警告後儲存。JSON 逐條驗證，略過不合法或完全重複的詞條並回報原因。備份格式範例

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

## 授權條款

本專案自有原始碼採用 [GNU GPL‑3.0（僅第 3 版）](../LICENSE)。第三方元件與詞典資料仍適用各自的授權條款。
