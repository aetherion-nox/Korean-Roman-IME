package io.github.aetherionnox.koreanroman;

import android.content.Context;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

public enum UiLanguage {
    SIMPLIFIED("简体中文"), TRADITIONAL("繁體中文"), ENGLISH("English"), JAPANESE("日本語"), KOREAN("한국어");

    public static final String KEY = "ui.language";
    public static final String LANGUAGE_NAMES = "简体中文 · 繁體中文 · English · 日本語 · 한국어";
    public final String label;
    private static volatile Map<String, String[]> translations;

    UiLanguage(String label) { this.label = label; }

    public static String text(Context context, String value) {
        UiLanguage language = new Prefs(context).uiLanguage();
        if (language == SIMPLIFIED || value == null || value.isEmpty()) return value;
        Map<String, String[]> labels = translations(context);
        String[] exact = labels.get(value);
        if (exact != null) return exact[language.ordinal() - 1];
        for (String prefix : new String[]{"分字 · ", "输出谚文  ", "输出词源  ", "输出外来语原文  ",
                "谚文及词源  ", "词源及谚文  ", "词源语言  ", "键盘位置 · 上移 ", "Android 输入法 · ",
                "来源词条：", " · 词义属于完整词条：", " · 同形词 "}) {
            if (value.startsWith(prefix) && labels.containsKey(prefix.trim()))
                return translated(language, labels, prefix.trim()) + " " + value.substring(prefix.length());
        }
        if (value.endsWith(" · 活用"))
            return value.substring(0, value.length() - "活用".length()) + translated(language, labels, "活用");
        // Conjugation rows retain the actual Korean form after the label.
        int end = value.lastIndexOf('\n');
        if (end >= 0 && labels.containsKey(value.substring(0, end)))
            return translated(language, labels, value.substring(0, end)) + value.substring(end);
        return value;
    }

    private static String translated(UiLanguage language, Map<String, String[]> labels, String key) {
        String[] values = labels.get(key);
        return values == null ? key : values[language.ordinal() - 1];
    }

    private static Map<String, String[]> translations(Context context) {
        Map<String, String[]> loaded = translations;
        if (loaded != null) return loaded;
        synchronized (UiLanguage.class) {
            if (translations != null) return translations;
            Map<String, String[]> parsed = new LinkedHashMap<>();
            try (var reader = new BufferedReader(new InputStreamReader(
                    context.getAssets().open("ui-languages.tsv"), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] fields = line.split("\t", -1);
                    if (fields.length == 5)
                        parsed.put(fields[0], java.util.Arrays.copyOfRange(fields, 1, fields.length));
                }
            } catch (IOException unavailable) {
                android.util.Log.w("RomanIME", "Could not load UI translations", unavailable);
            }
            translations = parsed;
            return parsed;
        }
    }
}
