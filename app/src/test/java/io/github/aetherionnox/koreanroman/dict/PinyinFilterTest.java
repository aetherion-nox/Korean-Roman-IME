package io.github.aetherionnox.koreanroman.dict;

import io.github.aetherionnox.koreanroman.core.FuzzyRules;
import org.junit.Test;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class PinyinFilterTest {
    @Test public void neverRejectsAnIndexedPrefixOrSubstring() {
        for (boolean direct : new boolean[]{false, true}) {
            var filter = new PinyinFilter();
            assertFalse(filter.possible(new FuzzyRules.Needle("jingji", 1, false), direct));
            for (String reading : new String[]{"a", "ha", "zhonghuarenmingongheguo", "jingji",
                    "hanguo", "\uE000gongfu", "gerentaxi\uE000", "xian", "xinxin"}) {
                filter.add(reading, direct);
                for (int left = 0; left < reading.length(); left++) {
                    for (int end = left + 1; end <= reading.length(); end++) {
                        String text = reading.substring(left, end);
                        assertTrue(text, filter.possible(new FuzzyRules.Needle(text, 1, false), direct));
                        if (left == 0)
                            assertTrue(text, filter.possible(new FuzzyRules.Needle(text, 1, true), direct));
                    }
                }
            }
        }
    }
}
