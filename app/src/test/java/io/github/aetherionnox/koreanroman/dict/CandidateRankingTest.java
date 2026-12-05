package io.github.aetherionnox.koreanroman.dict;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Origin;
import org.junit.Test;

import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class CandidateRankingTest {
    private static Candidate word(long id, String hangul, String origin, Origin.Kind kind) {
        return new Candidate(id, 0, hangul, "", "", "", "", "", "",
                List.of(new Origin.Segment(0, hangul.length(), kind, origin)));
    }

    private static DictionaryIndex.Quality match(int tier, int position) {
        return new DictionaryIndex.Quality(tier, position);
    }

    @Test public void completeMatchBeatsShorterPartsForEveryInputChannel() {
        for (var source : List.of(DictionaryIndex.Source.RR2000, DictionaryIndex.Source.MOE1959,
                DictionaryIndex.Source.PINYIN, DictionaryIndex.Source.LOAN, DictionaryIndex.Source.JAPANESE)) {
            var ranked = new DictionaryIndex.RankedMatches(8, Collections.emptySet());
            ranked.add(Candidate.plain("악"), 1, match(0, 2), source);
            ranked.add(Candidate.plain("앱"), 1, match(0, 1), source);
            ranked.add(Candidate.plain("컴퓨터"), 3, match(0, 0), source);
            ranked.add(Candidate.plain("아"), 1, match(1, 0), source);
            assertEquals(source.name(), List.of("컴퓨터", "앱", "악", "아"),
                    ranked.matches().stream().map(m -> m.candidate().word()).toList());
        }
    }

    @Test public void sameReadingIsGroupedWithinAMatchBandBeforeOriginOrder() {
        var ranked = new DictionaryIndex.RankedMatches(8, Collections.emptySet());
        var source = DictionaryIndex.Source.RR2000;
        ranked.add(word(4, "암", "癌", Origin.Kind.HANJA), 1, match(0, 1), source);
        ranked.add(word(3, "안", "案", Origin.Kind.HANJA), 1, match(0, 1), source);
        ranked.add(word(1, "암", "巖", Origin.Kind.HANJA), 1, match(0, 1), source);
        ranked.add(word(2, "암", "庵", Origin.Kind.HANJA), 1, match(0, 1), source);
        ranked.add(word(5, "암", "菴", Origin.Kind.HANJA), 1, match(1, 0), source);
        assertEquals(List.of("案", "巖", "庵", "癌", "菴"),
                ranked.matches().stream().map(m -> m.candidate().origin()).toList());
    }
    @Test public void partialMatchesStillPreferShorterWordsInTheSameTier() {
        var ranked = new DictionaryIndex.RankedMatches(8, Collections.emptySet());
        var source = DictionaryIndex.Source.LOAN;
        ranked.add(Candidate.plain("컴퓨터"), 3, match(0, 1), source);
        ranked.add(Candidate.plain("앱"), 1, match(0, 2), source);
        assertEquals(List.of("앱", "컴퓨터"),
                ranked.matches().stream().map(m -> m.candidate().word()).toList());
    }

    @Test public void boundedIndexDoesNotPruneAnExactMatchBecauseItIsLonger() {
        var ranked = new DictionaryIndex.RankedMatches(2, Collections.emptySet());
        var source = DictionaryIndex.Source.PINYIN;
        ranked.add(Candidate.plain("안"), 1, match(0, 1), source);
        ranked.add(Candidate.plain("암"), 1, match(0, 1), source);
        assertTrue(ranked.canPlace("컴퓨터", 3, 0, 0));
        assertFalse(ranked.canPlace("컴퓨터", 3, 0, 1));
        ranked.add(Candidate.plain("컴퓨터"), 3, match(0, 0), source);
        assertEquals(List.of("컴퓨터", "안"), ranked.matches().stream().map(m -> m.candidate().word()).toList());
    }
}
