package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.PhraseComponents;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

public final class CoreTest {
    private static final Romanizer.Scheme MOE = Romanizer.Scheme.MOE1959;
    private static final Romanizer.Scheme RR = Romanizer.Scheme.RR2000;

    @Test public void allModernSyllablesRoundTripVia1959() {
        for (char c = '가'; c <= '힣'; c++) {
            String word = Character.toString(c);
            String spelling = Romanizer.spellings(word, MOE).iterator().next();
            assertEquals(spelling, word, Romanizer.compose(spelling, MOE));
        }
    }

    @Test public void rrMechanicsAndPronunciationAliasesStaySeparate() {
        assertEquals("한국", Romanizer.compose("hanguk", RR));
        assertEquals("한국", Romanizer.compose("han-gug", MOE));
        assertEquals("한글", Romanizer.compose("hangeul", RR));
        assertEquals("의", Romanizer.compose("ui", RR));
        assertEquals("의", Romanizer.compose("eui", MOE));
        assertEquals("값", Romanizer.compose("gabs", MOE));
        assertEquals("값이", Romanizer.compose("gabs-i", MOE));
        assertEquals("술", Romanizer.compose("sul", RR));
        assertEquals("관리", Romanizer.compose("gwan-ri", RR));
        assertEquals("가치", Romanizer.compose("gachi", RR));
        assertTrue(Romanizer.spellings("같이", RR).contains("gachi"));
        assertTrue(Romanizer.spellings("개인택시", RR).contains("gaeintaeksi"));
        assertTrue(Romanizer.spellings("낫", RR).contains("nat"));
        assertTrue(Romanizer.spellings("낟", RR).contains("nat"));
        assertEquals("", Romanizer.compose("-han", RR));
        assertEquals("", Romanizer.compose("qwerty", RR));
    }

    @Test public void displayRomanizationUsesTheCandidateAndSelectedScheme() {
        assertEquals("gachi", Romanizer.displaySpelling("같이", RR));
        assertEquals("eui", Romanizer.displaySpelling("의", MOE));
        assertEquals("ui", Romanizer.displaySpelling("의", RR));
        assertEquals("gachi han geul", Romanizer.displaySpelling("같이 한 글", RR));
        assertEquals("", Romanizer.displaySpelling("computer", RR));
        assertEquals("keompyuteo", Romanizer.displaySpelling("컴퓨터", RR));
    }

    @Test public void tenseAndStandaloneLetters() {
        assertEquals("까따빠싸짜", Romanizer.compose("gga-dda-bba-ssa-jja", MOE));
        assertEquals("땅", Romanizer.compose("ddang", MOE));
        assertEquals("까따빠싸짜", Romanizer.compose("kka-tta-ppa-ssa-jja", RR));
        assertEquals("ㄲㄸㅃㅆㅉㅗㅔㅇㄺㅘㅢ",
                Romanizer.standalone("gg-dd-bb-ss-jj-o-e-ng-lg-wa-eui", MOE));
        assertEquals("ㄲㄸㅃㅆㅉㅗㅔㅢ", Romanizer.standalone("kk-tt-pp-ss-jj-o-e-ui", RR));
        assertEquals("ㄱㄱㄷㄷㅂㅂ", Romanizer.standalone("gg-dd-bb", RR));
        assertEquals("ㅋㅋㅌㅌㅍㅍ", Romanizer.standalone("kk-tt-pp", MOE));
        assertTrue(Romanizer.alternateBoundaries("하누").contains("한우"));
        assertTrue(Romanizer.alternateBoundaries("한우").contains("하누"));
    }

    @Test public void rubyKeepsDifferentBasesAndProjectsOriginalSpelling() {
        Candidate economy = candidate("경제", "經濟");
        assertEquals(Arrays.asList(ruby("경", "經", "gyeong"), ruby("제", "濟", "je")), economy.ruby("경제", RR));
        assertEquals("경제", economy.output(Candidate.Output.HANGUL));
        assertEquals("經濟", economy.output(Candidate.Output.MIXED));

        Candidate car = candidate("개인택시", "個人taxi");
        assertEquals(Arrays.asList(ruby("개", "個", "gae"), ruby("인", "人", "in"),
                new Candidate.RubyGroup("taxi", Arrays.asList(
                        new Candidate.RubyCell("택", "taek"), new Candidate.RubyCell("시", "si")))),
                car.ruby(car.word(), RR));
        assertEquals("個人taxi", car.origin());
        assertEquals("個人택시", car.output(Candidate.Output.MIXED));
        assertEquals("gas管", candidate("가스관", "gas管").origin());
        assertEquals("치數", candidate("치수", "치數").origin());
        assertEquals("тройка", candidate("트로이카", "тройка").origin());
        assertTrue(Origin.variants("가가가가", "a가b").isEmpty());
        assertTrue(Origin.variants("하나", "漢").isEmpty());
        assertEquals(2, Origin.variants("한자", "漢字/韓字").size());
        assertEquals("工夫합니다", candidate("공부하다", "工夫하다").output("공부합니다", Candidate.Output.MIXED));
        assertEquals(Arrays.asList(ruby("공", "工", "gong"), ruby("부", "夫", "bu"),
                ruby("", "합", "ham"), ruby("", "니", "ni"), ruby("", "다", "da")),
                candidate("공부하다", "工夫하다").ruby("공부합니다", RR));
    }

