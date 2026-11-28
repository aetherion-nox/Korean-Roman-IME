package io.github.aetherionnox.koreanroman.dict;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JapaneseReadingsTest {
    @Test public void geminationAndBothLongVowelRulesAreIndependent() {
        assertEquals("kekon", JapaneseReadings.fold("kekkon", 1));
        assertEquals("kekkon", JapaneseReadings.fold("kekkon", 2 | 4));
        assertEquals("ko-hi-", JapaneseReadings.fold("ko-hi-", 1 | 4));
        assertEquals("kohi", JapaneseReadings.fold("ko-hi-", 2));
        assertEquals("toukyou", JapaneseReadings.fold("toukyou", 1 | 2));
        assertEquals("tokyo", JapaneseReadings.fold("toukyou", 4));
        assertEquals("sensee", JapaneseReadings.normalize("SENSĒE"));
        assertEquals("tokyo", JapaneseReadings.normalize("Tōkyō"));
        assertEquals("", JapaneseReadings.normalize("abc/123"));
    }

    @Test public void disablingOneFuzzyChannelDoesNotDisableTheOthers() {
        for (String disabled : new String[]{FuzzyConfig.PINYIN, FuzzyConfig.ENGLISH, FuzzyConfig.JAPANESE}) {
            var settings = FuzzyConfig.snapshot(key -> !key.equals(disabled), FuzzyConfig.Strength.BALANCED);
            assertFalse(settings.enabled(disabled));
            for (String enabled : new String[]{FuzzyConfig.PINYIN, FuzzyConfig.ENGLISH, FuzzyConfig.JAPANESE}) {
                if (!enabled.equals(disabled)) assertTrue(settings.enabled(enabled));
            }
        }
    }
}
