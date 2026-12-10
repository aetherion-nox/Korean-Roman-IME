package io.github.aetherionnox.koreanroman.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class Origin {
    public enum Kind { NATIVE, HANJA, LOAN }
    public record Segment(int start, int end, Kind kind, String spelling) {}
    private record Unit(Kind kind, String spelling) {
        int min() { return kind == Kind.LOAN ? 1 : spelling.codePointCount(0, spelling.length()); }
    }

    private Origin() {}

    /** A record can spell more than one independently aligned alternate Hanja origin. */
    public static List<List<Segment>> variants(String surface, String raw) {
        return variants(surface, raw, segment -> true);
    }

    public static List<List<Segment>> variants(String surface, String raw,
                                                java.util.function.Predicate<Segment> reading) {
        return variants(surface, raw, reading, false);
    }

    public static List<List<Segment>> variants(String surface, String raw,
                                                java.util.function.Predicate<Segment> reading,
                                                boolean allowAmbiguous) {
        if (raw == null || raw.trim().isEmpty() || surface.isEmpty() || !safe(raw))
            return Collections.emptyList();
        String spelling = stripDictionaryMarkers(raw);
        if (spelling.isEmpty()) return Collections.emptyList();
        if (spelling.equals(surface)) return Collections.emptyList();
        if (allHanja(spelling)) {
            List<Segment> aligned = alignHanja(surface, spelling);
            return aligned.isEmpty() ? Collections.emptyList() : Collections.singletonList(aligned);
        }
        if (!hasHanja(spelling) && !hasHangul(spelling)) {
            if (!hasForeignLetter(spelling)) return Collections.emptyList();
            return Collections.singletonList(Collections.singletonList(
                    new Segment(0, surface.length(), Kind.LOAN, spelling)));
        }

        if (spelling.contains("/")) {
            List<List<Segment>> alternatives = new ArrayList<>();
            String[] options = spelling.split("/", -1);
            boolean independent = options.length > 1;
            for (String option : options) independent &= allHanja(option.trim());
            if (independent) {
                for (String option : options) {
                    List<Segment> match = alignHanja(surface, option.trim());
                    if (!match.isEmpty() && !alternatives.contains(match)) alternatives.add(match);
                }
                return alternatives;
            }
        }
        List<Segment> aligned = align(surface, spelling, reading, allowAmbiguous);
        return aligned.isEmpty() ? Collections.emptyList() : Collections.singletonList(aligned);
    }

    // A pure Hanja spelling needs exactly one ideograph per Korean syllable.
    private static List<Segment> alignHanja(String surface, String spelling) {
        if (surface.length() > 80 || spelling.length() > 240) return Collections.emptyList();
        List<Segment> segments = new ArrayList<>();
        int valueStart = 0;
        int valueEnd = 0;
        int runStart = 0;
        for (int i = 0; i < surface.length(); i++) {
            char c = surface.charAt(i);
            if (Character.isWhitespace(c)) {
                if (valueEnd > valueStart) {
                    segments.add(new Segment(runStart, i, Kind.HANJA, spelling.substring(valueStart, valueEnd)));
                    valueStart = valueEnd;
                }
                runStart = i + 1;
                continue;
            }
            if (!Hangul.isSyllable(c) || valueEnd == spelling.length()) return Collections.emptyList();
            valueEnd += Character.charCount(spelling.codePointAt(valueEnd));
        }
        if (valueEnd != spelling.length()) return Collections.emptyList();
        if (valueEnd > valueStart)
            segments.add(new Segment(runStart, surface.length(), Kind.HANJA, spelling.substring(valueStart)));
        return segments;
    }

    private static List<Segment> align(String surface, String spelling,
                                        java.util.function.Predicate<Segment> reading, boolean allowAmbiguous) {
        if (surface.length() > 80 || spelling.length() > 240) return Collections.emptyList();
        List<Unit> units = new ArrayList<>();
        boolean hanja = hasHanja(spelling);
        if (!hanja && spelling.codePoints().anyMatch(c -> isHangul(c) && !Hangul.isSyllable(c)))
            return Collections.emptyList();
        for (int i = 0; i < spelling.length();) {
            int cp = spelling.codePointAt(i);
            if (hanja && Character.isWhitespace(cp)) {
                i += Character.charCount(cp);
                continue;
            }
            if (hanja && cp == '/') {
                String following = spelling.substring(i + 1).trim();
                if (following.isEmpty() || units.isEmpty()) return Collections.emptyList();
                Kind previous = units.get(units.size() - 1).kind();
                Kind next = kind(following.codePointAt(0));
                if (!((previous == Kind.HANJA && next == Kind.LOAN)
                        || (previous == Kind.LOAN && next == Kind.HANJA))) return Collections.emptyList();
                i++;
                continue;
            }
            Kind type = hanja ? kind(cp) : (Hangul.isSyllable(cp) ? Kind.NATIVE : Kind.LOAN);
            if (type == null) return Collections.emptyList();
            int end = i + Character.charCount(cp);
            while (end < spelling.length()) {
                int next = spelling.codePointAt(end);
                boolean fits = hanja ? kind(next) == type
                        || (type == Kind.LOAN && (Character.isDigit(next) || " -'’.+#&".indexOf(next) >= 0
                            || Character.getType(next) == Character.NON_SPACING_MARK
                            || Character.getType(next) == Character.COMBINING_SPACING_MARK))
                        : (type == Kind.NATIVE) == Hangul.isSyllable(next);
                if (!fits) break;
                end += Character.charCount(next);
            }
            String value = spelling.substring(i, end).trim();
            if (type == Kind.LOAN && !hasForeignLetter(value)) return Collections.emptyList();
            units.add(new Unit(type, value));
            i = end;
        }

        if (units.isEmpty() || units.size() > 16) return Collections.emptyList();
        // Align on Korean syllables. Keep formatting in the original Korean surface.
        StringBuilder compact = new StringBuilder();
        List<Integer> offsets = new ArrayList<>();
        for (int i = 0; i < surface.length(); i++) {
            char c = surface.charAt(i);
            if (Character.isWhitespace(c)) continue;
            if (!Hangul.isSyllable(c)) return Collections.emptyList();
            offsets.add(i);
            compact.append(c);
        }
        if (compact.length() == 0) return Collections.emptyList();
        String korean = compact.toString();
        int size = korean.length();
        int[][] paths = new int[units.size() + 1][size + 1];
        int[][] nextPosition = new int[units.size()][size + 1];
        paths[units.size()][size] = 1;
        for (int unitIndex = units.size() - 1; unitIndex >= 0; unitIndex--) {
            Unit unit = units.get(unitIndex);
            for (int pos = 0; pos < size; pos++) {
                int min = pos + unit.min();
                int max = unit.kind == Kind.LOAN ? size : Math.min(size, min);
                if (unit.kind == Kind.NATIVE && !korean.startsWith(unit.spelling, pos)) continue;
                if (unit.kind == Kind.HANJA && min <= size && !reading.test(new Segment(
                        offsets.get(pos), offsets.get(min - 1) + 1, Kind.HANJA, unit.spelling))) continue;
                for (int end = min; end <= max; end++) {
                    int count = paths[unitIndex + 1][end];
                    if (count == 0) continue;
                    paths[unitIndex][pos] += count;
                    nextPosition[unitIndex][pos] = end;
                    if (paths[unitIndex][pos] >= 2) {
                        paths[unitIndex][pos] = 2;
                        break;
                    }
                }
            }
        }
        if (paths[0][0] == 0 || (!allowAmbiguous && paths[0][0] != 1)) return Collections.emptyList();
        List<Segment> result = new ArrayList<>();
        int pos = 0;
        for (int u = 0; u < units.size(); u++) {
            Unit unit = units.get(u);
            int end = nextPosition[u][pos];
            if (unit.kind != Kind.NATIVE) {
                // For aligned Hanja phrases, don't consume a visible word separator.
                if (unit.kind == Kind.HANJA) {
                    int cursor = pos;
                    int valueStart = 0;
                    for (int i = pos; i < end; i++) {
                        if (i + 1 < end && offsets.get(i + 1) == offsets.get(i) + 1) continue;
                        int valueEnd = unit.spelling.offsetByCodePoints(valueStart, i - cursor + 1);
                        result.add(new Segment(offsets.get(cursor), offsets.get(i) + 1, unit.kind,
                                unit.spelling.substring(valueStart, valueEnd)));
                        valueStart = valueEnd;
                        cursor = i + 1;
                    }
                } else {
                    result.add(new Segment(offsets.get(pos), offsets.get(end - 1) + 1, unit.kind, unit.spelling));
                }
            }
            pos = end;
        }
        return result;
    }

    public static boolean isHanja(int c) {
        return (c >= 0x3400 && c <= 0x4DBF) || (c >= 0x4E00 && c <= 0x9FFF)
                || (c >= 0xF900 && c <= 0xFAFF) || (c >= 0x20000 && c <= 0x323AF);
    }

    private static boolean isHangul(int c) {
        return (c >= 0xAC00 && c <= 0xD7FF) || (c >= 0x1100 && c <= 0x11FF)
                || (c >= 0x3130 && c <= 0x318F) || (c >= 0xA960 && c <= 0xA97F);
    }

    private static boolean hasHanja(String value) { return value.codePoints().anyMatch(Origin::isHanja); }
    private static boolean allHanja(String value) {
        return !value.isEmpty() && value.codePoints().allMatch(Origin::isHanja);
    }
    private static boolean hasHangul(String value) { return value.codePoints().anyMatch(Origin::isHangul); }
    private static boolean hasForeignLetter(String value) {
        return value.codePoints().anyMatch(c -> Character.isLetter(c) && !isHangul(c) && !isHanja(c));
    }
    // Dictionary navigation glyphs are not part of an etymon. Do not use a
    // broad symbol blacklist: C++, AT&T, Hanja alternatives, accented text,
    // combining marks and meaningful arrows inside spellings must survive.
    private static String stripDictionaryMarkers(String raw) {
        String markers = "▲▼◀▶△▽◁▷▴▾◂▸▵▿◃▹←↑→↓↔↕⇐⇑⇒⇓";
        int start = 0, end = raw.length();
        while (start < end) {
            int cp = raw.codePointAt(start);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && markers.indexOf(cp) < 0) break;
            start += Character.charCount(cp);
        }
        while (end > start) {
            int cp = raw.codePointBefore(end);
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && markers.indexOf(cp) < 0) break;
            end -= Character.charCount(cp);
        }
        return raw.substring(start, end);
    }

    private static boolean safe(String value) {
        return value.codePoints().noneMatch(c -> c < 32 || c == 127 || c == '<' || c == '>');
    }
    private static Kind kind(int c) {
        if (isHanja(c)) return Kind.HANJA;
        if (Hangul.isSyllable(c)) return Kind.NATIVE;
        if (Character.isLetter(c) && Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN)
            return Kind.LOAN;
        return null;
    }
}
