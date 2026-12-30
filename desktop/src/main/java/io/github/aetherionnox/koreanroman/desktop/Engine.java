package io.github.aetherionnox.koreanroman.desktop;

import android.app.Application;
import android.os.CancellationSignal;
import java.util.concurrent.CancellationException;
import io.github.aetherionnox.koreanroman.core.*;
import io.github.aetherionnox.koreanroman.dict.*;
import java.nio.file.Path;
import java.util.*;
import java.util.prefs.Preferences;

final class Engine {
    record Option(String label, String output, String style) {
        Option(String label, String output) { this(label, output, ""); }
    }
    record Result(String composition, List<Option> options, boolean initializing, String preferredStyle) {}
    private record Search(String raw, Romanizer.Scheme scheme, long revision, FuzzyConfig fuzzy,
                          boolean roman, boolean pinyin, boolean loan, boolean japanese, int count, String phase, boolean directCodas) {}
    final DictionaryStore dictionary;
    final Path home, assets;
    final Preferences settings = Preferences.userNodeForPackage(Engine.class);
    private final Map<Search, List<DictionaryStore.Hit>> cache = new LinkedHashMap<>(128, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Search, List<DictionaryStore.Hit>> entry) {
            return size() > 512;
        }
    };

    // A preview is intentionally separate from the final list. Settings,
    // separators and dictionary edits may change the visible rows independently.
    private record Display(Search key, String literal, Romanizer.CodaMode coda,
                           Candidate.Output output, boolean full) {}
    private final Map<Display, Result> displays = new LinkedHashMap<>(128, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<Display, Result> entry) {
            return size() > 512;
        }
    };

    // Direct-address tables for the 26 initials and 676 pairs in each lane.
    // Full keys (including dictionary revision, settings and spelling) must
    // still match. Other text uses the existing bounded access-order map.
    private record Slot(Display key, Result result) {}
    private static final int STRIDE = 26 + 26 * 26;
    private final Slot[] prefixes = new Slot[2 * STRIDE];

    private static int address(Display key) {
        String text = key.literal();
        if (text.isEmpty() || text.length() > 2) return -1;
        int first = text.charAt(0) - 'a';
        if (first < 0 || first >= 26) return -1;
        int base = key.full() ? STRIDE : 0;
        if (text.length() == 1) return base + first;
        int second = text.charAt(1) - 'a';
        return second < 0 || second >= 26 ? -1 : base + 26 + first * 26 + second;
    }

    private Result rendered(Display key) {
        int slot = address(key);
        synchronized (displays) {
            if (slot < 0) return displays.get(key);
            Slot entry = prefixes[slot];
            return entry != null && entry.key().equals(key) ? entry.result() : null;
        }
    }

    private void remember(Display key, Result value) {
        int slot = address(key);
        synchronized (displays) {
            if (slot < 0) displays.put(key, value);
            else prefixes[slot] = new Slot(key, value);
        }
    }

    // Only the long-lived broker warms its 26 fixed initial letters. Never
    // predict user text, and let a foreground request preempt the reader.
    private final Object activity = new Object();
    private int active;
    private long idleSince = System.nanoTime();
    private CancellationSignal warming;

    void warmInitials() {
        Thread thread = new Thread(() -> {
            try {
                for (char c = 'a'; c <= 'z'; ) {
                    Thread.sleep(40);
                    if (dictionary.isBusy()) continue;
                    var state = dictionary.state();
                    if (state.basicOnly() || !state.error().isEmpty() || state.count() == 0) return;
                    CancellationSignal signal = new CancellationSignal();
                    synchronized (activity) {
                        if (active > 0 || System.nanoTime() - idleSince < 500_000_000L) continue;
                        warming = signal;
                    }
                    try {
                        for (boolean full : new boolean[]{false, true}) {
                            signal.throwIfCanceled();
                            compute(String.valueOf(c), 0, false, "", full, false, false, false, false, signal);
                        }
                        signal.throwIfCanceled();
                        c++;
                    } catch (CancellationException interrupted) {
                        // Retry this letter after the next idle gap.
                    } catch (RuntimeException unavailable) {
                        // Foreground lookups retain all normal fallback paths.
                        return;
                    } finally {
                        synchronized (activity) { warming = null; }
                    }
                }
            } catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
        }, "IME initial lookup");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    private SeparationKeys separationKeys = SeparationKeys.DEFAULT;
    private long lastSeparationRead;
    private boolean readSeparationKeys;
    private volatile FuzzyConfig fuzzy;
    private final Object fuzzyLock = new Object();

    private synchronized String normalizedInput(String raw) {
        long now = System.nanoTime();
        if (!readSeparationKeys || now - lastSeparationRead >= 250_000_000L) {
            separationKeys = SeparationKeys.load(home);
            lastSeparationRead = now;
            readSeparationKeys = true;
        }
        return separationKeys.normalize(raw);
    }

    private FuzzyConfig fuzzyConfig() {
        FuzzyConfig snapshot = fuzzy;
        if (snapshot != null) return snapshot;
        synchronized (fuzzyLock) {
            if (fuzzy == null) fuzzy = FuzzyPreferences.read(settings);
            return fuzzy;
        }
    }

    Engine(Path home, Path assets) {
        this.home = home;
        this.assets = assets;
        dictionary = DictionaryStore.get(new Application(home, assets));
        settings.addPreferenceChangeListener(event -> {
            String key = event.getKey();
            if (key.equals(FuzzyConfig.MASTER) || key.startsWith("fuzzy.")) {
                synchronized (fuzzyLock) { fuzzy = null; }
            }
        });
        if (!settings.getBoolean("rrDefault202612", false)) {
            settings.putBoolean("moe", false);
            settings.put("rrCodaMode", Romanizer.CodaMode.DIRECT.name());
            settings.putBoolean("rrDefault202612", true);
        } else if ("STRICT".equals(settings.get("rrCodaMode", ""))
                || "PHONETIC".equals(settings.get("rrCodaMode", ""))) {
            settings.put("rrCodaMode", Romanizer.CodaMode.DIRECT.name());
        }
    }

    Romanizer.CodaMode codaMode() {
        return Romanizer.CodaMode.parse(settings.get("rrCodaMode", ""),
                Romanizer.CodaMode.fromLegacy(settings.getBoolean("rrSpelling", true),
                        settings.getBoolean("rrSpellingFirst", false)));
    }

    Result query(String raw, int selection, boolean menu, String expected) {
        return query(raw, selection, menu, expected, true, false);
    }

    Result query(String raw, int selection, boolean menu, String expected, boolean useDictionary,
                              boolean formsOnly) {
        return query(raw, selection, menu, expected, useDictionary, formsOnly, false, false);
    }

    Result query(String raw, int selection, boolean menu, String expected, boolean useDictionary,
                              boolean formsOnly, boolean jamo, boolean meaningfulOnly) {
        return query(raw, selection, menu, expected, useDictionary, formsOnly, jamo, meaningfulOnly, false);
    }

    Result query(String raw, int selection, boolean menu, String expected, boolean useDictionary,
                              boolean formsOnly, boolean jamo, boolean meaningfulOnly, boolean allStyles) {
        synchronized (activity) {
            active++;
            if (warming != null) warming.cancel();
        }
        try {
            return compute(raw, selection, menu, expected, useDictionary, formsOnly, jamo, meaningfulOnly, allStyles, null);
        } finally {
            synchronized (activity) {
                active--;
                idleSince = System.nanoTime();
            }
        }
    }

    private Result compute(String raw, int selection, boolean menu, String expected, boolean useDictionary,
                           boolean formsOnly, boolean jamo, boolean meaningfulOnly, boolean allStyles,
                           CancellationSignal signal) {
        Romanizer.Scheme scheme = settings.getBoolean("moe", false) ? Romanizer.Scheme.MOE1959 : Romanizer.Scheme.RR2000;
        boolean roman = settings.getBoolean("roman", true);
        boolean pinyin = settings.getBoolean("pinyin", true);
        boolean loan = settings.getBoolean("loan", true);
        boolean japanese = settings.getBoolean("japanese", true);
        FuzzyConfig fuzzy = fuzzyConfig();
        String canonical = normalizedInput(raw);
        Candidate.Output mode = settings.getBoolean("mixed", false) ? Candidate.Output.MIXED : Candidate.Output.HANGUL;
        var codaMode = codaMode();
        boolean rrSpelling = scheme == Romanizer.Scheme.RR2000 && codaMode.compatible();
        var state = dictionary.state();
        var key = new Search(canonical, scheme, state.revision(), fuzzy, roman, pinyin, loan, japanese, state.count(), state.phase(),
                rrSpelling && codaMode == Romanizer.CodaMode.DIRECT);
        boolean stable = !dictionary.isBusy() && !state.basicOnly() && state.phase().isEmpty()
                && state.error().isEmpty();
        Display display = stable && !menu && !jamo && !raw.isEmpty() && dictionary.hasSearchableWords()
                ? new Display(key, raw, codaMode, mode, useDictionary) : null;
        if (display != null) {
            Result cached = rendered(display);
            if (cached != null && !dictionary.isBusy() && state.equals(dictionary.state())) return cached;
        }
        String mechanical = jamo ? Romanizer.standalone(canonical, scheme) : roman
                ? Romanizer.compose(canonical, scheme, codaMode) : "";
        String composition = mechanical.isEmpty() ? raw : mechanical;
        // Never hold the result-cache lock during a potentially slow dictionary
        // query. A hit, including a completed empty result, needs no preview I/O.
        List<DictionaryStore.Hit> hits = null;
        if (useDictionary && !jamo && !raw.isEmpty() && dictionary.hasSearchableWords()) {

            if (stable) synchronized (cache) { hits = cache.get(key); }
            if (hits == null) {
                try {
                    var normal = dictionary.find(canonical, scheme, roman, pinyin, loan, japanese,
                            false, state.revision(), fuzzy, signal, key.directCodas);
                    hits = normal;
                    boolean complete = true;
                    if (fuzzy.enabled(FuzzyConfig.MASTER)) {
                        try {
                            var expanded = dictionary.findFuzzy(canonical, scheme, roman, pinyin, loan,
                                    japanese, state.revision(), fuzzy, normal, signal);
                            if (!expanded.isEmpty()) hits = expanded;
                        } catch (RuntimeException unavailable) {
                            if (signal != null) throw unavailable;
                            complete = false;
                            display = null;
                            android.util.Log.w("RomanIME", "Fuzzy dictionary lookup failed", unavailable);
                        }
                    }
                    if (hits.isEmpty())
                        hits = dictionary.findFastHanja(canonical, pinyin, japanese, fuzzy, signal);
                    if (stable && complete && !dictionary.isBusy() && dictionary.state().equals(state)) {
                        synchronized (cache) { cache.put(key, hits); }
                    }
                } catch (RuntimeException unavailable) {
                    if (signal != null) throw unavailable;
                    display = null;
                    android.util.Log.w("RomanIME", "Normal dictionary lookup failed", unavailable);
                }
            }
        }
        if (hits == null) hits = jamo ? Collections.emptyList()
                : dictionary.findFastHanja(canonical, pinyin, japanese, fuzzy, signal);
        var rows = Candidates.rows(raw, mechanical, hits, rrSpelling && !jamo
                ? Romanizer.inputAlternatives(canonical, mechanical, codaMode) : List.of(),
                rrSpelling && !jamo && codaMode == Romanizer.CodaMode.DIRECT);
        List<Option> options = new ArrayList<>();
        for (Candidates.Row row : rows) {
            Candidate candidate = row.candidate();
            String label = candidate.word();
            String origin = candidate.origin();
            if (!origin.isEmpty()) label += " · " + origin;
            if ((row.badges() & DictionaryStore.PINYIN_BADGE) != 0) label += " [拼]";
            if ((row.badges() & DictionaryStore.LOAN_BADGE) != 0) label += " [外]";
            if ((row.badges() & DictionaryStore.JAPANESE_BADGE) != 0) label += " [日]";
            options.add(new Option(label, candidate.output(mode)));
        }
        String preferredStyle = "";
        if (menu) {
            var style = Conjugator.Style.valueOf(settings.get("style", Conjugator.Style.POLITE.name()));
            if (allStyles) preferredStyle = style.label;
            int selected = selection;
            if (selection < 0 || selection >= rows.size() || !options.get(selection).label().equals(expected)) {
                selected = -1;
                for (int i = 0; i < options.size(); i++) {
                    if (options.get(i).label().equals(expected)) { selected = i; break; }
                }
                // The first mechanical candidate can acquire a dictionary origin while lookup finishes.
                if (selected < 0 && selection == 0 && !mechanical.isEmpty() && expected.equals(mechanical))
                    selected = 0;
            }
            options = selected >= 0
                    ? optionsFor(rows.get(selected).candidate(), hits, canonical, mechanical, scheme, mode,
                            state.revision(), jamo, formsOnly, style, allStyles)
                    : List.of();
            if (meaningfulOnly && options.size() == 1 && options.get(0).label().startsWith("谚文 · "))
                options = List.of();
        }
        Result result = new Result(composition, List.copyOf(options), dictionary.isBusy(), preferredStyle);
        if (display != null && !result.initializing() && state.equals(dictionary.state())) {
            remember(display, result);
        }
        return result;
    }

    private List<Option> optionsFor(Candidate item, List<DictionaryStore.Hit> hits, String raw, String mechanical,
                                    Romanizer.Scheme scheme, Candidate.Output mode, long revision, boolean jamo,
                                    boolean formsOnly, Conjugator.Style preferredStyle, boolean allStyles) {
        List<Option> options = new ArrayList<>();
        String surface = item.word();
        if (!jamo && surface.equals("다") && mechanical.equals("다")) {
            for (String ending : BuiltinPredicates.ENDINGS) options.add(new Option(ending, ending));
            return options;
        }
        if (!formsOnly) {
            options.add(new Option("谚文 · " + surface, surface));
            if (!item.origin().isEmpty()) {
                String origin = item.origin();
                options.add(new Option("词源 · " + origin, origin));
                options.add(new Option("谚文及词源 · " + surface + "(" + origin + ")", surface + "(" + origin + ")"));
                options.add(new Option("词源及谚文 · " + origin + "(" + surface + ")", origin + "(" + surface + ")"));
            }
        }
        if (!formsOnly && !jamo && scheme == Romanizer.Scheme.RR2000 && item.segments().isEmpty())
            for (String word : Romanizer.menuCodaAlternatives(raw, surface, mechanical, codaMode()))
                options.add(new Option(word, word));
        Candidate predicate = item;
        if (item.segments().isEmpty() && surface.equals(mechanical)) {
            Candidate resolved = Candidates.menuPredicate(item, hits, raw, scheme, true);
            if (resolved != null) predicate = resolved;
        }
        String pos = Candidates.predicatePos(predicate);
        if (jamo || !Conjugator.supports(predicate.word(), pos)) return options;
        var builtin = BuiltinPredicates.find(predicate.word());
        boolean honorific = settings.getBoolean("honorific", false);
        List<DictionaryStore.Detail> details = builtin == null && predicate.entryId() != 0
                ? dictionary.details(predicate, revision) : Collections.emptyList();
        var styles = allStyles ? Conjugator.Style.values() : new Conjugator.Style[]{preferredStyle};
        for (var style : styles) {
            if (allStyles) {
                for (var choice : Candidates.formChoices(predicate, details, style)) {
                    var form = choice.form();
                    String label = form.label() + (choice.subjectHonorific() ? UiText.HONORIFIC_MARK : "");
                    options.add(new Option(label + " · " + form.text(), predicate.output(form.text(), mode), style.label));
                }
            } else {
                for (var form : Candidates.forms(predicate, details, style, honorific)) {
                    options.add(new Option(form.label() + " · " + form.text(), predicate.output(form.text(), mode)));
                }
            }
        }
        if (allStyles && options.size() > 1 && options.get(0).style().isEmpty()
                && !options.get(1).style().isEmpty()) {
            options.remove(0);
        }
        return options;
    }
}
