package io.github.aetherionnox.koreanroman.ime;

import android.os.CancellationSignal;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.util.List;

/** Same full search and fallback as foreground typing, without any UI delivery. */
final class InitialLookup {
    private InitialLookup() {}

    static List<DictionaryStore.Hit> compute(DictionaryStore store, CompletedCandidateLookups.Key key,
                                             long revision, CancellationSignal signal) {
        signal.throwIfCanceled();
        var normal = store.find(key.text(), key.scheme(), key.roman(), key.pinyin(), key.loan(),
                key.japanese(), false, revision, key.fuzzy(), signal, key.directCodas());
        signal.throwIfCanceled();
        if (!key.fuzzy().enabled(FuzzyConfig.MASTER)) return normal;
        var full = store.findFuzzy(key.text(), key.scheme(), key.roman(), key.pinyin(), key.loan(),
                key.japanese(), revision, key.fuzzy(), normal, signal);
        signal.throwIfCanceled();
        return full.isEmpty() ? normal : full;
    }
}
