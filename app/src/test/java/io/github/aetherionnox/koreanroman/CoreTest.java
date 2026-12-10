package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.Hangul;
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

    @Test public void bareJamoDictionaryHitsStayOutOfOrdinaryCandidates() {
        assertTrue(Hangul.isJamoOnly("ㄲ"));
        assertTrue(Hangul.isJamoOnly("ㄴㄸ"));
        assertFalse(Hangul.isJamoOnly("아"));
        assertFalse(Hangul.isJamoOnly("한국"));
        var hits = List.of(
                new io.github.aetherionnox.koreanroman.dict.DictionaryStore.Hit(
                        Candidate.plain("ㄲ"), true, 0, List.of()),
                new io.github.aetherionnox.koreanroman.dict.DictionaryStore.Hit(
                        Candidate.plain("아"), true, 0, List.of()));
        var rows = io.github.aetherionnox.koreanroman.dict.Candidates.rows("a", "아", hits);
        assertEquals(List.of("아", "a"),
                rows.stream().map(row -> row.candidate().word()).toList());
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

    @Test public void rrSpellingCompatibilityAndCodaAlternatives() {
        assertEquals("부억", Romanizer.compose("bueok", RR));
        assertEquals("부엌", Romanizer.compose("bueok", RR, true, true));
        assertEquals("부억", Romanizer.compose("bueog", RR));
        assertEquals("꽃", Romanizer.compose("kkoch", RR));
        assertEquals("값", Romanizer.compose("gabs", RR));
        assertEquals("닭", Romanizer.compose("dalg", RR));
        assertEquals("않", Romanizer.compose("anh", RR));
        assertEquals("좋다", Romanizer.compose("joh-da", RR));
        assertEquals("앞", Romanizer.compose("ap", RR, true, true));
        assertEquals("압", Romanizer.compose("ab", RR));
        assertEquals("", Romanizer.compose("gabs", RR, false, false));
        assertTrue(Romanizer.spellingAlternatives("bueok", "부억").contains("부엌"));
        assertTrue(Romanizer.alternateCodas("꼳").contains("꽃"));
        assertTrue(Romanizer.alternateCodas("압").contains("앞"));
        assertTrue(Romanizer.alternateCodas("악").contains("앍"));
        assertFalse(Romanizer.alternateCodas("압").contains("앎"));
        String[] codas = "_ g kk gs n nj nh d l lg lm lb ls lt lp lh m b bs s ss ng j ch k t p h".split(" ");
        String[] onsets = "g kk n d tt l m b pp s ss _ j jj ch k t p h".split(" ");
        String[] vowels = "a ae ya yae eo e yeo ye o wa wae oe yo u wo we wi yu eu ui i".split(" ");
        for (int i = 0; i < onsets.length; i++)
            for (int v = 0; v < vowels.length; v++)
                for (int c = 0; c < codas.length; c++) {
                    String key = (i == 11 ? "" : onsets[i]) + vowels[v] + (c == 0 ? "" : codas[c]);
                    assertEquals(key, String.valueOf(Hangul.syllable(i, v, c)), Romanizer.composeSpelling(key));
                }
    }

    @Test public void rrDirectCodaCandidatesWithoutDictionary() {
        String raw = "hanguk";
        String mechanical = Romanizer.compose(raw, RR);
        var variants = Romanizer.menuCodaAlternatives(raw, mechanical, mechanical, Romanizer.CodaMode.DIRECT);
        var rows = io.github.aetherionnox.koreanroman.dict.Candidates.rows(raw, mechanical, List.of(),
                Romanizer.inputAlternatives(raw, mechanical, Romanizer.CodaMode.DIRECT), true);
        assertEquals("한국", rows.get(0).candidate().word());
        assertEquals("한궄", rows.get(1).candidate().word());
        assertEquals("hanguk", rows.get(2).candidate().word());
        assertEquals(3, rows.size());
        for (String key : List.of("hak", "nat", "ap", "hangug", "hanguks")) {
            String base = Romanizer.compose(key, RR, Romanizer.CodaMode.DIRECT);
            var pinned = io.github.aetherionnox.koreanroman.dict.Candidates.rows(key, base, List.of(),
                    Romanizer.inputAlternatives(key, base, Romanizer.CodaMode.DIRECT), true);
            var words = pinned.stream().map(row -> row.candidate().word()).toList();
            var expected = switch (key) {
                case "hak" -> List.of("학", "핰", "hak");
                case "nat" -> List.of("낟", "낱", "nat");
                case "ap" -> List.of("압", "앞", "ap");
                case "hangug" -> List.of("한국", "hangug");
                default -> List.of("한굯", "hanguks");
            };
            assertEquals(key, expected, words);
        }
        assertTrue(variants.contains("한궄"));
        assertTrue(Romanizer.menuCodaAlternatives("hangug", "한국", "한국", Romanizer.CodaMode.DIRECT).contains("한궄"));
        assertTrue(Romanizer.equivalentCodaSearchKeys("hanguk").contains("hangug"));
        assertTrue(Romanizer.equivalentCodaSearchKeys("hangug").contains("hanguk"));
        for (int coda : new int[]{2, 3, 9, 24}) {
            String expected = "한" + Hangul.syllable(Hangul.initial('국'), Hangul.vowel('국'), coda);
            assertTrue(expected, variants.contains(expected));
        }
        assertTrue(Romanizer.menuCodaAlternatives("nat", "낟", "낟", Romanizer.CodaMode.DIRECT).containsAll(
                List.of("낫", "났", "낮", "낯", "낱", "낳")));
        assertTrue(Romanizer.menuCodaAlternatives("ap", "압", "압", Romanizer.CodaMode.DIRECT).containsAll(List.of("앞", "앖")));
        assertEquals(2, Romanizer.CodaMode.values().length);
        assertEquals(Romanizer.CodaMode.DIRECT, Romanizer.CodaMode.parse("STRICT", Romanizer.CodaMode.SPELLING));
        assertEquals(Romanizer.CodaMode.DIRECT, Romanizer.CodaMode.parse("PHONETIC", Romanizer.CodaMode.SPELLING));
        assertEquals(Romanizer.CodaMode.DIRECT, Romanizer.CodaMode.fromLegacy(false, false));
        assertEquals(List.of("한궄"), Romanizer.inputAlternatives("hanguk", "한국", Romanizer.CodaMode.DIRECT));
        assertEquals(Romanizer.CodaMode.DIRECT, Romanizer.CodaMode.fromLegacy(true, false));
    }

    @Test public void rrMixedSyllableReadingsAreBoundedAndDeduplicated() {
        var mode = Romanizer.CodaMode.DIRECT;
        for (String raw : List.of("ap-ak", "ap'ak")) {
            String base = Romanizer.compose(raw, RR, mode);
            assertEquals("압악", base);
            var rows = io.github.aetherionnox.koreanroman.dict.Candidates.rows(raw, base, List.of(),
                    Romanizer.inputAlternatives(raw, base, mode), true);
            assertEquals(List.of("압악", "앞앜", "앞악", "압앜", raw),
                    rows.stream().map(row -> row.candidate().word()).toList());
        }
        String raw = "ap-ak-at";
        String base = Romanizer.compose(raw, RR, mode);
        assertEquals(7, Romanizer.inputAlternatives(raw, base, mode).size());
        assertTrue(Romanizer.inputAlternatives(raw, base, mode).contains("앞악앝"));
        String longRaw = String.join("-", java.util.Collections.nCopies(40, "ak"));
        String longBase = Romanizer.compose(longRaw, RR, mode);
        assertEquals(7, Romanizer.inputAlternatives(longRaw, longBase, mode).size());
        assertTrue(Romanizer.menuCodaAlternatives(longRaw, longBase, longBase, mode).size() <= 63 + 40 * 4);
        assertEquals("압앜", Romanizer.composeSpelling("ab-ak"));
        assertEquals("앞악", Romanizer.composeSpelling("ap-ag"));
        assertTrue(Romanizer.menuCodaAlternatives("ap-ak", "앞앜", "압악", mode).contains("압앜"));
    }

    @Test public void rrCodaDictionaryKeysAreSymmetricButPureReadingsAreNot() {
        var mode = Romanizer.CodaMode.DIRECT;
        for (String raw : List.of("ap-ak", "ab-ak", "ap-ag", "ab-ag"))
            assertEquals(raw, "apak", Romanizer.canonicalCodaSearchKey(raw));
        assertEquals("hak", Romanizer.canonicalCodaSearchKey("hag"));
        assertEquals("nat", Romanizer.canonicalCodaSearchKey("nad"));
        assertEquals("hanguk", Romanizer.canonicalCodaSearchKey("hangug"));
        assertEquals("gaga", Romanizer.canonicalCodaSearchKey("gaga"));
        assertEquals("kaka", Romanizer.canonicalCodaSearchKey("kaka"));
        for (String raw : List.of("ap-ak", "ab-ak", "ap-ag", "ab-ag")) {
            String base = Romanizer.compose(raw, RR, mode);
            var rows = io.github.aetherionnox.koreanroman.dict.Candidates.rows(raw, base, List.of(),
                    Romanizer.inputAlternatives(raw, base, mode), true);
            var expected = switch (raw) {
                case "ap-ak" -> List.of("압악", "앞앜", "앞악", "압앜", raw);
                case "ab-ak" -> List.of("압악", "압앜", raw);
                case "ap-ag" -> List.of("압악", "앞악", raw);
                default -> List.of("압악", raw);
            };
            assertEquals(raw, expected, rows.stream().map(row -> row.candidate().word()).toList());
        }
        String raw = "ap-aks";
        String base = Romanizer.compose(raw, RR, mode);
        assertEquals("압앇", base);
        assertEquals(List.of("앞앇"), Romanizer.inputAlternatives(raw, base, mode));
    }

    @Test public void rrDirectModeAcceptsCompoundCodaAliases() {
        var direct = Romanizer.CodaMode.DIRECT;
        assertEquals("한굯", Romanizer.compose("hanguks", RR, direct));
        assertEquals("한굯", Romanizer.compose("hangugs", RR, direct));
        assertEquals("한굯이", Romanizer.compose("hanguks-i", RR, direct));
        String[][] pairs = {{"gs", "ks"}, {"lg", "lk"}, {"lb", "lp"},
                {"lt", "ld"}, {"bs", "ps"}, {"kk", "gg"}};
        int[] finals = {3, 9, 11, 13, 18, 2};
        for (int i = 0; i < pairs.length; i++) {
            String expected = String.valueOf(Hangul.syllable(0, 0, finals[i]));
            for (String alias : pairs[i])
                assertEquals(alias, expected, Romanizer.compose("ga" + alias, RR, direct));
        }
        assertEquals("각사", Romanizer.compose("gaksa", RR, direct));
        assertEquals("가까", Romanizer.compose("gakka", RR, direct));
        assertEquals("각한굯", Romanizer.compose("gak-hanguks", RR, direct));
        assertEquals("한국", Romanizer.compose("hanguk", RR, direct));
        assertEquals("한국", Romanizer.compose("hangug", RR, direct));
        for (var mode : Romanizer.CodaMode.values()) {
            assertEquals("한굯", Romanizer.compose("hanguks", RR, mode));
            assertEquals("한굯", Romanizer.compose("hangugs", RR, mode));
            assertEquals("닭", Romanizer.compose("dalk", RR, mode));
            assertEquals("값", Romanizer.compose("gaps", RR, mode));
            assertEquals("핥", Romanizer.compose("hald", RR, mode));
            assertEquals("밖", Romanizer.compose("bagg", RR, mode));
            assertEquals(mode == Romanizer.CodaMode.SPELLING ? "갘사" : "각사",
                    Romanizer.compose("gaksa", RR, mode));
            assertEquals("가까", Romanizer.compose("gakka", RR, mode));
        }
        assertEquals("한궄", Romanizer.compose("hanguk", RR, Romanizer.CodaMode.SPELLING));
        assertEquals("밟", Romanizer.compose("balp", RR, direct));
        assertEquals("밢", Romanizer.compose("balp", RR, Romanizer.CodaMode.SPELLING));
        assertEquals("", Romanizer.compose("hanguks", MOE, direct));
        assertTrue(Romanizer.equivalentCodaSearchKeys("hanguks").contains("hangugs"));
        String lp = Romanizer.compose("galp", RR, direct);
        assertTrue(Romanizer.menuCodaAlternatives("galp", lp, lp, direct)
                .contains(String.valueOf(Hangul.syllable(0, 0, 14))));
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
                Romanizer.standalone("gg'dd'bb'ss'jj'o'e'ng'lg'wa'eui", MOE));
        assertEquals("ㄲㄸㅃㅆㅉㅗㅔㅢ", Romanizer.standalone("kk'tt'pp'ss'jj'o'e'ui", RR));
        assertEquals("ㄲㄸㅃ", Romanizer.standalone("gg'dd'bb", RR));
        assertEquals("ㄲㄸㅃ", Romanizer.standalone("kk'tt'pp", MOE));
        assertTrue(Romanizer.alternateBoundaries("하누").contains("한우"));
        assertTrue(Romanizer.alternateBoundaries("한우").contains("하누"));
    }

    @Test public void standaloneClustersUseOnlyLegalModernJamoAndExplicitBoundaries() {
        String[][] cases = {
                {"ㄳ", "gs", "ks"}, {"ㄵ", "nj"}, {"ㄶ", "nh"},
                {"ㄺ", "lg", "rg", "lk", "rk"}, {"ㄻ", "lm", "rm"},
                {"ㄼ", "lb", "rb"}, {"ㄽ", "ls", "rs"},
                {"ㄾ", "lt", "rt", "ld", "rd"}, {"ㄿ", "lp", "rp"},
                {"ㅀ", "lh", "rh"}, {"ㅄ", "bs", "ps"},
                {"ㄲ", "gg", "kk"}, {"ㄸ", "dd", "tt"}, {"ㅃ", "bb", "pp"},
                {"ㄹㅅ", "r's", "l's"}, {"ㅋㅅ", "k's"}, {"ㄹㅋ", "l'k"},
                {"ㄹㅍ", "r'p"}, {"ㅋㅋ", "k'k"}, {"ㄹㄴ", "rn"},
                {"ㄹ-ㅅ", "l-s"}, {"ㅍ-ㅅ", "p-s"}
        };
        for (Romanizer.Scheme scheme : Romanizer.Scheme.values()) {
            for (String[] row : cases) {
                for (int i = 1; i < row.length; i++) {
                    assertEquals(scheme + " " + row[i], row[0], Romanizer.standalone(row[i], scheme));
                }
            }
        }
        assertEquals("한우", Romanizer.compose("han'u", RR));
        assertEquals("하누", Romanizer.compose("ha'nu", RR));
    }

    @Test public void pureHanjaAlignmentKeepsSpacedRunsAndRejectsMismatches() {
        assertEquals(Arrays.asList(new Origin.Segment(1, 3, Origin.Kind.HANJA, "𠀀字"),
                        new Origin.Segment(5, 7, Origin.Kind.HANJA, "文化")),
                Origin.variants(" 한자  문화 ", "𠀀字文化").get(0));
        assertEquals(Arrays.asList(
                        Collections.singletonList(new Origin.Segment(0, 2, Origin.Kind.HANJA, "漢字")),
                        Collections.singletonList(new Origin.Segment(0, 2, Origin.Kind.HANJA, "韓字"))),
                Origin.variants("한자", "漢字/韓字"));
        assertTrue(Origin.variants("한자", "漢").isEmpty());
        assertTrue(Origin.variants("한자", "漢字語").isEmpty());
        assertTrue(Origin.variants("한·자", "漢字").isEmpty());
        assertTrue(Origin.variants(" ", "漢字").isEmpty());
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

    @Test public void derivationalSuffixTagsUseTheirPredicateClass() {
        assertEquals("시킵니다", select(Conjugator.forms("시키다", "XSV",
                Collections.emptyList(), Conjugator.Style.FORMAL, false), "现在形"));
        assertEquals("시켜요", form("시키다", "XSV", "现在形"));
        assertEquals("스러워요", form("스럽다", "XSA", "现在形"));
        assertEquals("스러운", form("스럽다", "XSA", "定语形 · 现在"));
        assertFalse(Conjugator.supports("답니다", "어미"));
    }

    @Test public void tableFormsUseTheEndingSpecificIrregularRules() {
        String[][] rows = {
                {"가다", "동사", "간다", "갔다", "갈 수 있다", "감", "가라"},
                {"배우다", "동사", "배운다", "배웠다", "배울 수 있다", "배움", "배워라"},
                {"읽다", "동사", "읽는다", "읽었다", "읽을 수 있다", "읽음", "읽어라"},
                {"살다", "동사", "산다", "살았다", "살 수 있다", "삶", "살아라"},
                {"하다", "동사", "한다", "했다", "할 수 있다", "함", "해라"},
                {"듣다", "동사", "듣는다", "들었다", "들을 수 있다", "들음", "들어라"},
                {"춥다", "형용사", "춥다", "추웠다", "추울 수 있다", "추움", ""},
                {"짓다", "동사", "짓는다", "지었다", "지을 수 있다", "지음", "지어라"},
                {"모르다", "동사", "모른다", "몰랐다", "모를 수 있다", "모름", "몰라라"},
                {"그렇다", "형용사", "그렇다", "그랬다", "그럴 수 있다", "그럼", ""},
                {"쓰다", "동사", "쓴다", "썼다", "쓸 수 있다", "씀", "써라"}
        };
        String[] labels = {"现在形", "过去形", "可能形", "名词化 · -(으)ㅁ", "命令形"};
        for (String[] row : rows) {
            List<Conjugator.Form> forms = Conjugator.forms(row[0], row[1],
                    Collections.emptyList(), Conjugator.Style.PLAIN, false);
            for (int i = 0; i < labels.length; i++) {
                if (row[i + 2].isEmpty())
                    assertFalse(forms.stream().anyMatch(f -> f.label().equals("命令形")));
                else assertEquals(row[0] + " " + labels[i], row[i + 2], select(forms, labels[i]));
            }
        }
        assertEquals("읽히다", form("읽다", "동사", "被动形"));
        assertEquals("살리다", form("살다", "동사", "使役形 · 派生"));
        assertEquals("그렇게 하다", form("그렇다", "형용사", "使役形 · -게 하다"));
        assertEquals("듣지 마세요", form("듣다", "동사", "禁止形"));
        assertEquals("듣고 있다", form("듣다", "동사", "进行形"));
        assertEquals("추웠던", form("춥다", "형용사", "定语形 · 过去"));
        assertEquals("들으십시다", select(Conjugator.forms("듣다", "동사",
                Collections.emptyList(), Conjugator.Style.FORMAL, false), "共动形"));
    }

    private static String form(String word, String pos, String label, String... attested) {
        return select(Conjugator.forms(word, pos, Arrays.asList(attested), Conjugator.Style.POLITE, false), label);
    }

    @Test public void conjugationStyleAndSubjectHonorificAreIndependent() {
        String[][] rows = {{"가", "가셔"}, {"가요", "가세요"}, {"갑니다", "가십니다"}, {"간다", "가신다"},
                {"가네", "가시네"}, {"가오", "가시오"}, {"가나이다", "가시나이다"}};
        Conjugator.Style[] styles = Conjugator.Style.values();
        for (int i = 0; i < styles.length; i++) {
            for (int h = 0; h < 2; h++) {
                boolean honorific = h == 1;
                var forms = Conjugator.forms("가다", "동사", Collections.emptyList(), styles[i], honorific);
                assertEquals(rows[i][h], select(forms, "现在形"));
                assertEquals(honorific ? "가시고" : "가고", select(forms, "连接形 · -고"));
                assertEquals(honorific ? "가실" : "갈", select(forms, "定语形 · 将来"));
            }
        }
        var politeHonor = Conjugator.forms("가다", "동사", Collections.emptyList(), Conjugator.Style.POLITE, true);
        assertEquals("가셨어요", select(politeHonor, "过去形"));
        assertEquals("가실 거예요", select(politeHonor, "将来形 · -(으)ㄹ 것이다"));
        for (String[] row : new String[][]{{"듣다","동사","들으세요"}, {"짓다","동사","지으세요"},
                {"춥다","형용사","추우세요"}, {"살다","동사","사세요"}, {"모르다","동사","모르세요"},
                {"그렇다","형용사","그러세요"}}) {
            assertEquals(row[2], select(Conjugator.forms(row[0], row[1], Collections.emptyList(),
                    Conjugator.Style.POLITE, true), "现在形"));
        }
    }

    @Test public void questionsCoverEverySpeechStyleAndTense() {
        String[][] rows = {{"가", "갔어"}, {"가요", "갔어요"}, {"갑니까", "갔습니까"},
                {"가느냐", "갔느냐"}, {"가는가", "갔는가"}, {"가오", "갔소"}, {"가나이까", "갔나이까"}};
        for (int i = 0; i < rows.length; i++) {
            var forms = Conjugator.forms("가다", "동사", List.of(), Conjugator.Style.values()[i], false);
            assertEquals(rows[i][0], select(forms, "疑问形"));
            assertEquals(rows[i][1], select(forms, "过去疑问形"));
            assertTrue(forms.stream().anyMatch(f -> f.label().equals("否定疑问形")));
            assertTrue(forms.stream().anyMatch(f -> f.label().equals("将来疑问形")));
            assertFalse(forms.stream().anyMatch(f -> f.text().contains("?")));
        }
        assertEquals("먹습니까", select(Conjugator.forms("먹다", "동사", List.of(), Conjugator.Style.FORMAL, false), "疑问形"));
        assertEquals("삽니까", select(Conjugator.forms("살다", "동사", List.of(), Conjugator.Style.FORMAL, false), "疑问形"));
        assertEquals("사오", select(Conjugator.forms("살다", "동사", List.of(), Conjugator.Style.HAO, false), "现在形"));
        assertEquals("추운가", select(Conjugator.forms("춥다", "형용사", List.of(), Conjugator.Style.HAGE, false), "疑问形"));
        assertEquals("들으십니까", select(Conjugator.forms("듣다", "동사", List.of(), Conjugator.Style.FORMAL, true), "疑问形"));
        assertEquals("먹는구나", select(Conjugator.forms("먹다", "동사", List.of(), Conjugator.Style.PLAIN, false), "感叹形"));
        assertEquals("듣던", select(Conjugator.forms("듣다", "동사", List.of(), Conjugator.Style.PLAIN, false), "定语形 · 回想"));
    }

    @Test public void hasoseoUsesArchaicEndingsWithRegularAndIrregularStems() {
        var style = Conjugator.Style.HASOSEO;
        var normal = Conjugator.forms("하다", "동사", List.of(), style, false);
        assertEquals("하나이다", select(normal, "现在形"));
        assertEquals("하나이까", select(normal, "疑问形"));
        assertEquals("했나이다", select(normal, "过去形"));
        assertEquals("하소서", select(normal, "命令形"));
        assertEquals("하사이다", select(normal, "共动形"));
        assertEquals("하지 마소서", select(normal, "禁止形"));
        assertEquals("할 것이옵나이다", select(normal, "将来形 · -(으)ㄹ 것이다"));

        var honorific = Conjugator.forms("하다", "동사", List.of(), style, true);
        assertEquals("하시나이까", select(honorific, "疑问形"));
        assertEquals("하셨나이다", select(honorific, "过去形"));
        assertEquals("하시소서", select(honorific, "命令形"));
        assertEquals("하실 것이옵나이다", select(honorific, "将来形 · -(으)ㄹ 것이다"));

        for (String[] row : new String[][]{
                {"읽다", "읽으소서", "읽으시소서"}, {"듣다", "들으소서", "들으시소서"},
                {"짓다", "지으소서", "지으시소서"}, {"돕다", "도우소서", "도우시소서"},
                {"살다", "사소서", "사시소서"}, {"모르다", "모르소서", "모르시소서"}}) {
            assertEquals(row[1], select(Conjugator.forms(row[0], "동사", List.of(), style, false), "命令形"));
            assertEquals(row[2], select(Conjugator.forms(row[0], "동사", List.of(), style, true), "命令形"));
        }
        var adjective = Conjugator.forms("건강하다", "형용사", List.of(), style, false);
        assertEquals("건강하소서", select(adjective, "祈愿形"));
        assertFalse(adjective.stream().anyMatch(f -> f.label().equals("共动形")));
        assertEquals("그러소서", select(Conjugator.forms("그렇다", "형용사", List.of(), style, false), "祈愿形"));
    }

    @Test public void markedHeadwordAliasesRespectDictionaryBoundaries() {
        assertEquals("라면", PhraseComponents.edgeHeadword("-라면"));
        assertEquals("라면", PhraseComponents.edgeHeadword("라면·"));
        assertEquals("일산화탄소", PhraseComponents.edgeHeadword("·일산화-탄소^"));
        assertEquals("국", PhraseComponents.edgeHeadword("·국·"));
        assertEquals("", PhraseComponents.edgeHeadword("--라면"));
        assertEquals("", PhraseComponents.edgeHeadword("-라1면"));
        assertEquals("", PhraseComponents.edgeHeadword("-라--면"));
    }

    private static String select(List<Conjugator.Form> forms, String label) {
        return forms.stream().filter(f -> f.label().equals(label)).findFirst().get().text();
    }

    @Test public void dictionaryOriginMarkersDoNotLeakIntoCandidates() {
        for (String marker : List.of("▼", "▲", "◀", "▶", "△", "▽", "◁", "▷", "←", "↑", "→", "↓")) {
            assertEquals("white shirt", candidate("와이셔츠", marker + "white shirt" + marker).origin());
            assertEquals("漢字", candidate("한자", marker + "漢字" + marker).origin());
        }
        assertEquals("white shirt", candidate("와이셔츠", "▼\u00a0white shirt").origin());
        assertEquals("𠀀字", candidate("한자", "▼𠀀字").origin());
        assertEquals("金", candidate("금", "▼金").origin());
        assertEquals(Origin.variants("공부하다", "工夫하다"), Origin.variants("공부하다", "▼工夫하다"));
        assertEquals(2, Origin.variants("한자", "▼漢字/韓字▲").size());
        for (String spelling : List.of("café", "cafe\u0301", "ＡＢＣ", "Œuvre", "ß", "C++", "C#", "AT&T",
                "rock ’n’ roll", "Wi-Fi", "A/B", "A→B", "тройка")) {
            assertEquals(spelling, candidate("테스트", "▼" + spelling + "▲").origin());
        }
        for (String spelling : List.of("café", "café", "ＡＢＣ", "Œuvre", "C++", "C#", "AT&T")) {
            var aligned = Origin.variants("테스트문화", "▼" + spelling + "文化▲");
            assertEquals(spelling, aligned.get(0).get(0).spelling());
            assertEquals("文化", aligned.get(0).get(1).spelling());
        }
        assertTrue(Origin.variants("한자", "▼▲").isEmpty());
        assertTrue(Origin.variants("한자", "▼漢").isEmpty());
        assertTrue(Origin.variants("한자", "▼<漢字>").isEmpty());
    }

    private static Candidate candidate(String word, String raw) {
        return new Candidate(1, 0, word, "", "", "", "", "", "",
                Origin.variants(word, raw).get(0));
    }
}
