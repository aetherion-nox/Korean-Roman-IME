package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Hangul;
import io.github.aetherionnox.koreanroman.core.Origin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;

/** Standalone common Hanja can have published readings without a dictionary headword. */
final class SingleHanja {
    private static final int MAX_PER_READING = 12;
    private record Reading(int order, Candidate candidate) {}
    private final Map<String, List<Candidate>> candidates = new HashMap<>();

    SingleHanja(Context context) throws IOException {
        var korean = Pinyin.koreanReadings(context);
        Charset gb = Charset.forName("GB2312");
        Map<String, List<Reading>> readings = new HashMap<>();
        try (var file = new BufferedReader(new InputStreamReader(
                context.getAssets().open("unihan-pinyin.tsv"), StandardCharsets.US_ASCII))) {
            for (String line; (line = file.readLine()) != null;) {
                String[] row = line.split("\t", -1);
                if (row[1].isEmpty()) continue;
                int cp = Integer.parseInt(row[0], 16);
                byte[] code = new String(Character.toChars(cp)).getBytes(gb);
                // GB2312 level one is the commonly used set. The dictionary still supplies rare Hanja.
                if (code.length != 2 || (code[0] & 255) < 0xb0 || (code[0] & 255) > 0xd7) continue;
                int order = (code[0] & 255) * 256 + (code[1] & 255);
                String primary = row[1].split(",", 2)[0];
                List<Reading> list = readings.computeIfAbsent(primary, ignored -> new ArrayList<>());
                add(list, order, cp, korean.get(cp));
                if (!row[2].isEmpty()) for (String variant : row[2].split(",")) {
                    int alternate = Integer.parseInt(variant, 16);
                    add(list, order, alternate, korean.get(alternate));
                }
            }
        }
        readings.forEach((key, list) -> {
            list.sort(Comparator.comparingInt(Reading::order));
            var unique = new LinkedHashSet<Candidate>();
            for (Reading reading : list) {
                unique.add(reading.candidate());
                if (unique.size() == MAX_PER_READING) break;
            }
            candidates.put(key, new ArrayList<>(unique));
        });
    }

    private static void add(List<Reading> list, int order, int cp, String korean) {
        if (korean == null || korean.isEmpty()) return;
        var segment = new Origin.Segment(0, 1, Origin.Kind.HANJA, new String(Character.toChars(cp)));
        for (int i = 0; i < korean.length(); i++) {
            if (!Hangul.isSyllable(korean.charAt(i))) continue;
            list.add(new Reading(order, new Candidate(0, 0, korean.substring(i, i + 1),
                    "", "", "", "", "", "", Collections.singletonList(segment))));
        }
    }

    List<Candidate> find(String key) {
        return candidates.getOrDefault(key, Collections.emptyList());
    }
}
