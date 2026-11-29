package io.github.aetherionnox.koreanroman.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import static io.github.aetherionnox.koreanroman.core.FuzzyConfig.Rule.*;

public final class FuzzyRules {
    public record Needle(String text, int edits, boolean unfinished) {}
    public record Edit(int distance, boolean prefix) {}
    private record Pair(String a, String b, FuzzyConfig.Rule rule) {
        String alternative(String token) {
            return token.equals(a) ? b : token.equals(b) ? a : null;
        }
    }
    private record Token(String text, int edits, FuzzyConfig.Rule rule) {}
    private record PinyinUnit(String canonical, FuzzyConfig.Rule onset, FuzzyConfig.Rule rhyme) {
        int edits() { return (onset == null ? 0 : 1) + (rhyme == null ? 0 : 1); }
        boolean allowed(FuzzyConfig config) {
            return (onset == null || config.enabled(onset)) && (rhyme == null || config.enabled(rhyme));
        }
    }

    private static final int MAX_NEEDLES = 64;
    private static final int MAX_EDITS = 3;
    private static final int TOO_FAR = 100;
    private static final Pattern LATIN = Pattern.compile("[a-z]+");
    private static final Pattern ROMAN = Pattern.compile("[a-zŏŭ]+");
    private static final String[] PINYIN_ONSETS = "zh ch sh b p m f d t n l g k h j q x r z c s y w".split(" ");
    private static final List<Pair> PINYIN_HEAD = Arrays.asList(
            new Pair("z","zh",Z_ZH), new Pair("c","ch",C_CH), new Pair("s","sh",S_SH),
            new Pair("n","l",N_L), new Pair("f","h",F_H), new Pair("r","l",R_L),
            new Pair("k","g",K_G), new Pair("s","x",S_X));
    private static final List<Pair> PINYIN_TAIL = Arrays.asList(
            new Pair("an","ang",AN_ANG), new Pair("en","eng",EN_ENG), new Pair("in","ing",IN_ING),
            new Pair("ian","iang",IAN_IANG), new Pair("uan","uang",UAN_UANG), new Pair("u","v",U_V));
    private static final List<Pair> KOREAN_CONSONANTS = Arrays.asList(new Pair("g","k",G_K),
            new Pair("d","t",D_T), new Pair("b","p",B_P), new Pair("j","ch",J_CH), new Pair("r","l",R_L_KO));
    private static final List<Pair> KOREAN_VOWELS = Arrays.asList(new Pair("eo","ŏ",EO), new Pair("eu","ŭ",EU),
            new Pair("ae","e",AE_E), new Pair("oe","we",OE_WE), new Pair("wae","we",WAE_WE));
    private static final List<Pair> KOREAN_CODAS = new ArrayList<>(KOREAN_CONSONANTS);
    private static final Map<String, List<PinyinUnit>> PINYIN_UNITS = new LinkedHashMap<>();
    private static final Map<String, String> EQUIVALENTS_BY_WORD = new HashMap<>();
    static {
        KOREAN_CODAS.add(new Pair("n","ng",N_NG));
        for (String[] pair : new String[][]{{"color","colour"}, {"center","centre"}, {"theater","theatre"},
                {"catalog","catalogue"}, {"program","programme"}, {"behavior","behaviour"}}) {
            EQUIVALENTS_BY_WORD.put(pair[0], pair[1]);
            EQUIVALENTS_BY_WORD.put(pair[1], pair[0]);
        }
        for (String syllable : FuzzySyllables.PINYIN.split(" ")) {
            String onset = "";
            for (String prefix : PINYIN_ONSETS) {
                if (syllable.startsWith(prefix) && syllable.length() > prefix.length()) {
                    onset = prefix;
                    break;
                }
            }
            String rhyme = syllable.substring(onset.length());
            for (Token head : variants(onset, PINYIN_HEAD, FuzzyConfig.DEFAULT)) {
                for (Token tail : variants(rhyme, PINYIN_TAIL, FuzzyConfig.DEFAULT)) {
                    PINYIN_UNITS.computeIfAbsent(head.text() + tail.text(), ignored -> new ArrayList<>())
                            .add(new PinyinUnit(syllable, head.rule(), tail.rule()));
                }
            }
        }
    }

    private FuzzyRules() {}

    public static String equivalent(String word) { return EQUIVALENTS_BY_WORD.get(word); }

    private static List<Token> variants(String plain, List<Pair> pairs, FuzzyConfig config) {
        List<Token> result = new ArrayList<>();
        result.add(new Token(plain, 0, null));
        for (Pair pair : pairs) {
            String alternate = pair.alternative(plain);
            if (alternate != null && config.enabled(pair.rule)) result.add(new Token(alternate, 1, pair.rule));
        }
        return result;
    }

