package io.github.aetherionnox.koreanroman.ime;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public final class CompletedCandidateLookupsTest {
    private static CompletedCandidateLookups.Key key(String input, FuzzyConfig fuzzy) {
        return new CompletedCandidateLookups.Key(input, Romanizer.Scheme.RR2000, true, true, true, true, fuzzy, true);
    }
    private static DictionaryStore.State ready(long revision) {
        return new DictionaryStore.State("fixture", 64, "", 0, "", revision, 100, false);
    }
    private static DictionaryStore.Hit hit(String word) {
        return new DictionaryStore.Hit(Candidate.plain(word), true, 0, List.of());
    }

    @Test public void reusesOnlyIdenticalInputsAndSettingsAndKeepsOriginalOrder() {
        var cache = new CompletedCandidateLookups();
        var key = key("hanguk", FuzzyConfig.DEFAULT);
        var rows = new ArrayList<>(List.of(hit("한국"), hit("한굳")));
        cache.put(key, 5, ready(5), false, rows);
        rows.clear();
        assertEquals(List.of(hit("한국"), hit("한굳")), cache.get(key, 5, ready(5), false));
        assertNull(cache.get(key("han", FuzzyConfig.DEFAULT), 5, ready(5), false));
        assertNull(cache.get(key("hanguk", FuzzyConfig.OFF), 5, ready(5), false));
        assertNull(cache.get(new CompletedCandidateLookups.Key("hanguk", Romanizer.Scheme.MOE1959,
                true, true, true, true, FuzzyConfig.DEFAULT, true), 5, ready(5), false));
        assertNull(cache.get(new CompletedCandidateLookups.Key("hanguk", Romanizer.Scheme.RR2000,
                true, true, true, false, FuzzyConfig.DEFAULT, true), 5, ready(5), false));
    }

    @Test public void rejectsPartialAndOutdatedResultsEvenForSameText() {
        var cache = new CompletedCandidateLookups();
        var key = key("a", FuzzyConfig.DEFAULT);
        cache.put(key, 3, ready(3), false, List.of(hit("아")));
        assertNull(cache.get(key, 3, ready(3), true));
        var preview = new DictionaryStore.State("fixture", 20, "", 20, "", 3, 80, true);
        cache.put(key, 3, preview, false, List.of(hit("아")));
        assertNull(cache.get(key, 3, ready(3), false));
        cache.put(key, 3, ready(4), false, List.of(hit("아")));
        assertNull(cache.get(key, 4, ready(4), false));
    }

    @Test public void cachesEmptyCompletedQueriesAndEvictsLeastRecentlyUsed() {
        var cache = new CompletedCandidateLookups();
        cache.put(key("ha", FuzzyConfig.DEFAULT), 3, ready(3), false, List.of(hit("하")));
        for (int i = 0; i < 192; i++) cache.put(key("input" + i, FuzzyConfig.DEFAULT), 3, ready(3), false, List.of());
        assertEquals(List.of(), cache.get(key("input0", FuzzyConfig.DEFAULT), 3, ready(3), false));
        cache.put(key("last", FuzzyConfig.DEFAULT), 3, ready(3), false, List.of());
        assertEquals(List.of(hit("하")), cache.get(key("ha", FuzzyConfig.DEFAULT), 3, ready(3), false));
        assertNull(cache.get(key("input1", FuzzyConfig.DEFAULT), 3, ready(3), false));
        assertEquals(List.of(), cache.get(key("input0", FuzzyConfig.DEFAULT), 3, ready(3), false));
    }

    @Test public void initialsSurviveEveryPairAndSettingsNeverAlias() {
        var cache = new CompletedCandidateLookups();
        for (char a = 'a'; a <= 'z'; a++) {
            String first = "" + a;
            cache.put(key(first, FuzzyConfig.DEFAULT), 6, ready(6), false, List.of(hit(first)));
            for (char b = 'a'; b <= 'z'; b++) {
                String pair = first + b;
                cache.put(key(pair, FuzzyConfig.DEFAULT), 6, ready(6), false, List.of(hit(pair)));
            }
        }
        for (char a = 'a'; a <= 'z'; a++) {
            String first = "" + a;
            assertEquals(List.of(hit(first)), cache.get(key(first, FuzzyConfig.DEFAULT), 6, ready(6), false));
            for (char b = 'a'; b <= 'z'; b++) {
                String pair = first + b;
                var result = cache.get(key(pair, FuzzyConfig.DEFAULT), 6, ready(6), false);
                if (result != null || Runtime.getRuntime().maxMemory() >= (384L << 20))
                    assertEquals(List.of(hit(pair)), result);
            }
        }
        cache.put(key("aa", FuzzyConfig.OFF), 6, ready(6), false, List.of());
        assertNull(cache.get(key("aa", FuzzyConfig.DEFAULT), 6, ready(6), false));
        assertNull(cache.get(key("a", FuzzyConfig.DEFAULT), 7, ready(7), false));
    }
}
