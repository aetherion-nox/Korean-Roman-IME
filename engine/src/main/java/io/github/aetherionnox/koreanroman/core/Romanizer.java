package io.github.aetherionnox.koreanroman.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class Romanizer {
    public enum Scheme { MOE1959, RR2000 }
    public enum CodaMode {
        DIRECT, SPELLING;
        public boolean compatible() { return true; }
        public boolean spellingFirst() { return this == SPELLING; }
        public static CodaMode fromLegacy(boolean compatible, boolean spellingFirst) {
            return compatible && spellingFirst ? SPELLING : DIRECT;
        }
        public static CodaMode parse(String value, CodaMode fallback) {
            if ("STRICT".equals(value) || "PHONETIC".equals(value)) return DIRECT;
            try { return valueOf(value); } catch (IllegalArgumentException | NullPointerException invalid) { return fallback; }
        }
    }

    private static final String[] INITIAL_59 = "g gg n d dd r m b bb s ss _ j jj ch k t p h".split(" ");
    private static final String[] INITIAL_00 = "g kk n d tt r m b pp s ss _ j jj ch k t p h".split(" ");
    private static final String[] VOWEL_59 = "a ae ya yae eo e yeo ye o wa wae oe yo u wo we wi yu eu eui i".split(" ");
    private static final String[] VOWEL_00 = "a ae ya yae eo e yeo ye o wa wae oe yo u wo we wi yu eu ui i".split(" ");
    private static final String[] CODA_59 = "_ g gg gs n nj nh d l lg lm lb ls lt lp lh m b bs s ss ng j ch k t p h".split(" ");
    private static final String[] CODA_00 = "_ k kk n l m p t ng ss".split(" ");
    private static final int[] CODA_00_VALUES = {0, 1, 2, 4, 8, 16, 17, 7, 21, 20};
    private static final String[] CODA_00_FORWARD = "_ k k k n n n t l k m l l l p l m p p t t ng t t k t p t".split(" ");
    private static final String[] ONSET_ORDER_59 = "gg dd bb ss jj ch g n d r m b s j k t p h _".split(" ");
    private static final String[] ONSET_ORDER_00 = "kk tt pp ss jj ch g n d r m b s j k t p h _".split(" ");
    private static final String[] VOWEL_ORDER_59 = "yae yeo eui wae eo eu ae ya yo yu ye oe wi wa wo we a o u i e".split(" ");
    private static final String[] VOWEL_ORDER_00 = "yae yeo wae eo eu ae ya yo yu ye oe wi ui wa wo we a o u i e".split(" ");
    private static final String[] CODA_ORDER_59 = "ng gg gs nj nh lg lm lb ls lt lp lh bs ss ch g n d l m b s j k t p h _".split(" ");
    // RR chapter 3 article 8, with optional ordinary r onset for IME compatibility.
    private static final String[] CODA_00_SPELLING = "_ g kk gs n nj nh d l lg lm lb ls lt lp lh m b bs s ss ng j ch k t p h".split(" ");
    private static final String[] CODA_ORDER_00_SPELLING = "ng kk gs nj nh lg lm lb ls lt lp lh bs ss ch g n d l m b s j k t p h _".split(" ");
    private static final String[] CODA_ORDER_00 = "ng ss kk n l m k t p _".split(" ");

    private record Token(String spelling, int letter) {}
    private record Rules(List<Token> initial, List<Token> vowel, List<Token> coda, List<Token> jamo) {}

    private static final Rules RULES_59 = new Rules(
            inOrder(INITIAL_59, ONSET_ORDER_59, null),
            inOrder(VOWEL_59, VOWEL_ORDER_59, null),
            inOrder(CODA_59, CODA_ORDER_59, null), jamo(INITIAL_59, VOWEL_59));
    private static final Rules RULES_00 = new Rules(
            inOrder(INITIAL_00, ONSET_ORDER_00, null),
            inOrder(VOWEL_00, VOWEL_ORDER_00, null),
            inOrder(CODA_00, CODA_ORDER_00, CODA_00_VALUES), jamo(INITIAL_00, VOWEL_00));

    private static final Rules RULES_00_SPELLING = new Rules(
            spellingOnsets(), RULES_00.vowel,
            inOrder(CODA_00_SPELLING, CODA_ORDER_00_SPELLING, null), RULES_00.jamo);

    // These are IME-only aliases, not changes to official RR transliteration.
    private static final Rules RULES_00_DIRECT = new Rules(
            spellingOnsets(), RULES_00.vowel, directCodas(), RULES_00.jamo);

    private static final Rules RULES_00_SPELLING_ALIASES = new Rules(
            spellingOnsets(), RULES_00.vowel, spellingAliasCodas(), RULES_00.jamo);

    private static List<Token> spellingAliasCodas() {
        List<Token> tokens = new ArrayList<>(RULES_00_SPELLING.coda);
        // Preserve the existing explicit lp = ㄿ spelling; other extra aliases
        // only extend the spelling alphabet, never change an existing mapping.
        tokens.addAll(List.of(new Token("ks", 3), new Token("lk", 9),
                new Token("ld", 13), new Token("ps", 18), new Token("gg", 2)));
        tokens.sort((a, b) -> Integer.compare(b.spelling.length(), a.spelling.length()));
        return tokens;
    }

    private static List<Token> directCodas() {
        var tokens = new java.util.LinkedHashMap<String, Token>();
        for (Token token : RULES_00.coda) tokens.put(token.spelling, token);
        for (Token token : RULES_00_SPELLING.coda) tokens.putIfAbsent(token.spelling, token);
        tokens.put("ks", new Token("ks", 3));   // ㄳ
        tokens.put("lk", new Token("lk", 9));   // ㄺ
        tokens.put("lp", new Token("lp", 11));  // ㄼ; official ㄿ remains available in the menu
        tokens.put("ld", new Token("ld", 13));  // ㄾ
        tokens.put("ps", new Token("ps", 18));  // ㅄ
        tokens.put("gg", new Token("gg", 2));   // ㄲ
        List<Token> ordered = new ArrayList<>(tokens.values());
        ordered.sort((a, b) -> Integer.compare(b.spelling.length(), a.spelling.length()));
        return ordered;
    }

    private static List<Token> spellingOnsets() {
        List<Token> tokens = new ArrayList<>(RULES_00.initial);
        tokens.add(0, new Token("l", 5));
        return tokens;
    }

    private Romanizer() {}

    /** One mechanical reading, keeping the desktop bridge's preference for fewer syllables. */
    public static String compose(String input, Scheme scheme) {
        return compose(input, scheme, true, false);
    }

    /** Keep the old phonetic reading unless spelling is explicitly preferred or required. */
    public static String compose(String input, Scheme scheme, boolean spellingCompatible, boolean spellingFirst) {
        if (scheme == Scheme.MOE1959) return composeWith(input, RULES_59);
        if (!spellingCompatible) return composeWith(input, RULES_00);
        String preferred = composeWith(input, spellingFirst ? RULES_00_SPELLING : RULES_00);
        return preferred.isEmpty()
                ? composeWith(input, spellingFirst ? RULES_00 : RULES_00_SPELLING) : preferred;
    }

    public static String compose(String input, Scheme scheme, CodaMode mode) {
        if (scheme != Scheme.RR2000) return composeWith(input, RULES_59);
        // Both input modes accept compound aliases. Priority still determines
        // how ambiguous ordinary spellings are interpreted.
        if (mode == CodaMode.DIRECT) {
            String phonetic = composeWith(input, RULES_00);
            return phonetic.isEmpty() ? composeWith(input, RULES_00_DIRECT) : phonetic;
        }
        String preferred = compose(input, scheme, true, mode.spellingFirst());
        return preferred.isEmpty() ? composeWith(input, RULES_00_DIRECT) : preferred;
    }

    public static String composeSpelling(String input) {
        return composeWith(input, RULES_00_SPELLING);
    }

    private static String compatibleSpelling(String input) {
        String spelling = composeSpelling(input);
        return spelling.isEmpty() ? composeWith(input, RULES_00_SPELLING_ALIASES) : spelling;
    }

    /** A second mechanical reading, without enumerating combinations of ambiguous syllables. */
    public static List<String> spellingAlternatives(String input, String mechanical) {
        if (mechanical.isEmpty()) return List.of();
        String spelling = composeSpelling(input);
        String phonetic = composeWith(input, RULES_00);
        Set<String> result = new LinkedHashSet<>();
        if (!spelling.isEmpty() && !spelling.equals(mechanical)) result.add(spelling);
        if (!phonetic.isEmpty() && !phonetic.equals(mechanical)) result.add(phonetic);
        return new ArrayList<>(result);
    }

    /** Direct RR candidates, without any dictionary access or cross-syllable product. */
    public static List<String> directCodaAlternatives(String input, String mechanical) {
        if (mechanical.isEmpty()) return List.of();
        Set<String> result = new LinkedHashSet<>(spellingAlternatives(input, mechanical));
        result.addAll(mixedReadings(mechanical, compatibleSpelling(input), 63));
        String phonetic = composeWith(input, RULES_00);
        if (!phonetic.isEmpty()) result.addAll(alternateCodas(phonetic));
        else result.addAll(alternateCodas(mechanical));
        result.remove(mechanical);
        return new ArrayList<>(result);
    }

    // Enumerate only the two explicit readings at each aligned syllable.
    // Keep the whole phonetic/spelling readings first, then progressively mixed readings.
    private static List<String> mixedReadings(String mechanical, String spelling, int limit) {
        if (mechanical.isEmpty() || spelling.isEmpty() || mechanical.equals(spelling)) return List.of();
        Set<String> result = new LinkedHashSet<>();
        result.add(spelling);
        if (mechanical.length() != spelling.length()) return new ArrayList<>(result);
        List<Integer> positions = new ArrayList<>();
        for (int i = 0; i < mechanical.length(); i++) {
            char a = mechanical.charAt(i), b = spelling.charAt(i);
            if (!Hangul.isSyllable(a) || !Hangul.isSyllable(b)
                    || Hangul.initial(a) != Hangul.initial(b) || Hangul.vowel(a) != Hangul.vowel(b))
                return new ArrayList<>(result);
            if (a != b) positions.add(i);
        }
        // Enumerate by number of changed syllables, stopping at the limit.
        // No exponential intermediate list, no integer bit-mask overflow.
        char[] working = mechanical.toCharArray();
        for (int count = 1; count < positions.size() && result.size() < limit; count++)
            collectMixed(working, spelling, positions, 0, count, limit, result);
        return new ArrayList<>(result);
    }

    private static void collectMixed(char[] working, String spelling, List<Integer> positions,
                                     int start, int remaining, int limit, Set<String> result) {
        if (result.size() >= limit) return;
        if (remaining == 0) {
            result.add(new String(working));
            return;
        }
        for (int i = start; i <= positions.size() - remaining && result.size() < limit; i++) {
            int pos = positions.get(i);
            char previous = working[pos];
            working[pos] = spelling.charAt(pos);
            collectMixed(working, spelling, positions, i + 1, remaining - 1, limit, result);
            working[pos] = previous;
        }
    }

    public static List<String> inputAlternatives(String input, String mechanical, CodaMode mode) {
        return switch (mode) {
            // At most eight pure readings (including mechanical), before raw and dictionary.
            // All other homophonic codas stay in the menu.
            case DIRECT -> mixedReadings(mechanical, compatibleSpelling(input), 7);
            case SPELLING -> spellingAlternatives(input, mechanical);
         };
    }

    /**
     * Query the existing mechanical RR index, not the spelling candidate list.
     * Normalize only parsed codas: g/k, b/p, d/t share a key in coda position,
     * while onset letters and the chosen syllable boundaries remain intact.
     */
    public static String canonicalCodaSearchKey(String input) {
        String surface = compose(input, Scheme.RR2000, CodaMode.DIRECT);
        return surface.isEmpty() ? "" : spell(surface, INITIAL_00, VOWEL_00, CODA_00_FORWARD, false);
    }

    /** Equivalent RR and 1959 search keys derived from parsed syllables. */
    public static Set<String> equivalentCodaSearchKeys(String input) {
        String surface = compose(input, Scheme.RR2000, CodaMode.DIRECT);
        if (surface.isEmpty()) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        result.addAll(spellings(surface, Scheme.RR2000));
        result.addAll(spellings(surface, Scheme.MOE1959));
        return result;
    }

    public static List<String> menuCodaAlternatives(String raw, String surface, String mechanical, CodaMode mode) {
        if (mode == CodaMode.DIRECT) {
            Set<String> result = new LinkedHashSet<>(directCodaAlternatives(raw, mechanical));
            result.add(mechanical);
            result.addAll(alternateCodas(surface));
            result.remove(surface);
            result.remove("");
            return new ArrayList<>(result);
        }
        return alternateCodas(surface);
    }

    /** Change one coda at a time; bounded, dictionary-independent, no Cartesian product. */
    public static List<String> alternateCodas(String surface) {
        Set<String> result = new LinkedHashSet<>();
        for (int i = surface.length() - 1; i >= 0; i--) {
            char syllable = surface.charAt(i);
            if (!Hangul.isSyllable(syllable)) continue;
            int tail = Hangul.coda(syllable);
            if (tail == 0) continue;
            for (int other = 1; other < CODA_00_FORWARD.length; other++) {
                if (other == tail || !CODA_00_FORWARD[tail].equals(CODA_00_FORWARD[other])) continue;
                char changed = Hangul.syllable(Hangul.initial(syllable), Hangul.vowel(syllable), other);
                result.add(surface.substring(0, i) + changed + surface.substring(i + 1));
            }
        }
        return new ArrayList<>(result);
    }

    private static String composeWith(String input, Rules rules) {
        String text = input.toLowerCase(Locale.ROOT).replace('\'', '-').replace('’', '-');
        if (text.isEmpty() || text.length() > 160) return "";
        String[] pieces = text.split("-", -1);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < pieces.length; i++) {
            if (i > 0 && i == pieces.length - 1 && pieces[i].isEmpty()) break;
            String best = solve(pieces[i], rules);
            if (best.isEmpty()) return "";
            result.append(best);
        }
        return result.toString();
    }

    private static String solve(String piece, Rules rules) {
        int length = piece.length();
        int[] costs = new int[length + 1];
        int[] next = new int[length];
        char[] output = new char[length];
        Arrays.fill(costs, 0, length, Integer.MAX_VALUE);
        for (int pos = length - 1; pos >= 0; pos--) {
            for (Token onset : rules.initial) {
                if (!piece.startsWith(onset.spelling, pos)) continue;
                int vowelStart = pos + onset.spelling.length();
                for (Token vowel : rules.vowel) {
                    if (!piece.startsWith(vowel.spelling, vowelStart)) continue;
                    int codaStart = vowelStart + vowel.spelling.length();
                    for (Token coda : rules.coda) {
                        if (!piece.startsWith(coda.spelling, codaStart)) continue;
                        int end = codaStart + coda.spelling.length();
                        if (costs[end] == Integer.MAX_VALUE) continue;
                        int cost = 100 + costs[end] + (onset.spelling.isEmpty() && pos > 0 ? 600 : 0)
                                + (coda.spelling.isEmpty() ? 0 : 15);
                        if (cost >= costs[pos]) continue;
                        costs[pos] = cost;
                        next[pos] = end;
                        output[pos] = Hangul.syllable(onset.letter, vowel.letter, coda.letter);
                    }
                }
            }
        }
        if (costs[0] == Integer.MAX_VALUE) return "";
        StringBuilder result = new StringBuilder();
        for (int pos = 0; pos < length; pos = next[pos]) result.append(output[pos]);
        return result.toString();
    }

    /** Greedy standalone letters. An unfinished trailing token is displayed verbatim. */
    public static String standalone(String input, Scheme scheme) {
        List<Token> rules = (scheme == Scheme.MOE1959 ? RULES_59 : RULES_00).jamo;
        String text = input.toLowerCase(Locale.ROOT);
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < text.length();) {
            char ch = text.charAt(i);
            if (ch == '\'' || ch == '’') {
                i++;
                continue;
            }
            Token best = null;
            for (Token token : rules) {
                if (text.startsWith(token.spelling, i)
                        && (best == null || token.spelling.length() > best.spelling.length())) best = token;
            }
            if (best == null) {
                result.append(input.charAt(i++));
            } else {
                result.append((char) best.letter);
                i += best.spelling.length();
            }
        }
        return result.toString();
    }

    /** Exchange a simple consonant between the coda and following onset. */
    public static List<String> alternateBoundaries(String surface) {
        List<String> alternatives = new ArrayList<>();
        for (int i = 1; i < surface.length(); i++) {
            char left = surface.charAt(i - 1);
            char right = surface.charAt(i);
            if (!Hangul.isSyllable(left) || !Hangul.isSyllable(right)) continue;
            int ending = Hangul.coda(left);
            int onset = Hangul.initial(right);
            char newLeft, newRight;
            if (ending == 0 && onset != 11) {
                int moved = Hangul.FINALS.indexOf(Hangul.INITIALS.charAt(onset));
                if (moved <= 0 || onset == 18) continue;
                newLeft = Hangul.syllable(Hangul.initial(left), Hangul.vowel(left), moved);
                newRight = Hangul.syllable(11, Hangul.vowel(right), Hangul.coda(right));
            } else if (ending != 0 && onset == 11) {
                int moved = Hangul.INITIALS.indexOf(Hangul.FINALS.charAt(ending));
                if (moved < 0 || moved == 11 || moved == 18) continue;
                newLeft = Hangul.syllable(Hangul.initial(left), Hangul.vowel(left), 0);
                newRight = Hangul.syllable(moved, Hangul.vowel(right), Hangul.coda(right));
            } else continue;
            alternatives.add(surface.substring(0, i - 1) + newLeft + newRight + surface.substring(i + 1));
        }
        return alternatives;
    }

    /** Search spellings are aliases to the original dictionary spelling, never replacements. */
    public static Set<String> spellings(String word, Scheme scheme) {
        if (scheme == Scheme.MOE1959) return only(spell(word, INITIAL_59, VOWEL_59, CODA_59, false));
        Set<String> result = new LinkedHashSet<>();
        result.add(spell(word, INITIAL_00, VOWEL_00, CODA_00_FORWARD, true));
        result.add(spell(word, INITIAL_00, VOWEL_00, CODA_00_FORWARD, false));
        result.remove("");
        return result;
    }

    static List<List<String>> searchAlphabet(Scheme scheme) {
        boolean rr = scheme == Scheme.RR2000;
        return Arrays.asList(searchTokens(rr ? INITIAL_00 : INITIAL_59),
                searchTokens(rr ? VOWEL_00 : VOWEL_59), searchTokens(rr ? CODA_00_FORWARD : CODA_59));
    }

    private static List<String> searchTokens(String[] spellings) {
        Set<String> result = new LinkedHashSet<>();
        for (String token : spellings) result.add(token.equals("_") ? "" : token);
        return new ArrayList<>(result);
    }

    public static String displaySpelling(String surface, Scheme scheme) {
        StringBuilder reading = new StringBuilder();
        for (String word : surface.split("\\s+")) {
            if (word.isEmpty()) continue;
            String roman = scheme == Scheme.MOE1959
                    ? spell(word, INITIAL_59, VOWEL_59, CODA_59, false)
                    : spell(word, INITIAL_00, VOWEL_00, CODA_00_FORWARD, true);
            if (roman.isEmpty()) return "";
            if (reading.length() != 0) reading.append(' ');
            reading.append(roman);
        }
        return reading.toString();
    }

    /** Display labels indexed by the UTF-16 positions of Hangul syllables in the surface. */
    static String[] displaySyllables(String surface, Scheme scheme) {
        String[] syllables = new String[surface.length()];
        Arrays.fill(syllables, "");
        boolean rr = scheme == Scheme.RR2000;
        spell(surface, rr ? INITIAL_00 : INITIAL_59, rr ? VOWEL_00 : VOWEL_59,
                rr ? CODA_00_FORWARD : CODA_59, rr, syllables);
        return syllables;
    }

    private static Set<String> only(String text) {
        Set<String> set = new LinkedHashSet<>();
        if (!text.isEmpty()) set.add(text);
        return set;
    }

    private static String spell(String word, String[] initial, String[] vowel, String[] coda,
                                boolean pronunciationRules) {
        return spell(word, initial, vowel, coda, pronunciationRules, null);
    }

    private static String spell(String word, String[] initial, String[] vowel, String[] coda,
                                boolean pronunciationRules, String[] syllables) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            char current = word.charAt(i);
            if (Character.isWhitespace(current) || current == '-' || current == '^') continue;
            if (!Hangul.isSyllable(current)) {
                if (syllables == null) return "";
                continue;
            }
            int head = Hangul.initial(current);
            int middle = Hangul.vowel(current);
            int tail = Hangul.coda(current);
            char next = i + 1 < word.length() ? word.charAt(i + 1) : 0;
            int nextHead = Hangul.isSyllable(next) ? Hangul.initial(next) : -1;
            int nextVowel = nextHead >= 0 ? Hangul.vowel(next) : -1;
            boolean rr = initial == INITIAL_00;
            String onset = empty(initial[head]);
            if (rr && head == 5 && i > 0 && Hangul.isSyllable(word.charAt(i - 1))
                    && Hangul.coda(word.charAt(i - 1)) == 8) onset = "l";
            out.append(onset).append(vowel[middle]);
            if (pronunciationRules && nextHead == 11 && nextVowel == 20 && (tail == 7 || tail == 25)) {
                String palatalOnset = tail == 7 ? "j" : "ch";
                String nextEnding = empty(coda[Hangul.coda(next)]);
                out.append(palatalOnset).append(vowel[nextVowel]).append(nextEnding);
                if (syllables != null) {
                    syllables[i] += onset + vowel[middle];
                    syllables[i + 1] = palatalOnset + vowel[nextVowel] + nextEnding;
                }
                i++;
                continue;
            }
            String ending = empty(coda[tail]);
            if (pronunciationRules && (nextHead == 2 || nextHead == 6)) {
                if (ending.equals("k")) ending = "ng";
                if (ending.equals("t")) ending = "n";
                if (ending.equals("p")) ending = "m";
            }
            String nextOnset = "";
            if (pronunciationRules && nextHead == 11) {
                // A following vowel makes these consonants audible as the next onset.
                nextOnset = switch (tail) {
                    case 1 -> "g";
                    case 7 -> "d";
                    case 8 -> "r";
                    case 17 -> "b";
                    case 19 -> "s";
                    case 20 -> "ss";
                    case 22 -> "j";
                    case 23 -> "ch";
                    case 24 -> "k";
                    case 25 -> "t";
                    case 26 -> "p";
                    default -> "";
                };
            }
            out.append(nextOnset.isEmpty() ? ending : nextOnset);
            if (syllables != null) {
                syllables[i] += onset + vowel[middle] + (nextOnset.isEmpty() ? ending : "");
                if (!nextOnset.isEmpty()) syllables[i + 1] = nextOnset;
            }
        }
        return out.toString();
    }

    private static String empty(String spelling) { return spelling.equals("_") ? "" : spelling; }

    private static List<Token> inOrder(String[] byLetter, String[] order, int[] letterValues) {
        List<Token> result = new ArrayList<>();
        List<String> spellings = Arrays.asList(byLetter);
        for (String spelling : order) {
            int index = spellings.indexOf(spelling);
            result.add(new Token(empty(spelling), letterValues == null ? index : letterValues[index]));
        }
        return result;
    }

    private static List<Token> jamo(String[] initials, String[] vowels) {
        List<Token> result = new ArrayList<>();
        for (int i = 0; i < initials.length; i++) {
            if (!initials[i].equals("_")) result.add(new Token(initials[i], Hangul.INITIALS.charAt(i)));
        }
        for (int i = 0; i < vowels.length; i++) result.add(new Token(vowels[i], Hangul.VOWELS.charAt(i)));
        for (int i = 1; i < CODA_59.length; i++) {
            result.add(new Token(CODA_59[i], Hangul.FINALS.charAt(i)));
        }
        // Standalone jamo are position-independent. Explicit aliases are limited
        // to modern legal clusters and tense consonants, never arbitrary joins.
        String[][] aliases = {
                {"ㄳ", "ks"}, {"ㄺ", "rg", "lk", "rk"}, {"ㄻ", "rm"},
                {"ㄼ", "rb"}, {"ㄽ", "rs"}, {"ㄾ", "rt", "ld", "rd"},
                {"ㄿ", "rp"}, {"ㅀ", "rh"}, {"ㅄ", "ps"},
                {"ㄲ", "gg", "kk"}, {"ㄸ", "dd", "tt"}, {"ㅃ", "bb", "pp"}
        };
        for (String[] group : aliases) {
            for (int i = 1; i < group.length; i++) {
                String spelling = group[i];
                int letter = group[0].charAt(0);
                result.removeIf(token -> token.spelling.equals(spelling));
                result.add(new Token(spelling, letter));
            }
        }
        return result;
    }
}
