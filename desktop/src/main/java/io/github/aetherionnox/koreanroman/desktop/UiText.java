package io.github.aetherionnox.koreanroman.desktop;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.prefs.Preferences;

enum UiText {
    SIMPLIFIED("简体中文", Locale.SIMPLIFIED_CHINESE), TRADITIONAL("繁體中文", Locale.TRADITIONAL_CHINESE),
    ENGLISH("English", Locale.ENGLISH), JAPANESE("日本語", Locale.JAPANESE), KOREAN("한국어", Locale.KOREAN);

    static final String KEY = "ui.language";
    static final String HONORIFIC_MARK = "（敬语）";
    private static final Map<String, String[]> LABELS = load();
    final String name;
    final Locale locale;

    UiText(String name, Locale locale) { this.name = name; this.locale = locale; }
    @Override public String toString() { return name; }

    static UiText selected(Preferences settings) {
        try {
            return valueOf(settings.get(KEY, automatic(Locale.getDefault()).name()));
        } catch (IllegalArgumentException invalid) {
            return automatic(Locale.getDefault());
        }
    }

    static UiText automatic(Locale locale) {
        return switch (locale.getLanguage()) {
            case "zh" -> locale.getScript().equals("Hant") || switch (locale.getCountry()) {
                case "TW", "HK", "MO" -> true;
                default -> false;
            } ? TRADITIONAL : SIMPLIFIED;
            case "ja" -> JAPANESE;
            case "ko" -> KOREAN;
            default -> ENGLISH;
        };
    }

    String text(String key, Object... args) {
        String[] values = LABELS.get(key);
        String translated = values == null ? key : values[ordinal()];
        return args.length == 0 ? translated : String.format(locale, translated, args);
    }

    String error(String message) {
        String prefix = "无法识别按键：";
        return message != null && message.startsWith(prefix)
                ? text("无法识别按键：%s", message.substring(prefix.length())) : text(message);
    }

    String candidateLabel(Engine.Option option) {
        String label = option.label();
        String separator = " · ";
        int split = option.style().isEmpty() ? label.indexOf(separator) : label.lastIndexOf(separator);
        if (split < 0) return text(label);
        String heading = label.substring(0, split);
        boolean honorific = heading.endsWith(HONORIFIC_MARK);
        if (honorific) heading = heading.substring(0, heading.length() - HONORIFIC_MARK.length());
        return text(heading) + (honorific ? text("（敬语）") : "") + label.substring(split);
    }

    private static Map<String, String[]> load() {
        var labels = new HashMap<String, String[]>();
        try (var stream = UiText.class.getResourceAsStream("/ui-languages.tsv")) {
            if (stream == null) throw new IllegalStateException("Missing UI translations");
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] values = line.split("\\t", -1);
                    if (values.length == values().length) labels.put(values[0], values);
                }
            }
        } catch (IOException error) {
            throw new IllegalStateException("Could not load UI translations", error);
        }
        return labels;
    }
}