    public static List<Needle> pinyin(String input, FuzzyConfig config) {
        if (!config.enabled(FuzzyConfig.PINYIN) || input.length() < 2 || input.length() > 32
                || !LATIN.matcher(input).matches()) return Collections.emptyList();
        var beam = new Beam(input.length());
        for (int start = 0; start < input.length(); start++) {
            if (beam.empty(start)) continue;
            for (int end = start + 1; end <= Math.min(input.length(), start + 6); end++) {
                var units = PINYIN_UNITS.get(input.substring(start, end));
                if (units == null) continue;
                for (PinyinUnit unit : units)
                    if (unit.allowed(config)) beam.extend(start, end, unit.canonical(), unit.edits(), false);
            }

            String unfinished = input.substring(start);
            if (unfinished.length() >= 2 && unfinished.length() < 6) {
                for (var entry : PINYIN_UNITS.entrySet()) {
                    if (entry.getKey().length() <= unfinished.length() || !entry.getKey().startsWith(unfinished)) continue;
                    for (PinyinUnit unit : entry.getValue())
                        if (unit.allowed(config)) beam.extend(start, input.length(), unit.canonical(), unit.edits(), true);
                }
            }
        }
        return beam.finish(input);
    }

    /** Preserve marked vowels so the two opt-in rules control their conversion. */
    public static String koreanKey(String input) {
        String lower = Normalizer.normalize(input.toLowerCase(Locale.ROOT), Normalizer.Form.NFC);
        StringBuilder result = new StringBuilder(lower.length());
        for (int cp : lower.codePoints().toArray()) {
            if (cp == 'ŏ' || cp == 'ŭ') result.appendCodePoint(cp);
            else Normalizer.normalize(new String(Character.toChars(cp)), Normalizer.Form.NFKD)
                    .codePoints().filter(Character::isLetterOrDigit).forEach(result::appendCodePoint);
        }
        return result.toString();
    }

    public static List<Needle> korean(String input, Romanizer.Scheme scheme, FuzzyConfig config) {
        if (!config.enabled(FuzzyConfig.KOREAN) || input.length() < 2 || input.length() > 32
                || !ROMAN.matcher(input).matches()) return Collections.emptyList();
        List<List<String>> alphabet = Romanizer.searchAlphabet(scheme);
        Map<String, List<Token>> heads = inventory(alphabet.get(0), KOREAN_CONSONANTS, config);
        if (config.enabled(SI_SHI)) heads.get("s").add(new Token("sh", 1, SI_SHI));
        Map<String, List<Token>> vowels = inventory(alphabet.get(1), KOREAN_VOWELS, config);
        Map<String, List<Token>> codas = inventory(alphabet.get(2), KOREAN_CODAS, config);
        var beam = new Beam(input.length());
        for (int start = 0; start < input.length(); start++) {
            if (beam.empty(start)) continue;
            for (var head : heads.entrySet()) for (Token h : head.getValue()) {
                if (!matches(input, start, h, true)) continue;
                int vowelStart = start + h.text().length();
                if (h.rule() == SI_SHI && !input.startsWith("i", vowelStart)) continue;
                for (var vowel : vowels.entrySet()) for (Token v : vowel.getValue()) {
                    if (!matches(input, vowelStart, v, false)) continue;
                    int endingStart = vowelStart + v.text().length();
                    for (var coda : codas.entrySet()) for (Token c : coda.getValue()) {
                        if (!matches(input, endingStart, c, true)) continue;
                        beam.extend(start, endingStart + c.text().length(), head.getKey() + vowel.getKey()
                                + coda.getKey(), h.edits() + v.edits() + c.edits(), false);
                    }
                }
            }
        }
        return beam.finish(input);
    }

    private static Map<String, List<Token>> inventory(List<String> alphabet, List<Pair> rules, FuzzyConfig config) {
        Map<String, List<Token>> items = new LinkedHashMap<>();
        for (String token : alphabet) items.put(token, variants(token, rules, config));
        return items;
    }

    private static boolean matches(String input, int offset, Token token, boolean protectTense) {
        if (!input.startsWith(token.text(), offset)) return false;
        if (!protectTense || token.edits() == 0 || token.text().length() != 1) return true;
        char ch = token.text().charAt(0);
        return (offset == 0 || input.charAt(offset - 1) != ch)
                && (offset + 1 == input.length() || input.charAt(offset + 1) != ch);
    }

    private static final class Beam {
        private static final Comparator<Needle> ORDER = Comparator.comparingInt(Needle::edits)
                .thenComparing(Needle::unfinished).thenComparing(Needle::text);
        private final List<Map<String, Needle>> states = new ArrayList<>();

        Beam(int length) {
            for (int i = 0; i <= length; i++) states.add(new LinkedHashMap<>());
            states.get(0).put("", new Needle("", 0, false));
        }

        boolean empty(int index) { return states.get(index).isEmpty(); }

        void extend(int start, int end, String token, int edits, boolean unfinished) {
            Map<String, Needle> target = states.get(end);
            for (Needle prefix : states.get(start).values()) {
                int total = prefix.edits() + edits;
                if (total > MAX_EDITS) continue;
                Needle next = new Needle(prefix.text() + token, total, unfinished);
                Needle old = target.get(next.text());
                if (old != null && ORDER.compare(old, next) <= 0) continue;
                target.put(next.text(), next);
                if (target.size() > MAX_NEEDLES * 2) trim(target);
            }
        }

