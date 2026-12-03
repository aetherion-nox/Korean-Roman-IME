package io.github.aetherionnox.koreanroman.desktop;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import java.util.prefs.Preferences;

final class FuzzyPreferences {
    static final String STRENGTH = "fuzzy.strength";
    private FuzzyPreferences() {}

    static FuzzyConfig.Strength strength(Preferences preferences) {
        try {
            return FuzzyConfig.Strength.valueOf(preferences.get(STRENGTH, FuzzyConfig.Strength.BALANCED.name()));
        } catch (IllegalArgumentException invalid) {
            return FuzzyConfig.Strength.BALANCED;
        }
    }

    static FuzzyConfig read(Preferences preferences) {
        if (!preferences.getBoolean(FuzzyConfig.MASTER, true)) return FuzzyConfig.OFF;
        return FuzzyConfig.snapshot(key -> preferences.getBoolean(key, true), strength(preferences));
    }
}
