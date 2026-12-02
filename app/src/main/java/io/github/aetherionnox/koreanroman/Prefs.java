package io.github.aetherionnox.koreanroman;

import android.content.Context;
import android.content.SharedPreferences;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Romanizer;

public final class Prefs {
    public static final String KEYBOARD_OFFSET = "keyboard_offset_px";
    public static final String NUMBER_ROW = "keyboard_number_row";
    public static final int DEFAULT_KEYBOARD_OFFSET_PX = 160;
    private static final String LEGACY_KEYBOARD_OFFSET = "keyboard_offset_dp";
    public static final int MAX_KEYBOARD_OFFSET_PX = 240;

    private final SharedPreferences data;
    private final float density;

    public Prefs(Context context) {
        data = context.getSharedPreferences("keyboard_settings", Context.MODE_PRIVATE);
        density = context.getResources().getDisplayMetrics().density;
        // One-time migration for existing installations; subsequent choices persist.
        if (!data.getBoolean("rrDefault202612", false)) {
            data.edit().putString("scheme", Romanizer.Scheme.RR2000.name())
                    .putString("rrCodaMode", Romanizer.CodaMode.DIRECT.name())
                    .putBoolean("rrDefault202612", true).apply();
        } else if ("STRICT".equals(data.getString("rrCodaMode", ""))
                || "PHONETIC".equals(data.getString("rrCodaMode", ""))) {
            data.edit().putString("rrCodaMode", Romanizer.CodaMode.DIRECT.name()).apply();
        }
    }

    public UiLanguage uiLanguage() {
        return value(UiLanguage.KEY, UiLanguage.values(), UiLanguage.SIMPLIFIED);
    }

    public Romanizer.Scheme scheme() {
        return value("scheme", Romanizer.Scheme.values(), Romanizer.Scheme.RR2000);
    }
    public Romanizer.CodaMode codaMode() {
        return value("rrCodaMode", Romanizer.CodaMode.values(),
                Romanizer.CodaMode.fromLegacy(flag("rrSpelling", true), flag("rrSpellingFirst", false)));
    }
    public Candidate.Output output() {
        return flag("mixedHanja", false) ? Candidate.Output.MIXED : Candidate.Output.HANGUL;
    }
    public Conjugator.Style style() {
        return value("style", Conjugator.Style.values(), Conjugator.Style.POLITE);
    }
    public FuzzyConfig.Strength fuzzyStrength() {
        return value("fuzzy.strength", FuzzyConfig.Strength.values(), FuzzyConfig.Strength.BALANCED);
    }

    public FuzzyConfig fuzzyConfig() {
        return FuzzyConfig.snapshot(key -> flag(key, true), fuzzyStrength());
    }

    public boolean flag(String key, boolean fallback) { return data.getBoolean(key, fallback); }
    public void set(String key, boolean value) { data.edit().putBoolean(key, value).apply(); }
    public void set(String key, Enum<?> value) { data.edit().putString(key, value.name()).apply(); }

    public int keyboardOffsetPx() {
        int fallback = data.contains(LEGACY_KEYBOARD_OFFSET)
                ? Math.round(data.getInt(LEGACY_KEYBOARD_OFFSET, 0) * density)
                : DEFAULT_KEYBOARD_OFFSET_PX;
        return clampKeyboardOffsetPx(data.getInt(KEYBOARD_OFFSET, fallback));
    }

    public void setKeyboardOffsetPx(int px) {
        data.edit().putInt(KEYBOARD_OFFSET, clampKeyboardOffsetPx(px)).apply();
    }

    public static int clampKeyboardOffsetPx(int px) {
        return Math.max(0, Math.min(MAX_KEYBOARD_OFFSET_PX, px));
    }

    public void observe(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        data.registerOnSharedPreferenceChangeListener(listener);
    }
    public void stopObserving(SharedPreferences.OnSharedPreferenceChangeListener listener) {
        data.unregisterOnSharedPreferenceChangeListener(listener);
    }

    private <E extends Enum<E>> E value(String key, E[] options, E fallback) {
        String choice = data.getString(key, fallback.name());
        for (E option : options) if (option.name().equals(choice)) return option;
        return fallback;
    }
}
