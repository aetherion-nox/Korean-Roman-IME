package io.github.aetherionnox.koreanroman;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.FuzzyRules;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.junit.Test;

import static io.github.aetherionnox.koreanroman.core.FuzzyConfig.Rule.*;
import static org.junit.Assert.*;

public final class FuzzyRulesTest {
    private FuzzyConfig without(String... keys) {
        return FuzzyConfig.snapshot(key -> !java.util.Arrays.asList(keys).contains(key), FuzzyConfig.Strength.BALANCED);
    }

    private boolean pinyin(String raw, String target, int edits, FuzzyConfig config) {
        return FuzzyRules.pinyin(raw, config).stream()
                .anyMatch(needle -> needle.text().equals(target) && needle.edits() == edits);
    }

    @Test public void pinyinUsesSyllablesAndDirectRules() {
        assertTrue(pinyin("zongguo", "zhongguo", 1, FuzzyConfig.DEFAULT));
        assertTrue(pinyin("jinji", "jingji", 1, FuzzyConfig.DEFAULT));
        assertTrue(pinyin("zenzhi", "zhengzhi", 2, FuzzyConfig.DEFAULT));
        assertTrue(pinyin("sinwen", "xinwen", 1, FuzzyConfig.DEFAULT));
        assertTrue(pinyin("zonggu", "zhonggu", 1, FuzzyConfig.DEFAULT));
        assertFalse(pinyin("zongguo", "zhongguo", 1, without(Z_ZH.key())));
        assertFalse(pinyin("jen", "jeng", 1, FuzzyConfig.DEFAULT));
        assertTrue(FuzzyRules.pinyin("zongguo", without(FuzzyConfig.PINYIN)).isEmpty());
    }

    @Test public void englishErrorsHaveSeparateSwitchesAndPrefixCost() {
        for (String[] example : new String[][]{{"computr", "MISSING"}, {"computter", "EXTRA"},
                {"computor", "REPLACE"}, {"compuetr", "SWAP"}}) {
            assertEquals(1, FuzzyRules.englishEdit(example[0], "computer", FuzzyConfig.DEFAULT).distance());
            assertNotEquals(1, FuzzyRules.englishEdit(example[0], "computer",
                    without(FuzzyConfig.PREFIX, FuzzyConfig.Rule.valueOf(example[1]).key())).distance());
        }
        FuzzyRules.Edit prefix = FuzzyRules.englishEdit("compt", "computer", FuzzyConfig.DEFAULT);
        assertEquals(1, prefix.distance());
        assertTrue(prefix.prefix());
        assertTrue(FuzzyRules.englishEdit("compt", "computer", without(FuzzyConfig.PREFIX)).distance() > 1);
        assertEquals(0, FuzzyConfig.Strength.LOOSE.distance(3));
        assertEquals(1, FuzzyConfig.Strength.CONSERVATIVE.distance(18));
        assertEquals(3, FuzzyConfig.Strength.LOOSE.distance(18));
        assertEquals(3, FuzzyConfig.Strength.BALANCED.distance(13));
    }

    @Test public void speechAliasesAndRegionalSpellings() {
        for (String[] pair : new String[][]{{"fon","phone"}, {"foto","photo"}, {"sistem","system"},
                {"teknology","technology"}, {"restoran","restaurant"}, {"kafe","cafe"},
                {"senter","center"}, {"kompyuter","computer"}})
            assertEquals(pair[0], FuzzyRules.englishSound(pair[0], FuzzyConfig.DEFAULT),
                    FuzzyRules.englishSound(pair[1], FuzzyConfig.DEFAULT));
        assertNotEquals(FuzzyRules.englishSound("fon", without(PH_F.key())),
                FuzzyRules.englishSound("phone", without(PH_F.key())));
        assertEquals("colour", FuzzyRules.equivalent("color"));
        assertEquals("program", FuzzyRules.equivalent("programme"));
        assertNull(FuzzyRules.equivalent("colorful"));
    }

    @Test public void koreanRulesUseSyllablePositionsAndProtectTenseLetters() {
        assertTrue(korean("shigan", "sigan", Romanizer.Scheme.RR2000, FuzzyConfig.DEFAULT));
        assertTrue(korean("shigan", "sigan", Romanizer.Scheme.MOE1959, FuzzyConfig.DEFAULT));
        assertFalse(korean("shigan", "sigan", Romanizer.Scheme.RR2000, without(SI_SHI.key())));
        assertTrue(korean("ŏdi", "eodi", Romanizer.Scheme.RR2000, FuzzyConfig.DEFAULT));
        assertFalse(korean("ŏdi", "eodi", Romanizer.Scheme.RR2000, without(EO.key())));
        assertFalse(korean("ggag", "kag", Romanizer.Scheme.MOE1959, FuzzyConfig.DEFAULT));
        assertEquals("ŏdi", FuzzyRules.koreanKey("Ŏdi"));
        assertEquals("깍", Romanizer.compose("ggag", Romanizer.Scheme.MOE1959));
    }

    private boolean korean(String input, String output, Romanizer.Scheme scheme, FuzzyConfig config) {
        return FuzzyRules.korean(input, scheme, config).stream().anyMatch(needle -> needle.text().equals(output));
    }
}
