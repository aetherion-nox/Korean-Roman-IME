package io.github.aetherionnox.koreanroman.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Conservative projections of explicitly separated dictionary headwords. */
public final class PhraseComponents {
    public record Component(String word, List<Origin.Segment> segments) {}
    private PhraseComponents() {}

    public static List<Component> extract(String title, String origin) {
        if (title == null || origin == null || title.length() > 22) return Collections.emptyList();
        List<String> words = new ArrayList<>(4);
        int startWord = 0;
        for (int i = 0; i < title.length();) {
            int cp = title.codePointAt(i);
            int next = i + Character.charCount(cp);
            if (!Hangul.isSyllable(cp)) {
                if (!separator(cp) || i == startWord || words.size() == 3)
                    return Collections.emptyList();
                words.add(title.substring(startWord, i));
                startWord = next;
            }
            i = next;
        }
        if (words.isEmpty() || startWord == title.length()) return Collections.emptyList();
        words.add(title.substring(startWord));
        StringBuilder joined = new StringBuilder();
        for (String word : words) joined.append(word);
        String surface = joined.toString();
        if (surface.length() > 16) return Collections.emptyList();
        if (origin.codePoints().anyMatch(cp -> cp < 32 || cp == 127 || cp == '<' || cp == '>'))
            return Collections.emptyList();
        String[] chunks = origin.trim().split("\\s+");
        if (chunks.length == words.size()) {
            List<Component> result = new ArrayList<>();
            for (int i = 0; i < words.size(); i++) {
                if (words.get(i).equals(chunks[i])) {
                    result.add(new Component(words.get(i), Collections.emptyList()));
                    continue;
                }
                List<List<Origin.Segment>> variants = Origin.variants(words.get(i), chunks[i]);
                if (variants.size() != 1) break;
                result.add(new Component(words.get(i), variants.get(0)));
            }
            if (result.size() == words.size()) return result;
        }
        if (origin.codePoints().noneMatch(cp -> Origin.isHanja(cp) || Hangul.isSyllable(cp))) return Collections.emptyList();
        List<List<Origin.Segment>> variants = Origin.variants(surface, origin);
        if (variants.size() != 1) return Collections.emptyList();
        List<Component> result = new ArrayList<>();
        int start = 0;
        for (String word : words) {
            int end = start + word.length();
            List<Origin.Segment> pieces = new ArrayList<>();
            for (Origin.Segment segment : variants.get(0)) {
                int a = Math.max(start, segment.start()), b = Math.min(end, segment.end());
                if (a >= b) continue;
                String spelling = segment.spelling();
                if (segment.kind() == Origin.Kind.LOAN) {
                    if (a != segment.start() || b != segment.end()) return Collections.emptyList();
                } else {
                    int from = spelling.offsetByCodePoints(0, a - segment.start());
                    int to = spelling.offsetByCodePoints(from, b - a);
                    spelling = spelling.substring(from, to);
                }
                pieces.add(new Origin.Segment(a - start, b - start, segment.kind(), spelling));
            }
            result.add(new Component(word, pieces));
            start = end;
        }
        return result;
    }
    private static boolean separator(int cp) {
        return cp == '^' || switch (Character.getType(cp)) {
            case Character.SPACE_SEPARATOR, Character.CONNECTOR_PUNCTUATION,
                    Character.DASH_PUNCTUATION, Character.START_PUNCTUATION,
                    Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION -> true;
            default -> false;
        };
    }
}
