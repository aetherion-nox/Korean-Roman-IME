package io.github.aetherionnox.koreanroman.ime;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.CancellationSignal;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;

import io.github.aetherionnox.koreanroman.Prefs;
import io.github.aetherionnox.koreanroman.UiLanguage;
import io.github.aetherionnox.koreanroman.SettingsActivity;
import io.github.aetherionnox.koreanroman.core.BuiltinPredicates;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Hangul;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;
import io.github.aetherionnox.koreanroman.dict.Candidates;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public final class RomanImeService extends InputMethodService {
    private static final int MAX_PENDING = 160;
    private static final int TYPE_LOOKUP_MS = 0;
    // A replaceable reader task provides backpressure during key repeat.
    private static final int DELETE_LOOKUP_MS = 0;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reads = Executors.newSingleThreadExecutor();
    private final LatestTask pendingRead = new LatestTask(reads);
    private final LatestTask pendingDisplay = new LatestTask(task -> main.post(task));
    private Romanizer.CodaMode alternativesMode;
    private List<String> alternatives = Collections.emptyList();
    private final ArrayDeque<String> deferred = new ArrayDeque<>();
    private final StringBuilder raw = new StringBuilder();
    private final CompletedCandidateLookups completedLookups = new CompletedCandidateLookups();
    private Prefs prefs;
    private FuzzyConfig fuzzyConfig;
    private DictionaryStore dictionary;
    private KeyboardView keyboard;
    private boolean english, protectedField, finishing, pastedWord;
    private int selectionStart = -1, selectionEnd = -1;
    private String mechanical = "";
    private List<DictionaryStore.Hit> hits = Collections.emptyList();
    private long hitRevision = -1;
    private boolean candidateLookupPending;
    private volatile long generation;
    private long panelGeneration;
    private Runnable lookup;
    private CancellationSignal searchSignal;
    private CancellationSignal warming;
    private final Runnable prepareInitials = this::warmNextInitial;
    private boolean destroyed;
    private int warmRetries;

    private final Runnable updateDictionaryCandidates = () -> {
        if (destroyed) return;
        if (raw.length() == 0) {
            scheduleInitials();
            return;
        }
        if (keyboard == null || keyboard.hasActionPanel() || finishing
                || raw.length() == 0 || !isInputViewShown()) return;
        invalidate();
        Request request = request();
        candidateLookupPending = request != null;
        if (applyCompletedLookup(request)) return;
        scheduleLookup(request, TYPE_LOOKUP_MS);
        display();
    };

    private final Runnable dictionaryChanged = () -> {
        main.removeCallbacks(updateDictionaryCandidates);
        main.post(updateDictionaryCandidates);
    };
    private final SharedPreferences.OnSharedPreferenceChangeListener keyboardPositionChanged =
            (ignored, key) -> {
                if (UiLanguage.KEY.equals(key) && keyboard != null) {
                    keyboard.stopBackspaceRepeat();
                    setInputView(onCreateInputView());
                } else if (Prefs.NUMBER_ROW.equals(key) && keyboard != null) {
                    keyboard.setNumberRowEnabled(prefs.flag(Prefs.NUMBER_ROW, false));
                } else if (Prefs.KEYBOARD_OFFSET.equals(key) && keyboard != null) {
                    keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
                } else if (key != null && key.startsWith("badge.") && keyboard != null) {
                    display();
                } else if (key != null && (key.equals(FuzzyConfig.MASTER) || key.startsWith("fuzzy."))) {
                    fuzzyConfig = prefs.fuzzyConfig();
                    if (keyboard != null && raw.length() > 0 && !finishing) refresh();
                }
            };

    private record Request(String text, Romanizer.Scheme scheme, boolean roman, boolean pinyin,
                           boolean loan, boolean japanese, long revision, long generation, FuzzyConfig fuzzy, boolean directCodas) {
        CompletedCandidateLookups.Key cacheKey() {
            return new CompletedCandidateLookups.Key(text, scheme, roman, pinyin, loan, japanese, fuzzy, directCodas);
        }
    }

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        fuzzyConfig = prefs.fuzzyConfig();
        prefs.observe(keyboardPositionChanged);
        dictionary = DictionaryStore.getForAndroidIme(this);
        dictionary.observeSearchable(dictionaryChanged);
        scheduleInitials();
    }

    @Override public View onCreateInputView() {
        keyboard = new KeyboardView(this, this::action, prefs::setKeyboardOffsetPx);
        keyboard.onLetterDown(this::prepareLetter);
        keyboard.setCapsLock(prefs.flag("capsLock", false));
        keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
        mode();
        display();
        return keyboard;
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInput(EditorInfo editor, boolean restarting) {
        super.onStartInput(editor, restarting);
        if (keyboard != null) keyboard.stopBackspaceRepeat();
        selectionStart = editor.initialSelStart;
        selectionEnd = editor.initialSelEnd;
        reset();
        protectedField = requiresEnglish(editor.inputType);
        mode();
    }

    @Override public void onStartInputView(EditorInfo editor, boolean restarting) {
        super.onStartInputView(editor, restarting);
        if (keyboard != null) keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
        mode();
        if (raw.length() > 0) refresh();
        else scheduleInitials();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        if (keyboard != null) keyboard.stopBackspaceRepeat();
        reset();
    }

    @Override public void onFinishInput() {
        super.onFinishInput();
        reset();
    }

    @Override public void onDestroy() {
        destroyed = true;
        prefs.stopObserving(keyboardPositionChanged);
        dictionary.stopObservingSearchable(dictionaryChanged);
        main.removeCallbacks(updateDictionaryCandidates);
        invalidate();
        if (keyboard != null) keyboard.stopBackspaceRepeat();
        keyboard = null;
        reads.shutdownNow();
        super.onDestroy();
    }

    @Override public void onUpdateSelection(int oldStart, int oldEnd, int start, int end,
                                            int composingStart, int composingEnd) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, composingStart, composingEnd);
        selectionStart = start;
        selectionEnd = end;
        if (raw.length() == 0 || composingEnd < 0 || (start == composingEnd && end == composingEnd)) return;
        InputConnection input = getCurrentInputConnection();
        if (input != null) input.finishComposingText();
        reset();
    }

    private static boolean requiresEnglish(int inputType) {
        int classValue = inputType & InputType.TYPE_MASK_CLASS;
        int variation = inputType & InputType.TYPE_MASK_VARIATION;
        return classValue == InputType.TYPE_CLASS_NUMBER || classValue == InputType.TYPE_CLASS_PHONE
                || classValue == InputType.TYPE_CLASS_DATETIME
                || variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD;
    }

    private void action(String code) {
        if (finishing) {
            if (deferred.size() < 200) deferred.addLast(code);
            return;
        }
        if (code.startsWith("text:")) { type(code.substring(5)); return; }
        if (code.startsWith("boundary:")) { boundary(code.substring(9)); return; }
        switch (code) {
            case "space" -> finishWord(" ");
            case "enter" -> {
                if (raw.length() > 0) finishWord("");
                else enter();
            }
            case "backspace" -> backspace();
            case "tab" -> finishWord("\t");
            case "scheme" -> finishThen(() -> {
                prefs.set("scheme", prefs.scheme() == Romanizer.Scheme.RR2000
                        ? Romanizer.Scheme.MOE1959 : Romanizer.Scheme.RR2000);
                mode();
            });
            case "ui-language" -> {
                if (keyboard != null) keyboard.showPanel("界面语言 / Language", stack -> {
                    for (UiLanguage choice : UiLanguage.values()) {
                        keyboard.textAction(stack, choice.label, () -> {
                            dismissPanel();
                            prefs.set(UiLanguage.KEY, choice);
                        });
                    }
                });
            }
            case "language" -> {
                if (!protectedField) finishThen(() -> { english = !english; mode(); });
            }
            case "jamo" -> {
                if (!english && !protectedField) finishThen(() -> {
                    prefs.set("jamo", !prefs.flag("jamo", false));
                    mode();
                });
            }
            case "picker" -> finishThen(() -> ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                    .showInputMethodPicker());
            case "settings" -> finishThen(() -> startActivity(new Intent(this, SettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            case "paste" -> paste();
            case "split" -> showBoundaries();
            case "caps-lock-on" -> prefs.set("capsLock", true);
            case "caps-lock-off" -> prefs.set("capsLock", false);
            case "candidate-panel" -> {
                panelGeneration++;
                if (keyboard != null) keyboard.toggleCandidatePanel();
            }
            case "panel-back" -> dismissPanel();
            case "cancel" -> cancel();
            default -> { }
        }
    }

    private void mode() {
        if (keyboard != null && prefs != null) keyboard.setMode(prefs.scheme() == Romanizer.Scheme.RR2000,
                english || protectedField, prefs.flag("jamo", false), protectedField);
    }

    private void type(String text) {
        dismissPanel();
        int code = text.codePointAt(0);
        boolean letter = Character.isLetter(code);
        if (english || protectedField || !letter) {
            finishWord(text);
            return;
        }
        if (raw.length() + text.length() > MAX_PENDING) {
            finishThen(() -> type(text));
            return;
        }
        raw.append(text);
        refresh();
    }

    private void boundary(String text) {
        if (!text.equals("'")) { type(text); return; }
        if (!english && !protectedField && raw.length() > 0 && raw.length() < MAX_PENDING
                && Character.isLetterOrDigit(raw.codePointBefore(raw.length()))) {
            raw.append(text);
            refresh();
        } else {
            finishWord(text);
        }
    }

    private void backspace() {
        dismissPanel();
        InputConnection input = getCurrentInputConnection();
        if (input == null) return;
        if (raw.length() != 0) {
            raw.setLength(raw.offsetByCodePoints(raw.length(), -1));
            if (raw.length() == 0) {
                input.commitText("", 1);
                reset();
            } else refresh(DELETE_LOOKUP_MS);
            return;
        }
        if (!protectedField) {
            if (selectionStart >= 0 && selectionEnd >= 0) {
                if (selectionStart != selectionEnd && input.commitText("", 1)) {
                    selectionStart = selectionEnd = Math.min(selectionStart, selectionEnd);
                    return;
                }
            } else {
                CharSequence selected = input.getSelectedText(0);
                if (selected != null && selected.length() > 0 && input.commitText("", 1)) return;
            }
        }
        if (protectedField || !input.deleteSurroundingTextInCodePoints(1, 0)) keyEvent(KeyEvent.KEYCODE_DEL);
    }

    private void paste() {
        if (protectedField) return;
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        CharSequence content = clip.getItemAt(0).getText();
        if (content == null) return;
        String text = content.toString().trim().replace('\n', ' ').replace('\r', ' ');
        if (text.isEmpty() || text.length() > MAX_PENDING) return;
        finishThen(() -> {
            pastedWord = true;
            raw.append(text);
            refresh();
        });
    }

    private void refresh() {
        refresh(TYPE_LOOKUP_MS);
    }

    // One speculative lookup. All delivery and adoption happens on the UI
    // thread. Nothing is shown, committed or cached for an unconfirmed tap.
    private static final class Press {
        final Request request;
        Runnable latest;
        boolean accepted;
        Press(Request request) { this.request = request; }
    }
    private Press press;
    private final Runnable expirePress = this::discardPress;

    private void discardPress() {
        main.removeCallbacks(expirePress);
        if (press == null) return;
        press = null;
        if (searchSignal != null) searchSignal.cancel();
        pendingDisplay.clear();
        pendingRead.clear();
    }

    private void prepareLetter(String letter) {
        discardPress();
        if (letter == null || destroyed || finishing || protectedField || english || pastedWord
                || raw.length() >= MAX_PENDING || candidateLookupPending || keyboard.hasActionPanel()
                || prefs.flag("strict", false) || prefs.flag("jamo", false) || dictionary.isBusy()) return;
        var state = dictionary.state();
        if (state.count() == 0 || state.basicOnly() || !state.phase().isEmpty() || !state.error().isEmpty()) return;
        Request next = request(java.text.Normalizer.normalize(raw.toString() + letter,
                java.text.Normalizer.Form.NFC), state);
        if (completedLookups.get(next.cacheKey(), next.revision, state, false) != null) return;
        main.removeCallbacks(prepareInitials);
        if (warming != null) { warming.cancel(); warming = null; }
        press = new Press(next);
        main.postDelayed(expirePress, 650);
        search(next, false, found -> applyLookup(next, found), press);
    }

    private void deliver(Press owner, Runnable update) {
        pendingDisplay.submit(() -> {
            if (owner == null || owner.accepted) update.run();
            else if (press == owner) owner.latest = update;
        });
    }

    private void refresh(int lookupDelay) {
        Press ready = press;
        if (ready != null && !dictionary.isBusy() && ready.request.equals(request())) {
            main.removeCallbacks(expirePress);
            press = null;
            ready.accepted = true;
            // Keep the reader and queued callbacks. The previous generation
            // had completed before this press and its signal was cancelled.
            resetResults();
        } else {
            ready = null;
            invalidate();
        }
        String spelling = raw.toString();
        boolean jamo = !pastedWord && prefs.flag("jamo", false);
        boolean roman = prefs.flag("roman", true) || prefs.flag("strict", false);
        mechanical = jamo ? Romanizer.standalone(spelling, prefs.scheme())
                : roman ? Romanizer.compose(spelling, prefs.scheme(), prefs.codaMode()) : "";
        InputConnection input = getCurrentInputConnection();
        if (input != null) input.setComposingText(mechanical.isEmpty() ? spelling : mechanical, 1);
        Request request = request();
        candidateLookupPending = request != null;
        if (ready != null) {
            Runnable update = ready.latest;
            ready.latest = null;
            if (update != null && ready.request.equals(request)) {
                update.run();
                return;
            }
            if (ready.request.equals(request)) {
                display();
                return;
            }
            invalidate();
            request = request();
            candidateLookupPending = request != null;
        }
        if (applyCompletedLookup(request)) return;
        // Present the mechanical candidate before looking up a cold spelling.
        // The result stages below still supply the same dictionary entries.
        scheduleLookup(request, lookupDelay);
        display();
    }

    private boolean applyCompletedLookup(Request request) {
        if (request == null) return false;
        List<DictionaryStore.Hit> cached = completedLookups.get(request.cacheKey(), request.revision,
                dictionary.state(), dictionary.isBusy());
        if (cached == null) return false;
        candidateLookupPending = false;
        applyLookup(request, cached);
        return true;
    }

    private void applyLookup(Request request, List<DictionaryStore.Hit> found) {
        hits = found;
        hitRevision = request.revision;
        display();
    }

    private void scheduleLookup(Request request, int delayMillis) {
        if (request == null) return;
        // Start the reader while the UI constructs the mechanical choices.
        // Results return on the main looper, after this refresh has finished.
        lookup = () -> search(request, false, found -> applyLookup(request, found));
        if (delayMillis == 0) { lookup.run(); lookup = null; }
        else main.postDelayed(lookup, delayMillis);
    }

    private Request request() {
        DictionaryStore.State state = dictionary.state();
        if (prefs.flag("strict", false) || (!pastedWord && (prefs.flag("jamo", false) || english))
                || protectedField || (!dictionary.hasSearchableWords() && !dictionary.hasFastHanja()) || raw.length() == 0) return null;
        return request(java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFC), state);
    }

    private Request request(String text, DictionaryStore.State state) {
        boolean hangul = text.codePoints().anyMatch(Hangul::isSyllable);
        return new Request(text, prefs.scheme(), hangul || prefs.flag("roman", true),
                prefs.flag("pinyin", true), prefs.flag("loan", true), prefs.flag("japanese", true), state.revision(), generation, fuzzyConfig,
                prefs.scheme() == Romanizer.Scheme.RR2000 && prefs.codaMode() == Romanizer.CodaMode.DIRECT);
    }

    // Speculate only on fixed lower-case letters, never on user text. The
    // existing revision/settings-aware cache is the sole owner of the results.
    private void scheduleInitials() {
        if (destroyed || raw.length() != 0) return;
        main.removeCallbacks(prepareInitials);
        warmRetries = 0;
        main.postDelayed(prepareInitials, 350);
    }

    private void warmNextInitial() {
        if (destroyed || warming != null || finishing || raw.length() != 0 || protectedField || english
                || prefs.flag("strict", false) || prefs.flag("jamo", false)) return;
        var state = dictionary.state();
        if (dictionary.isBusy()) {
            // The searchable notification can precede the end of the import.
            if (++warmRetries <= 6) main.postDelayed(prepareInitials, 500);
            return;
        }
        if (state.basicOnly() || state.count() == 0 || !state.phase().isEmpty() || !state.error().isEmpty()) return;
        var first = request("a", state);
        for (char ch = 'a'; ch <= 'z'; ch++) {
            var key = new CompletedCandidateLookups.Key(String.valueOf(ch), first.scheme, first.roman,
                    first.pinyin, first.loan, first.japanese, first.fuzzy, first.directCodas);
            if (completedLookups.get(key, state.revision(), state, false) != null) continue;
            var signal = new CancellationSignal();
            warming = signal;
            // At most one speculative request exists. A real keystroke cancels
            // it, and the next letter is submitted only after another idle gap.
            reads.execute(() -> {
                List<DictionaryStore.Hit> result = null;
                try {
                    if (!signal.isCanceled() && !dictionary.isBusy())
                        result = InitialLookup.compute(dictionary, key, state.revision(), signal);
                } catch (RuntimeException unavailable) {
                    // The foreground path will retry. Never cache partial data.
                }
                var complete = result;
                main.post(() -> {
                    if (warming != signal) return;
                    warming = null;
                    if (destroyed || signal.isCanceled() || complete == null || dictionary.isBusy()
                            || !state.equals(dictionary.state())) return;
                    completedLookups.put(key, state.revision(), state, false, complete);
                    main.postDelayed(prepareInitials, 32);
                });
            });
            return;
        }
    }

    private void search(Request request, boolean exactOnly, Consumer<List<DictionaryStore.Hit>> apply) {
        discardPress();
        search(request, exactOnly, apply, null);
    }

    private void search(Request request, boolean exactOnly, Consumer<List<DictionaryStore.Hit>> apply, Press owner) {
        if (searchSignal != null) searchSignal.cancel();
        CancellationSignal signal = new CancellationSignal();
        searchSignal = signal;
        pendingDisplay.clear();
        // Commit lookups must not be replaced by ordinary typing or a preview.
        pendingRead.clear();
        Executor dispatch = exactOnly ? reads : pendingRead::submit;
        dispatch.execute(() -> {
            if (signal.isCanceled() || request.generation != generation) return;
            List<DictionaryStore.Hit> fast = Collections.emptyList();
            if (!exactOnly) {
                try {
                    fast = dictionary.findFastHanja(request.text, request.pinyin, request.japanese, request.fuzzy, signal);
                } catch (RuntimeException unavailable) {
                    if (signal.isCanceled()) return;
                    fast = dictionary.findFastHanja(request.text, request.pinyin);
                    android.util.Log.w("RomanIME", "Fast Japanese lookup failed", unavailable);
                }
                List<DictionaryStore.Hit> available = fast;
                if (request.roman && !signal.isCanceled()) {
                    try {
                        List<DictionaryStore.Hit> romanPreview = dictionary.previewRomanExact(
                                request.text, request.revision);
                        if (!romanPreview.isEmpty()) {
                            // This snapshot is for early display only. The combined
                            // normal and fuzzy searches below still decide full order.
                            var early = new java.util.LinkedHashMap<Candidate, DictionaryStore.Hit>();
                            for (var hit : fast) early.put(hit.candidate(), hit);
                            for (var hit : romanPreview) early.putIfAbsent(hit.candidate(), hit);
                            available = new ArrayList<>(early.values());
                        }
                    } catch (RuntimeException unavailable) {
                        if (signal.isCanceled()) return;
                        android.util.Log.w("RomanIME", "Fast Roman lookup unavailable", unavailable);
                    }
                }
                List<DictionaryStore.Hit> preview = available;
                if (!preview.isEmpty()) deliver(owner, () -> {
                    if (request.generation != generation || signal.isCanceled()) return;
                    if (dictionary.state().revision() == request.revision && !hits.equals(preview)) {
                        hits = preview;
                        display();
                    }
                });
            }
            if (signal.isCanceled() || request.generation != generation) return;
            List<DictionaryStore.Hit> result;
            boolean normalSucceeded = true;
            try {
                result = dictionary.find(request.text, request.scheme, request.roman, request.pinyin,
                        request.loan, request.japanese, exactOnly, request.revision, request.fuzzy, signal, request.directCodas);
            } catch (RuntimeException unavailable) {
                if (signal.isCanceled()) return;
                android.util.Log.w("RomanIME", "Normal dictionary lookup failed", unavailable);
                result = exactOnly ? dictionary.findFastHanja(request.text, request.pinyin) : fast;
                normalSucceeded = false;
            }
            List<DictionaryStore.Hit> normal = result;
            if (signal.isCanceled() || request.generation != generation) return;
            if (exactOnly) {
                main.post(() -> {
                    if (request.generation != generation || signal.isCanceled()) return;
                    apply.accept(dictionary.state().revision() == request.revision ? normal : Collections.emptyList());
                });
                return;
            }
            if (!request.fuzzy.enabled(FuzzyConfig.MASTER)) {
                finishLookup(owner, request, signal, apply, normal, normalSucceeded);
                return;
            }
            deliver(owner, () -> {
                if (request.generation == generation && !signal.isCanceled()
                        && dictionary.state().revision() == request.revision) apply.accept(normal);
            });
            List<DictionaryStore.Hit> complete = normal;
            boolean cacheable = normalSucceeded;
            try {
                List<DictionaryStore.Hit> combined = dictionary.findFuzzy(request.text, request.scheme, request.roman,
                        request.pinyin, request.loan, request.japanese, request.revision, request.fuzzy, normal, signal);
                if (!combined.isEmpty()) complete = combined;
            } catch (RuntimeException unavailable) {
                cacheable = false;
            }
            if (!signal.isCanceled()) finishLookup(owner, request, signal, apply, complete, cacheable);
        });
    }

    // Publish final ranking, cache and completion in one UI turn so the strip
    // and an open expanded panel do not render the final list twice.
    private void finishLookup(Press owner, Request request, CancellationSignal signal, Consumer<List<DictionaryStore.Hit>> apply,
                              List<DictionaryStore.Hit> result, boolean cacheable) {
        deliver(owner, () -> {
            if (request.generation != generation || signal.isCanceled()) return;
            DictionaryStore.State state = dictionary.state();
            if (state.revision() != request.revision) return;
            if (cacheable) completedLookups.put(request.cacheKey(), request.revision, state, dictionary.isBusy(), result);
            candidateLookupPending = false;
            apply.accept(result);
        });
    }

    private void display() {
        if (keyboard == null) return;
        String spelling = raw.toString();
        keyboard.setRawInput(spelling);
        List<Candidate> list = new ArrayList<>(hits.size()+3);
        Map<Candidate, Integer> badges = new IdentityHashMap<>(hits.size()+3);
        int mask = 0;
        if (prefs.flag("badge.enabled", true)) {
            if (prefs.flag("badge.pinyin", true)) mask |= DictionaryStore.PINYIN_BADGE;
            if (prefs.flag("badge.loan", true)) mask |= DictionaryStore.LOAN_BADGE;
            if (prefs.flag("badge.japanese", true)) mask |= DictionaryStore.JAPANESE_BADGE;
        }
        var codaMode = prefs.codaMode();
        boolean rr = prefs.scheme() == Romanizer.Scheme.RR2000 && codaMode.compatible() && !prefs.flag("jamo", false);
        // Raw spelling and composition are constant within a single generation.
        if (rr && alternativesMode != codaMode) {
            alternatives = Romanizer.inputAlternatives(spelling, mechanical, codaMode);
            alternativesMode = codaMode;
        }
        for (Candidates.Row row : Candidates.rows(spelling, mechanical, hits, rr ? alternatives : List.of(),
                rr && codaMode == Romanizer.CodaMode.DIRECT)) {
            list.add(row.candidate());
            badges.put(row.candidate(), row.badges() & mask);
        }
        keyboard.setCandidates(list, c -> commit(c.output(prefs.output()), ""), this::candidateMenu,
                item -> badges.getOrDefault(item, 0), !candidateLookupPending);
    }

    private void finishWord(String suffix) { finishWith(value -> commit(value, suffix)); }

    private void finishThen(Runnable task) {
        if (raw.length() == 0) { dismissPanel(); task.run(); return; }
        finishWith(value -> { commit(value, ""); task.run(); });
    }

    private void finishWith(Consumer<String> consume) {
        if (raw.length() == 0) { consume.accept(""); return; }
        Request request = request();
        if (request == null || request.revision == hitRevision) {
            consume.accept(best(hits));
            return;
        }
        if (lookup != null) main.removeCallbacks(lookup);
        finishing = true;
        search(request, true, found -> {
            finishing = false;
            consume.accept(best(found));
            while (!finishing && !deferred.isEmpty()) action(deferred.removeFirst());
        });
    }

    private String best(List<DictionaryStore.Hit> candidates) {
        for (DictionaryStore.Hit hit : candidates)
            if (hit.exact() && hit.candidate().variant() >= 0) return hit.candidate().output(prefs.output());
        return mechanical.isEmpty() ? raw.toString() : mechanical;
    }

    private boolean rrSpelling() {
        return prefs.scheme() == Romanizer.Scheme.RR2000 && prefs.codaMode().compatible();
    }

    private void showBoundaries() {
        if (keyboard == null || raw.length() == 0 || protectedField || english
                || prefs.flag("jamo", false)) return;
        String composed = mechanical.isEmpty() && raw.chars().allMatch(Hangul::isSyllable)
                ? raw.toString() : mechanical;
        if (composed.isEmpty()) return;
        panelGeneration++;
        keyboard.showPanel("分字 · " + composed, stack -> {
            keyboard.textAction(stack, composed, () -> commit(composed, ""));
            for (String word : Romanizer.alternateBoundaries(composed))
                keyboard.textAction(stack, word, () -> commit(word, ""));
            if (rrSpelling() && prefs.codaMode() != Romanizer.CodaMode.DIRECT)
                for (String word : Romanizer.alternateCodas(composed))
                    keyboard.textAction(stack, word, () -> commit(word, ""));
        });
    }

    private void commit(String value, String suffix) {
        if (finishing) return;
        InputConnection input = getCurrentInputConnection();
        if (input != null && (!value.isEmpty() || !suffix.isEmpty() || raw.length() > 0)) {
            if (suffix.equals("\t")) {
                if (raw.length() > 0) input.commitText(value, 1);
                keyEvent(KeyEvent.KEYCODE_TAB);
            } else if (!input.commitText(value + suffix, 1) && (value + suffix).length() == 1) {
                sendKeyChar((value + suffix).charAt(0));
            }
        }
        clearWord();
    }

    private void cancel() {
        InputConnection input = getCurrentInputConnection();
        if (input != null && raw.length() > 0) input.commitText("", 1);
        reset();
    }

    private void enter() {
        if (sendDefaultEditorAction(true)) return;
        InputConnection input = getCurrentInputConnection();
        if (input != null && !input.commitText("\n", 1)) keyEvent(KeyEvent.KEYCODE_ENTER);
    }

    private void keyEvent(int key) {
        InputConnection connection = getCurrentInputConnection();
        if (connection == null) return;
        connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key));
        connection.sendKeyEvent(new KeyEvent(KeyEvent.ACTION_UP, key));
    }

    private void invalidate() {
        discardPress();
        generation++;
        main.removeCallbacks(prepareInitials);
        if (warming != null) {
            warming.cancel();
            warming = null;
        }
        pendingRead.clear();
        pendingDisplay.clear();
        if (searchSignal != null) searchSignal.cancel();
        if (lookup != null) main.removeCallbacks(lookup);
        resetResults();
    }

    private void resetResults() {
        alternativesMode = null;
        alternatives = Collections.emptyList();
        hits = Collections.emptyList();
        hitRevision = -1;
        candidateLookupPending = false;
    }

    private void clearWord() {
        raw.setLength(0);
        pastedWord = false;
        mechanical = "";
        invalidate();
        dismissPanel();
        display();
        scheduleInitials();
    }

    private void reset() {
        finishing = false;
        deferred.clear();
        clearWord();
    }

    private boolean dismissPanel() {
        panelGeneration++;
        return keyboard != null && keyboard.closePanel();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && dismissPanel()) return true;
        if (event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed()
                || english || protectedField || !isInputViewShown()) return super.onKeyDown(keyCode, event);
        switch (keyCode) {
            case KeyEvent.KEYCODE_DEL: action("backspace"); return true;
            case KeyEvent.KEYCODE_ENTER: action("enter"); return true;
            case KeyEvent.KEYCODE_TAB:
                if (raw.length() == 0) break;
                action("tab");
                return true;
            case KeyEvent.KEYCODE_ESCAPE:
                if (raw.length() == 0) break;
                action("cancel");
                return true;
            default:
                int cp = event.getUnicodeChar();
                if (cp == '\'') { action("boundary:" + (char) cp); return true; }
                if (cp >= 32 && cp <= Character.MAX_CODE_POINT) {
                    action("text:" + new String(Character.toChars(cp)));
                    return true;
                }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void candidateMenu(Candidate item) {
        Request request = request();
        boolean literalHangul = item.word().contentEquals(raw)
                && java.text.Normalizer.normalize(item.word(), java.text.Normalizer.Form.NFC)
                        .codePoints().anyMatch(Hangul::isSyllable);
        if (prefs.flag("conjugation", true) && item.word().equals("다")) {
            panelGeneration++;
            keyboard.showPanel("选择词尾", stack -> {
                for (String ending : BuiltinPredicates.ENDINGS)
                    keyboard.textAction(stack, ending, () -> commit(ending, ""));
            });
            return;
        }
        if (prefs.flag("conjugation", true) && item.segments().isEmpty()
                && (item.word().equals(mechanical) || literalHangul)) {
            Candidate predicate = Candidates.menuPredicate(item, hits, raw.toString(), prefs.scheme(), !literalHangul);
            if (predicate != null) {
                menu(predicate);
                return;
            }
            if (Candidates.hasExactNonPredicate(item, hits)) {
                showPlainCandidateMenu(item);
                return;
            }
        } else {
            menu(item);
            return;
        }
        if (request == null || !menuCodas(item).isEmpty()) {
            showPlainCandidateMenu(item);
            return;
        }
        long ticket = ++panelGeneration;
        keyboard.showPanel(item.word(), stack -> keyboard.note(stack, "读取词条…"));
        Runnable timeout = () -> {
            if (ticket == panelGeneration) showPlainCandidateMenu(item);
        };
        main.postDelayed(timeout, 1800);
        reads.execute(() -> {
            Candidate verb = null;
            long revision = dictionary.state().revision();
            if (request.generation == generation) {
                try {
                    var matches = dictionary.find(request.text, request.scheme, request.roman, false,
                            false, true, revision);
                    verb = Candidates.menuPredicate(item, matches, request.text, request.scheme, false);
                } catch (RuntimeException unavailable) {
                    // The fixed candidate can still be submitted in its original form.
                }
            }
            Candidate result = verb;
            main.post(() -> {
                main.removeCallbacks(timeout);
                if (ticket != panelGeneration) return;
                if (request.generation != generation) {
                    dismissPanel();
                    return;
                }
                if (result != null) {
                    hitRevision = revision;
                    menu(result);
                } else showPlainCandidateMenu(item);
            });
        });
    }

    private List<String> menuCodas(Candidate item) {
        if (!rrSpelling() || !item.segments().isEmpty() || prefs.flag("jamo", false)) return List.of();
        return Romanizer.menuCodaAlternatives(raw.toString(), item.word(), mechanical, prefs.codaMode());
    }

    private void showPlainCandidateMenu(Candidate item) {
        if (item.entryId() != 0 || canConjugate(item)) {
            menu(item);
        } else {
            keyboard.showPanel(item.word(), stack -> {
                keyboard.textAction(stack, "输出谚文  " + item.word(), () -> commit(item.word(), ""));
                for (String word : menuCodas(item))
                    keyboard.textAction(stack, word, () -> commit(word, ""));
            });
        }
    }

    private static String predicatePos(Candidate item) {
        return Candidates.predicatePos(item);
    }

    private boolean canConjugate(Candidate item) {
        return prefs.flag("conjugation", true) && Conjugator.supports(item.word(), predicatePos(item));
    }

    private void menu(Candidate item) {
        if (keyboard == null || finishing || raw.length() == 0) return;
        boolean origins = prefs.flag("origins", true) && !item.origin().isEmpty();
        boolean verbs = canConjugate(item);
        List<String> codas = menuCodas(item);
        if (!origins && !verbs && item.entryId() == 0 && codas.isEmpty()) return;
        panelGeneration++;
        keyboard.showPanel(item.word(), stack -> {
            if (verbs) keyboard.textAction(stack, "活用", () -> {
                if (BuiltinPredicates.find(item.word()) != null || item.entryId() == 0) {
                    openBuiltinForms(item);
                } else loadDetail(item, true);
            });
            keyboard.textAction(stack, "输出谚文  " + item.word(), () -> commit(item.word(), ""));
            if (origins) {
                String source = item.origin();
                keyboard.textAction(stack, "输出词源  " + source, () -> commit(source, ""));
                if (prefs.flag("mixedHanja", false)) {
                    item.segments().stream().filter(piece -> piece.kind() == Origin.Kind.LOAN)
                            .map(Origin.Segment::spelling).distinct().filter(value -> !value.equals(source))
                            .forEach(value -> keyboard.textAction(stack, "输出外来语原文  " + value,
                                    () -> commit(value, "")));
                }
                if (item.segments().stream().anyMatch(piece -> piece.kind() == Origin.Kind.HANJA)) {
                    keyboard.textAction(stack, "谚文及词源  " + item.word() + "(" + source + ")",
                            () -> commit(item.word() + "(" + source + ")", ""));
                    keyboard.textAction(stack, "词源及谚文  " + source + "(" + item.word() + ")",
                            () -> commit(source + "(" + item.word() + ")", ""));
                }
            }
            if (item.entryId() != 0) keyboard.textAction(stack, "查看词义和来源", () -> loadDetail(item, false));
            for (String word : codas) keyboard.textAction(stack, word, () -> commit(word, ""));
        });
    }

    private void loadDetail(Candidate item, boolean verbs) {
        long ticket = ++panelGeneration;
        long revision = hitRevision;
        keyboard.showPanel(item.word(), stack -> keyboard.note(stack, "读取词条…"));
        reads.execute(() -> {
            List<DictionaryStore.Detail> result;
            try { result = dictionary.details(item, revision); }
            catch (RuntimeException unavailable) { result = Collections.emptyList(); }
            List<DictionaryStore.Detail> details = result;
            main.post(() -> {
                if (ticket != panelGeneration || raw.length() == 0) return;
                if (verbs) showForms(item, details);
                else showMeaning(item, details);
            });
        });
    }

    private void showMeaning(Candidate item, List<DictionaryStore.Detail> details) {
        keyboard.showPanel(item.word(), stack -> {
            keyboard.textAction(stack, "候选操作", () -> menu(item));
            if (details.isEmpty()) {
                if (!item.definition().isEmpty()) keyboard.note(stack, item.definition());
                return;
            }
            Set<String> displayedOrigins = new LinkedHashSet<>();
            Set<String> displayedSenses = new LinkedHashSet<>();
            for (DictionaryStore.Detail detail : details) {
                String label = detail.pos();
                if (!detail.homonym().isEmpty()) label += " · 同形词 " + detail.homonym();
                if (!detail.target().isEmpty()) label += " · " + detail.target();
                if (!label.isEmpty()) keyboard.note(stack, label);
                if (!detail.origin().isEmpty() && displayedOrigins.add(detail.origin()))
                    keyboard.note(stack, detail.origin());
                if (!detail.language().isEmpty()) keyboard.note(stack, "词源语言  " + detail.language());
                if (!detail.nativeStatus().isEmpty()) keyboard.note(stack, detail.nativeStatus());
                for (DictionaryStore.Sense sense : detail.senses()) {
                    if (sense.definition().isEmpty() || !displayedSenses.add(sense.definition().trim())) continue;
                    String number = details.size() > 1 ? Integer.toString(displayedSenses.size()) : sense.number();
                    keyboard.note(stack, (number.isEmpty() ? "" : number + "  ") + sense.definition());
                }
            }
        });
    }

    private void openBuiltinForms(Candidate item) {
        Request lookupRequest = request();
        Candidate source = item;
        for (DictionaryStore.Hit hit : hits) {
            if (hit.exact() && hit.candidate().word().equals(item.word())
                    && Conjugator.supports(item.word(), hit.candidate().pos())) {
                source = hit.candidate();
                break;
            }
        }
        Candidate initial = source;
        Consumer<List<DictionaryStore.Detail>> update = showForms(initial, Collections.emptyList());
        long ticket = panelGeneration;
        long wordGeneration = generation;
        long initialRevision = hitRevision;
        if (initial.entryId() == 0 && lookupRequest == null) return;
        reads.execute(() -> {
            Candidate matched = initial;
            long revision = initialRevision;
            try {
                if (matched.entryId() == 0 && lookupRequest != null && wordGeneration == generation) {
                    revision = lookupRequest.revision;
                    for (DictionaryStore.Hit hit : dictionary.find(lookupRequest.text, lookupRequest.scheme,
                            lookupRequest.roman, false, false, true, revision)) {
                        if (hit.exact() && hit.candidate().word().equals(item.word())
                                && Conjugator.supports(item.word(), hit.candidate().pos())) {
                            matched = hit.candidate();
                            break;
                        }
                    }
                }
                if (matched.entryId() == 0) return;
                List<DictionaryStore.Detail> details = dictionary.details(matched, revision);
                long resultRevision = revision;
                main.post(() -> {
                    if (ticket == panelGeneration && wordGeneration == generation
                            && resultRevision == dictionary.state().revision() && !details.isEmpty())
                        update.accept(details);
                });
            } catch (RuntimeException unavailable) {
                // The built-in forms remain available.
            }
        });
    }

    private Consumer<List<DictionaryStore.Detail>> showForms(Candidate item, List<DictionaryStore.Detail> initialDetails) {
        long ticket = ++panelGeneration;
        LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        class FormPanel {
            Conjugator.Style style = prefs.style();
            boolean honorific;
            List<DictionaryStore.Detail> details = initialDetails;
            Set<Conjugator.Form> displayed = Collections.emptySet();

            void render(Conjugator.Style selected, boolean respectful) {
                style = selected;
                honorific = respectful;
                Set<Conjugator.Form> forms = Candidates.forms(item, details, style, honorific);
                if (forms.equals(displayed)) return;
                displayed = forms;
                rows.removeAllViews();
                for (Conjugator.Form form : forms)
                    keyboard.conjugationRow(rows, form.label(), item, form.text(),
                            () -> commit(item.output(form.text(), prefs.output()), ""));
            }
        }
        FormPanel panel = new FormPanel();
        keyboard.showPanel(item.word() + " · 活用",
                controls -> keyboard.conjugationControls(controls, panel.style, panel::render),
                stack -> stack.addView(rows));
        panel.render(panel.style, false);
        return details -> {
            if (ticket != panelGeneration) return;
            panel.details = details;
            panel.render(panel.style, panel.honorific);
        };
    }
}
