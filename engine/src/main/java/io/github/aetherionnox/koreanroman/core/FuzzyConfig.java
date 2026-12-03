package io.github.aetherionnox.koreanroman.core;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Predicate;

public final class FuzzyConfig {
    public static final String MASTER = "fuzzy";
    public static final String PINYIN = "fuzzy.pinyin";
    public static final String ENGLISH = "fuzzy.english";
    public static final String KOREAN = "fuzzy.korean";
    public static final String JAPANESE = "fuzzy.japanese";
    public static final String SPELL = "fuzzy.english.spell";
    public static final String SOUND = "fuzzy.english.sound";
    public static final String EQUIVALENTS = "fuzzy.english.equivalents";
    public static final String PREFIX = "fuzzy.english.prefix";

    public enum Strength {
        CONSERVATIVE, BALANCED, LOOSE;

        public int distance(int length) {
            if (length < 4) return 0;
            int balanced = length <= 6 ? 1 : length <= 12 ? 2 : 3;
            return switch (this) {
                case CONSERVATIVE -> 1;
                case BALANCED -> balanced;
                case LOOSE -> Math.min(3, balanced + 1);
            };
        }
    }

    public enum Rule {
        Z_ZH(PINYIN, "z ↔ zh"), C_CH(PINYIN, "c ↔ ch"), S_SH(PINYIN, "s ↔ sh"),
        N_L(PINYIN, "n ↔ l"), F_H(PINYIN, "f ↔ h"), R_L(PINYIN, "r ↔ l"),
        K_G(PINYIN, "k ↔ g"), S_X(PINYIN, "s ↔ x"),
        AN_ANG(PINYIN, "an ↔ ang"), EN_ENG(PINYIN, "en ↔ eng"), IN_ING(PINYIN, "in ↔ ing"),
        IAN_IANG(PINYIN, "ian ↔ iang"), UAN_UANG(PINYIN, "uan ↔ uang"), U_V(PINYIN, "u ↔ ü"),
        MISSING(SPELL, "字母遗漏"), EXTRA(SPELL, "多余字母"),
        REPLACE(SPELL, "字母替换"), SWAP(SPELL, "相邻字母颠倒"),
        PH_F(SOUND, "ph ↔ f"), CK_K(SOUND, "ck ↔ k"), C_K(SOUND, "c ↔ k"),
        C_S(SOUND, "c ↔ s"), Y_I(SOUND, "y ↔ i"), QU_KW(SOUND, "qu ↔ kw"),
        DOUBLE(SOUND, "双写与单写辅音"), SILENT(SOUND, "不发音字母与弱读省略"),
        EO(KOREAN, "eo ↔ ŏ"), EU(KOREAN, "eu ↔ ŭ"), AE_E(KOREAN, "ae ↔ e"),
        OE_WE(KOREAN, "oe ↔ we"), WAE_WE(KOREAN, "wae ↔ we"),
        G_K(KOREAN, "g ↔ k"), D_T(KOREAN, "d ↔ t"), B_P(KOREAN, "b ↔ p"),
        J_CH(KOREAN, "j ↔ ch"), R_L_KO(KOREAN, "r ↔ l"), SI_SHI(KOREAN, "si ↔ shi"),
        N_NG(KOREAN, "n ↔ ng"),
        JP_GEMINATE(JAPANESE, "促音（っ）"), JP_KATAKANA(JAPANESE, "片假名长音（ー）"),
        JP_HIRAGANA(JAPANESE, "平假名长音");

        public final String group;
        public final String label;

        Rule(String group, String label) {
            this.group = group;
            this.label = label;
        }

        public String key() { return group + "." + name(); }
    }

    private final Map<String, Boolean> settings;
    public final Strength strength;

    private FuzzyConfig(Map<String, Boolean> settings, Strength strength) {
        this.settings = Collections.unmodifiableMap(settings);
        this.strength = strength;
    }

    public static FuzzyConfig snapshot(Predicate<String> enabled, Strength strength) {
        Map<String, Boolean> settings = new LinkedHashMap<>();
        for (String key : new String[]{MASTER, PINYIN, ENGLISH, KOREAN, JAPANESE, SPELL, SOUND, EQUIVALENTS, PREFIX})
            settings.put(key, enabled.test(key));
        for (Rule rule : Rule.values()) settings.put(rule.key(), enabled.test(rule.key()));
        return new FuzzyConfig(settings, strength);
    }

    public boolean enabled(String key) {
        if (!Boolean.TRUE.equals(settings.get(MASTER)) || !Boolean.TRUE.equals(settings.get(key))) return false;
        return !key.startsWith(ENGLISH + ".") || Boolean.TRUE.equals(settings.get(ENGLISH));
    }

    public boolean enabled(Rule rule) {
        return enabled(rule.group) && Boolean.TRUE.equals(settings.get(rule.key()));
    }

    @Override public boolean equals(Object other) {
        return this == other || other instanceof FuzzyConfig config
                && strength == config.strength && settings.equals(config.settings);
    }

    @Override public int hashCode() {
        return 31 * settings.hashCode() + strength.hashCode();
    }

    public static final FuzzyConfig DEFAULT = snapshot(key -> true, Strength.BALANCED);
    public static final FuzzyConfig OFF = snapshot(key -> false, Strength.BALANCED);
}
