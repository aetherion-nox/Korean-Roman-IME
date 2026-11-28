package io.github.aetherionnox.koreanroman.core;

public final class Hangul {
    private static final int FIRST = 0xAC00;
    public static final String INITIALS = "ㄱㄲㄴㄷㄸㄹㅁㅂㅃㅅㅆㅇㅈㅉㅊㅋㅌㅍㅎ";
    public static final String VOWELS = "ㅏㅐㅑㅒㅓㅔㅕㅖㅗㅘㅙㅚㅛㅜㅝㅞㅟㅠㅡㅢㅣ";
    public static final String FINALS = " ㄱㄲㄳㄴㄵㄶㄷㄹㄺㄻㄼㄽㄾㄿㅀㅁㅂㅄㅅㅆㅇㅈㅊㅋㅌㅍㅎ";

    private Hangul() {}

    public static boolean isSyllable(int c) { return c >= FIRST && c <= 0xD7A3; }
    public static int initial(char c) { return (c - FIRST) / (21 * 28); }
    public static int vowel(char c) { return (c - FIRST) / 28 % 21; }
    public static int coda(char c) { return (c - FIRST) % 28; }

    public static char syllable(int initial, int vowel, int coda) {
        return (char) (FIRST + (initial * 21 + vowel) * 28 + coda);
    }

    public static char withCoda(char c, char coda) {
        return syllable(initial(c), vowel(c), FINALS.indexOf(coda));
    }

    public static char withVowel(char c, char vowel) {
        return syllable(initial(c), VOWELS.indexOf(vowel), coda(c));
    }

    public static char last(String text) { return text.charAt(text.length() - 1); }
    public static String withoutLast(String text) { return text.substring(0, text.length() - 1); }
    public static String replaceLast(String text, char c) { return withoutLast(text) + c; }
    public static char finalLetter(String text) { return FINALS.charAt(coda(last(text))); }
}
