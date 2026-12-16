package io.github.aetherionnox.koreanroman.dict;

import android.app.Application;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class IndexProgressTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    @Test public void spellingAndInflectionsReportTheirOwnProgress() throws Exception {
        Path home = storage.newFolder().toPath();
        Path repo = Path.of(System.getProperty("ime.root"));
        var context = new Application(home, repo.resolve("app/src/main/assets"));
        var index = home.resolve("index.db").toFile();
        var source = repo.resolve("app/src/androidTest/assets/dictionary-test.zip").toFile();
        DictionaryIndex.build(index, source, true, "test", new Pinyin(context), (stage, rows, percent) -> {}, null);

        try (var preview = new DictionaryIndex(index, new Pinyin(context))) {
            assertTrue(preview.spellingPending());
            assertPinyin(preview, "jingji", "經濟", true);
        }

        List<Integer> spelling = new ArrayList<>();
        DictionaryIndex.buildSpelling(index, new Pinyin(context), (stage, rows, percent) -> spelling.add(percent));
        assertEquals(-1, spelling.get(0).intValue());
        assertEquals(100, spelling.get(spelling.size() - 1).intValue());

        List<Integer> inflections = new ArrayList<>();
        DictionaryIndex.buildInflections(index, (stage, rows, percent) -> {
            inflections.add(percent);
            if (percent == 100) assertTrue(rows > 0);
        });
        assertEquals(List.of(-1, 0, 100), inflections);
        try (var ready = new DictionaryIndex(index, new Pinyin(context))) {
            java.util.Map<String, List<DictionaryIndex.Match>> before = new java.util.LinkedHashMap<>();
            for (String needle : List.of("a","h","s","han","jingji","gongfu","chongyao","yinxing","ingji","가")) {
                before.put(needle, ready.search(needle, Romanizer.Scheme.RR2000, true, true, true, false,
                        FuzzyConfig.DEFAULT, null, null));
            }
            ready.prepareShortIndex(index, context);
            for (var e : before.entrySet()) assertEquals(e.getKey(), e.getValue(), ready.search(e.getKey(),
                    Romanizer.Scheme.RR2000, true, true, true, false, FuzzyConfig.DEFAULT, null, null));
            try (var reopened = new DictionaryIndex(index, new Pinyin(context))) {
                reopened.prepareShortIndex(index, context);
                for (var e : before.entrySet()) assertEquals(e.getKey(), e.getValue(), reopened.search(e.getKey(),
                        Romanizer.Scheme.RR2000, true, true, true, false, FuzzyConfig.DEFAULT, null, null));
            }
            assertFalse(ready.spellingPending());
            assertFalse(ready.inflectionsPending());
            assertPinyin(ready, "jingji", "經濟", true);
            assertPinyin(ready, "ingji", "經濟", false);
            assertPinyin(ready, "chongyao", "重要", true);
            assertPinyin(ready, "yinxing", "銀杏", true);
            assertPinyin(ready, "gerentaxi", "個人taxi", true);
            assertPinyin(ready, "gongfu", "工夫하다", false);
            assertTrue(ready.search("经济", Romanizer.Scheme.RR2000, false, true, false, true,
                    FuzzyConfig.OFF, null, null).stream().anyMatch(hit -> hit.candidate().origin().equals("經濟")));
            assertTrue(ready.searchFuzzy("jinji", Romanizer.Scheme.RR2000, false, true, false,
                    FuzzyConfig.DEFAULT, List.of(), null, null).stream().anyMatch(hit ->
                    hit.candidate().origin().equals("經濟") && hit.badges() == DictionaryStore.PINYIN_BADGE));
        }
    }

    private static void assertPinyin(DictionaryIndex index, String input, String origin, boolean exact) {
        assertTrue(input + " → " + origin, index.search(input, Romanizer.Scheme.RR2000, false,
                true, false, exact, FuzzyConfig.OFF, null, null).stream().anyMatch(hit ->
                hit.candidate().origin().equals(origin) && hit.badges() == DictionaryStore.PINYIN_BADGE
                        && hit.exact() == exact));
    }
}