        private static void trim(Map<String, Needle> target) {
            List<Needle> ordered = new ArrayList<>(target.values());
            ordered.sort(ORDER);
            target.clear();
            for (int i = 0; i < Math.min(MAX_NEEDLES, ordered.size()); i++)
                target.put(ordered.get(i).text(), ordered.get(i));
        }

        List<Needle> finish(String input) {
            Map<String, Needle> complete = states.get(states.size() - 1);
            complete.remove(input);
            complete.values().removeIf(needle -> needle.edits() == 0);
            trim(complete);
            return new ArrayList<>(complete.values());
        }
    }

    public static boolean asciiWord(String text) { return LATIN.matcher(text).matches(); }

    /** Indexed exact probes cover short transpositions that can destroy every bigram. */
    public static Set<String> shortEnglishEdits(String input, FuzzyConfig config) {
        if (input.length() < 4 || input.length() > 6 || !asciiWord(input)) return Collections.emptySet();
        Set<String> variants = new LinkedHashSet<>();
        for (int i = 0; i <= input.length(); i++) {
            String left = input.substring(0, i), right = input.substring(i);
            if (config.enabled(MISSING))
                for (char c = 'a'; c <= 'z'; c++) variants.add(left + c + right);
            if (right.isEmpty()) continue;
            if (config.enabled(EXTRA)) variants.add(left + right.substring(1));
            if (config.enabled(REPLACE))
                for (char c = 'a'; c <= 'z'; c++) variants.add(left + c + right.substring(1));
            if (config.enabled(SWAP) && right.length() >= 2)
                variants.add(left + right.charAt(1) + right.charAt(0) + right.substring(2));
        }
        variants.remove(input);
        return variants;
    }

    public static Edit englishEdit(String input, String target, FuzzyConfig config) {
        int max = config.strength.distance(input.length());
        if (!config.enabled(FuzzyConfig.SPELL) || max == 0 || !asciiWord(input) || !asciiWord(target))
            return new Edit(TOO_FAR, false);
        boolean prefix = config.enabled(FuzzyConfig.PREFIX);
        if (target.length() < input.length() - max || !prefix && target.length() > input.length() + max)
            return new Edit(TOO_FAR, false);
        boolean missing = config.enabled(MISSING), extra = config.enabled(EXTRA);
        boolean replace = config.enabled(REPLACE), swap = config.enabled(SWAP);
        int limit = Math.min(target.length(), input.length() + max);
        int[] before = new int[limit + 1], prior = new int[limit + 1], row = new int[limit + 1];
        for (int j = 1; j <= limit; j++) prior[j] = missing ? j : TOO_FAR;
        for (int i = 1; i <= input.length(); i++) {
            Arrays.fill(row, TOO_FAR);
            row[0] = extra ? i : TOO_FAR;
            for (int j = Math.max(1, i - max); j <= Math.min(limit, i + max); j++) {
                boolean same = input.charAt(i - 1) == target.charAt(j - 1);
                if (same || replace) row[j] = prior[j - 1] + (same ? 0 : 1);
                if (missing) row[j] = Math.min(row[j], row[j - 1] + 1);
                if (extra) row[j] = Math.min(row[j], prior[j] + 1);
                if (swap && i > 1 && j > 1 && input.charAt(i - 2) == target.charAt(j - 1)
                        && input.charAt(i - 1) == target.charAt(j - 2))
                    row[j] = Math.min(row[j], before[j - 2] + 1);
            }
            int[] spare = before;
            before = prior;
            prior = row;
            row = spare;
        }
        int best = target.length() == limit ? prior[limit] : TOO_FAR;
        boolean partial = false;
        if (prefix) {
            for (int j = Math.max(1, input.length() - max); j <= limit && j < target.length(); j++) {
                if (prior[j] < best) {
                    best = prior[j];
                    partial = true;
                }
            }
        }
        return new Edit(best, partial);
    }

    /** Conservative spelling-to-sound folding. Rule-specific comparison is repeated after the index probe. */
    public static String englishSound(String word, FuzzyConfig config) {
        if (!asciiWord(word) || word.length() < 3 || word.length() > 48) return "";
        String sound = word;
        if (config.enabled(PH_F)) sound = sound.replace("ph", "f");
        if (config.enabled(CK_K)) sound = sound.replace("ck", "k");
        if (config.enabled(QU_KW)) sound = sound.replace("qu", "kw");
        if (config.enabled(C_S)) sound = sound.replaceAll("c(?=[eiy])", "s");
        if (config.enabled(C_K)) sound = sound.replace("chn", "kn").replaceAll("c(?=[aou]|$)", "k");
        if (config.enabled(Y_I)) sound = sound.replace("pyu", "pu").replace('y', 'i');
        if (config.enabled(DOUBLE)) sound = sound.replaceAll("([bcdfghjklmnpqrstvwxyz])\\1", "$1");
        if (config.enabled(SILENT)) sound = sound.replaceFirst("^(?:k|g)(?=n)", "")
                .replaceFirst("^w(?=r)", "").replace("au", "o")
                .replaceFirst("(?<=[bcdfghjklmnpqrstvwxyz])e$", "")
                .replaceFirst("(?<=n)t$", "");
        return sound;
    }
}
