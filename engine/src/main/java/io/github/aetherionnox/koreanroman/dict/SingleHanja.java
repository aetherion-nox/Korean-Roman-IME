package io.github.aetherionnox.koreanroman.dict;

import android.content.Context;

import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Origin;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Standalone common Hanja can have published readings without a dictionary headword. */
final class SingleHanja {
    private final Map<String, List<Candidate>> candidates = new HashMap<>();
    private final Map<String, List<Candidate>> byOrigin = new HashMap<>();

    SingleHanja(Context context) throws IOException {
        try (var file = new BufferedReader(new InputStreamReader(
                context.getAssets().open("unihan-pinyin-single.tsv"), StandardCharsets.UTF_8))) {
            for (String line; (line = file.readLine()) != null;) {
                int tab = line.indexOf('\t');
                List<Candidate> matches = new ArrayList<>();
                for (String pair : line.substring(tab + 1).split(" ")) {
                    int hanjaEnd = Character.charCount(pair.codePointAt(0));
                    var segment = new Origin.Segment(0, 1, Origin.Kind.HANJA, pair.substring(0, hanjaEnd));
                    Candidate candidate = new Candidate(0, 0, pair.substring(hanjaEnd), "", "", "", "", "", "",
                            Collections.singletonList(segment));
                    matches.add(candidate);
                    List<Candidate> sameOrigin = byOrigin.computeIfAbsent(candidate.origin(), ignored -> new ArrayList<>());
                    if (sameOrigin.stream().noneMatch(existing -> existing.word().equals(candidate.word())))
                        sameOrigin.add(candidate);
                }
                candidates.put(line.substring(0, tab), matches);
            }
        }
    }

    List<Candidate> findOrigin(String origin) {
        return byOrigin.getOrDefault(origin, Collections.emptyList());
    }

    List<Candidate> find(String key) {
        return candidates.getOrDefault(key, Collections.emptyList());
    }
}
