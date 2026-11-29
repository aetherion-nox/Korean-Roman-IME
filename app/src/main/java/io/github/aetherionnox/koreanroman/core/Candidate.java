package io.github.aetherionnox.koreanroman.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public record Candidate(long entryId, int variant, String word, String pos, String homonym,
                        String targetCode, String language, String definition, String nativeStatus,
                        List<Origin.Segment> segments, List<String> attestedForms) {
    public Candidate(long entryId, int variant, String word, String pos, String homonym,
                     String targetCode, String language, String definition, String nativeStatus,
                     List<Origin.Segment> segments) {
        this(entryId, variant, word, pos, homonym, targetCode, language, definition, nativeStatus,
                segments, Collections.emptyList());
    }
    public enum Output { HANGUL, MIXED }

    public record RubyCell(String base, String romanization) {}
    public record RubyGroup(String reading, List<RubyCell> cells) {}

    public static Candidate plain(String value) {
        return new Candidate(0, 0, value, "", "", "", "", "", "", Collections.emptyList());
    }

    public String origin() {
        return segments.isEmpty() ? "" : project(word, Output.HANGUL, true);
    }

    public String output(Output mode) { return project(word, mode, false); }
    public String output(String surface, Output mode) { return project(surface, mode, false); }

    private String project(String surface, Output mode, boolean originOnly) {
        if (segments.isEmpty() || (mode == Output.HANGUL && !originOnly)) return surface;
        StringBuilder out = new StringBuilder();
        int cursor = 0;
        for (Origin.Segment segment : segments) {
            if (!retained(segment, surface)) break;
            out.append(surface, cursor, segment.start());
            if (originOnly || segment.kind() == Origin.Kind.HANJA) out.append(segment.spelling());
            else out.append(surface, segment.start(), segment.end());
            cursor = segment.end();
        }
        return out.append(surface.substring(cursor)).toString();
    }

    public List<RubyGroup> ruby(String surface, Romanizer.Scheme scheme) {
        String[] romanization = Romanizer.displaySyllables(surface, scheme);
        List<RubyGroup> parts = new ArrayList<>();
        int cursor = 0;
        for (Origin.Segment segment : segments) {
            if (!retained(segment, surface)) break;
            appendPlain(parts, surface, romanization, cursor, segment.start());
            if (segment.kind() == Origin.Kind.HANJA) {
                int spellingOffset = 0;
                for (int i = segment.start(); i < segment.end(); i++) {
                    int next = segment.spelling().offsetByCodePoints(spellingOffset, 1);
                    RubyCell cell = new RubyCell(segment.spelling().substring(spellingOffset, next), romanization[i]);
                    parts.add(new RubyGroup(surface.substring(i, i + 1), Collections.singletonList(cell)));
                    spellingOffset = next;
                }
            } else {
                String reading = segment.spelling().replace("←", "").replace("→", "");
                parts.add(new RubyGroup(reading, cells(surface, romanization, segment.start(), segment.end())));
            }
            cursor = segment.end();
        }
        appendPlain(parts, surface, romanization, cursor, surface.length());
        return parts;
    }

    private static void appendPlain(List<RubyGroup> parts, String surface, String[] romanization, int start, int end) {
        for (RubyCell cell : cells(surface, romanization, start, end)) {
            parts.add(new RubyGroup("", Collections.singletonList(cell)));
        }
    }

    private static List<RubyCell> cells(String surface, String[] romanization, int start, int end) {
        List<RubyCell> cells = new ArrayList<>();
        for (int i = start; i < end;) {
            int next = surface.offsetByCodePoints(i, 1);
            cells.add(new RubyCell(surface.substring(i, next), romanization[i]));
            i = next;
        }
        return cells;
    }

    private boolean retained(Origin.Segment segment, String surface) {
        return segment.end() <= surface.length() && surface.regionMatches(0, word, 0, segment.end());
    }
}
