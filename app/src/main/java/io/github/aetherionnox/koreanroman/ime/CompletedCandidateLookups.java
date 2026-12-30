package io.github.aetherionnox.koreanroman.ime;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Main-thread cache of complete, ordered dictionary results, never of a preview. */
final class CompletedCandidateLookups {
    record Key(String text, Romanizer.Scheme scheme, boolean roman, boolean pinyin,
               boolean loan, boolean japanese, FuzzyConfig fuzzy, boolean directCodas) {}

    private static final int LIMIT = 192;
    private final Map<Key, List<DictionaryStore.Hit>> entries = new LinkedHashMap<>(16, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, List<DictionaryStore.Hit>> eldest) {
            return size() > LIMIT;
        }
    };
    // Keep short prefixes resident when users type long words and erase
    // them. Independent bounds protect both caches from a stream of misses.
    private final Map<Key, List<DictionaryStore.Hit>> prefixes = new LinkedHashMap<>(32, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Key, List<DictionaryStore.Hit>> eldest) {
            return size() > 128;
        }
    };

    private Map<Key, List<DictionaryStore.Hit>> bucket(Key key) {
        return key.text().length() <= 2 ? prefixes : entries;
    }

    private long revision = -1;

    private boolean ready(long requested, DictionaryStore.State state, boolean busy) {
        if (busy || state.basicOnly() || !state.phase().isEmpty() || !state.error().isEmpty() || state.count() == 0) {
            entries.clear();
            prefixes.clear();
            revision = -1;
            return false;
        }
        if (revision != state.revision()) {
            entries.clear();
            prefixes.clear();
            revision = state.revision();
        }
        return requested == revision;
    }

    List<DictionaryStore.Hit> get(Key key, long requested, DictionaryStore.State state, boolean busy) {
        return ready(requested, state, busy) ? bucket(key).get(key) : null;
    }

    void put(Key key, long requested, DictionaryStore.State state, boolean busy, List<DictionaryStore.Hit> hits) {
        if (ready(requested, state, busy))
            bucket(key).put(key, Collections.unmodifiableList(new ArrayList<>(hits)));
    }
}
