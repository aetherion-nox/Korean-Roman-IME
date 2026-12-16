package io.github.aetherionnox.koreanroman.dict;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class JapaneseReadingsTest {
    @Test public void utf8RowsCrossPagesAndSupportBackwardsSeeks() throws Exception {
        java.io.File input = java.io.File.createTempFile("ime-read", ".tsv");
        try {
            String first = "aa\t" + "a".repeat(4092) + "漢字";
            String data = first + "\r\nbb\t漢\nbbb\t字\ncc\t靴";
            try (var out = new java.io.FileOutputStream(input)) {
                out.write(data.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            try (var cursor = new JapaneseReadings.ReadingCursor(input)) {
                assertEquals(first, cursor.readLine());
                long second = cursor.getFilePointer();
                assertEquals("bb\t漢", cursor.readLine());
                assertEquals("bbb\t字", cursor.readLine());
                assertEquals("cc\t靴", cursor.readLine());
                assertEquals(null, cursor.readLine());
                cursor.seek(second);
                assertEquals("bb\t漢", cursor.readLine());
                cursor.seek(0);
                assertEquals(first, cursor.readLine());
            }
            JapaneseReadings readings = new JapaneseReadings(input, input);
            assertEquals(java.util.Map.of("漢", 0), readings.find("bb", false, true, FuzzyConfig.OFF, null));
            assertEquals(java.util.Map.of("漢", 0, "字", 1), readings.find("bb", false, false, FuzzyConfig.OFF, null));
            assertEquals(java.util.Map.of("靴", 0), readings.find("cc", false, true, FuzzyConfig.OFF, null));
        } finally {
            input.delete();
        }
    }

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


    @Test public void acceptsKunreiAndNihonAliasesThroughExactLookup() throws Exception {
        java.io.File exact = java.io.File.createTempFile("readings", ".tsv");
        java.io.File folded = java.io.File.createTempFile("readings-folded", ".tsv");
        try {
            try (java.io.OutputStream out = new java.io.FileOutputStream(exact)) {
                out.write(("fuji\t富士\nritchi\t立地\nshichigatsu\t七月\n"
                        + "takken\t宅建\ntsuugaku\t通學\n").getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            JapaneseReadings readings = new JapaneseReadings(exact, folded);
            assertEquals(Integer.valueOf(0), readings.find("sitigatu", false, true,
                    FuzzyConfig.OFF, null).get("七月"));
            assertEquals(Integer.valueOf(1), readings.find("tuu", false, false,
                    FuzzyConfig.OFF, null).get("通學"));
            assertEquals(Integer.valueOf(0), readings.find("ritti", false, true,
                    FuzzyConfig.OFF, null).get("立地"));
            assertEquals(Integer.valueOf(0), readings.find("huzi", false, true,
                    FuzzyConfig.OFF, null).get("富士"));
            assertFalse(readings.find("taken", false, false,
                    FuzzyConfig.OFF, null).containsKey("宅建"));
        } finally {
            exact.delete();
            folded.delete();
        }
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