    @Test public void rubyAlignsPronunciationWithEachSyllable() {
        assertEquals(Arrays.asList(ruby("", "같", "ga"), ruby("", "이", "chi")),
                Candidate.plain("같이").ruby("같이", RR));
        assertEquals(Arrays.asList(ruby("", "한", "han"), ruby("", "국", "gu"), ruby("", "어", "geo")),
                Candidate.plain("한국어").ruby("한국어", RR));
        assertEquals(Arrays.asList(ruby("", "의", "eui"), ruby("", "!", ""), ruby("", "의", "eui")),
                Candidate.plain("의!의").ruby("의!의", MOE));
        assertEquals(Arrays.asList(ruby("한", "漢", "han"), ruby("", " ", ""), ruby("자", "字", "ja")),
                candidate("한 자", "漢 字").ruby("한 자", RR));
        assertEquals(Arrays.asList(ruby("한", "𠀀", "han"), ruby("자", "字", "ja")),
                candidate("한자", "𠀀字").ruby("한자", RR));
    }

    private static Candidate.RubyGroup ruby(String reading, String base, String romanization) {
        return new Candidate.RubyGroup(reading, Collections.singletonList(new Candidate.RubyCell(base, romanization)));
    }

    @Test public void phraseComponentsRequireReliableBoundaries() {
        var hanja = PhraseComponents.extract("일산화^탄소", "一酸化炭素");
        assertEquals(2, hanja.size());
        assertEquals(2, PhraseComponents.extract("일산화-탄소", "一酸化炭素").size());
        assertEquals(2, PhraseComponents.extract("일산화·탄소", "一酸化炭素").size());
        assertTrue(PhraseComponents.extract("일산화--탄소", "一酸化炭素").isEmpty());
        assertTrue(PhraseComponents.extract("일산화1탄소", "一酸化炭素").isEmpty());
        assertEquals("일산화", hanja.get(0).word());
        assertEquals("一酸化", hanja.get(0).segments().get(0).spelling());
        var mixed = PhraseComponents.extract("인터넷^방송", "internet放送");
        assertEquals(2, mixed.size());
        assertEquals("internet", mixed.get(0).segments().get(0).spelling());
        assertEquals("放送", mixed.get(1).segments().get(0).spelling());
        assertTrue(PhraseComponents.extract("아이스^크림", "icecream").isEmpty());
        assertEquals(2, PhraseComponents.extract("아이스^크림", "ice cream").size());
    }

    @Test public void conjugationUsesActualAttestationForHomonyms() {
        assertEquals("물어요", form("묻다", "동사", "现在形", "물어"));
        assertEquals("묻어요", form("묻다", "동사", "现在形", "묻어"));
        assertEquals("들어요", form("듣다", "동사", "现在形"));
        assertEquals("들으면", form("듣다", "동사", "条件形"));
        assertEquals("추워요", form("춥다", "형용사", "现在形"));
        assertEquals("추운", form("춥다", "형용사", "定语形 · 现在"));
        assertEquals("도와요", form("돕다", "동사", "现在形"));
        assertEquals("지어요", form("짓다", "동사", "现在形"));
        assertEquals("지으면", form("짓다", "동사", "条件形"));
        assertEquals("몰라요", form("모르다", "동사", "现在形"));
        assertEquals("푸르러요", form("푸르다", "형용사", "现在形"));
        assertEquals("그래요", form("그렇다", "형용사", "现在形"));
        assertEquals("어때요", form("어떻다", "형용사", "现在形"));
        assertEquals("써요", form("쓰다", "동사", "现在形"));
        assertEquals("마셔요", form("마시다", "동사", "现在形"));
        assertEquals("공부하지 않았어요", form("공부하다", "동사", "过去否定形"));
        assertEquals("공부했어요", form("공부하다", "동사", "过去形"));
        assertEquals("들으세요", form("듣다", "동사", "命令形"));
        assertEquals("사는", form("살다", "동사", "定语形 · 现在"));
        assertEquals("공부합니다", select(Conjugator.forms("공부하다", "동사",
                Collections.emptyList(), Conjugator.Style.FORMAL, false), "现在形"));
        assertEquals("들으십니다", select(Conjugator.forms("듣다", "동사",
                Collections.emptyList(), Conjugator.Style.FORMAL, true), "现在形"));
        assertFalse(Conjugator.supports("바다", "명사"));
        assertFalse(Conjugator.forms("춥다", "형용사", Collections.emptyList(),
                Conjugator.Style.FORMAL, false).stream().anyMatch(f -> f.label().equals("共动形")));
    }

    private static String form(String word, String pos, String label, String... attested) {
        return select(Conjugator.forms(word, pos, Arrays.asList(attested), Conjugator.Style.POLITE, false), label);
    }

    private static String select(List<Conjugator.Form> forms, String label) {
        return forms.stream().filter(f -> f.label().equals(label)).findFirst().get().text();
    }

    private static Candidate candidate(String word, String raw) {
        return new Candidate(1, 0, word, "", "", "", "", "", "",
                Origin.variants(word, raw).get(0));
    }
}
