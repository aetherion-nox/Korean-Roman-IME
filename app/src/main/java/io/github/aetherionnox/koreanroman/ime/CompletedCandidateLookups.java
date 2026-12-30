package io.github.aetherionnox.koreanroman.ime;

import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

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

    // A direct slot per lower-case prefix. On small heaps only pin the
    // 26 initials and keep the bounded LRU for everything else.
    private record Slot(Key key, List<DictionaryStore.Hit> hits) {}
    private final Slot[] latin = new Slot[Runtime.getRuntime().maxMemory() >= (384L << 20)
            ? 26 + 26 * 26 : 26];

    private int slot(String text) {
        int n = text.length();
        if (n < 1 || n > 2) return -1;
        int first = text.charAt(0) - 'a';
        if (first < 0 || first >= 26) return -1;
        if (n == 1) return first;
        int second = text.charAt(1) - 'a';
        return second < 0 || second >= 26 || latin.length == 26 ? -1 : 26 + first * 26 + second;
    }

    private long revision = -1;

    private boolean ready(long requested, DictionaryStore.State state, boolean busy) {
        if (busy || state.basicOnly() || !state.phase().isEmpty() || !state.error().isEmpty() || state.count() == 0) {
            entries.clear();
            prefixes.clear();
            java.util.Arrays.fill(latin, null);
            revision = -1;
            return false;
        }
        if (revision != state.revision()) {
            entries.clear();
            prefixes.clear();
            java.util.Arrays.fill(latin, null);
            revision = state.revision();
        }
        return requested == revision;
    }

    List<DictionaryStore.Hit> get(Key key, long requested, DictionaryStore.State state, boolean busy) {
        if (!ready(requested, state, busy)) return null;
        int index = slot(key.text());
        if (index < 0) return bucket(key).get(key);
        Slot entry = latin[index];
        return entry != null && key.equals(entry.key()) ? entry.hits() : null;
    }

    void put(Key key, long requested, DictionaryStore.State state, boolean busy, List<DictionaryStore.Hit> hits) {
        if (!ready(requested, state, busy)) return;
        List<DictionaryStore.Hit> copy = java.util.Collections.unmodifiableList(new java.util.ArrayList<>(hits));
        int index = slot(key.text());
        if (index < 0) bucket(key).put(key, copy);
        else latin[index] = new Slot(key, copy);
    }
}
