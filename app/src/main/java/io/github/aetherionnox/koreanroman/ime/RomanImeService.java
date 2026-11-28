package io.github.aetherionnox.koreanroman.ime;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.view.inputmethod.InputMethodManager;

import io.github.aetherionnox.koreanroman.Prefs;
import io.github.aetherionnox.koreanroman.SettingsActivity;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class RomanImeService extends InputMethodService {
    private static final int MAX_PENDING = 160;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService reads = Executors.newSingleThreadExecutor();
    private final ArrayDeque<String> deferred = new ArrayDeque<>();
    private final StringBuilder raw = new StringBuilder();
    private Prefs prefs;
    private DictionaryStore dictionary;
    private KeyboardView keyboard;
    private boolean english, protectedField, finishing, pastedWord;
    private String mechanical = "";
    private List<DictionaryStore.Hit> hits = Collections.emptyList();
    private long hitRevision = -1;
    private volatile long generation;
    private long panelGeneration;
    private Runnable lookup;
    private final SharedPreferences.OnSharedPreferenceChangeListener keyboardPositionChanged =
            (ignored, key) -> {
                if (Prefs.KEYBOARD_OFFSET.equals(key) && keyboard != null) {
                    keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
                }
            };

    private record Request(String text, Romanizer.Scheme scheme, boolean roman, boolean pinyin,
                           boolean loan, long revision, long generation) {}

    @Override public void onCreate() {
        super.onCreate();
        prefs = new Prefs(this);
        prefs.observe(keyboardPositionChanged);
        dictionary = DictionaryStore.get(this);
    }

    @Override public View onCreateInputView() {
        keyboard = new KeyboardView(this, this::action, prefs::setKeyboardOffsetPx);
        keyboard.setCapsLock(prefs.flag("capsLock", false));
        keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
        mode();
        display();
        return keyboard;
    }

    @Override public boolean onEvaluateFullscreenMode() { return false; }

    @Override public void onStartInput(EditorInfo editor, boolean restarting) {
        super.onStartInput(editor, restarting);
        reset();
        protectedField = requiresEnglish(editor.inputType);
        mode();
    }

    @Override public void onStartInputView(EditorInfo editor, boolean restarting) {
        super.onStartInputView(editor, restarting);
        if (keyboard != null) keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
        mode();
        if (raw.length() > 0) refresh();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        super.onFinishInputView(finishingInput);
        reset();
    }

    @Override public void onFinishInput() {
        super.onFinishInput();
        reset();
    }

    @Override public void onDestroy() {
        prefs.stopObserving(keyboardPositionChanged);
        invalidate();
        reads.shutdownNow();
        super.onDestroy();
    }

    @Override public void onUpdateSelection(int oldStart, int oldEnd, int start, int end,
                                            int composingStart, int composingEnd) {
        super.onUpdateSelection(oldStart, oldEnd, start, end, composingStart, composingEnd);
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
            case "language" -> {
                if (!protectedField) finishThen(() -> { english = !english; mode(); });
            }
            case "jamo" -> finishThen(() -> {
                prefs.set("jamo", !prefs.flag("jamo", false));
                if (!protectedField) english = false;
                mode();
            });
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
            } else refresh();
            return;
        }
        if (!protectedField) {
            CharSequence selected = input.getSelectedText(0);
            if (selected != null && selected.length() > 0) { input.commitText("", 1); return; }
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
        invalidate();
        String spelling = raw.toString();
        boolean jamo = !pastedWord && prefs.flag("jamo", false);
        boolean roman = prefs.flag("roman", true) || prefs.flag("strict", false);
        mechanical = jamo ? Romanizer.standalone(spelling, prefs.scheme())
                : roman ? Romanizer.compose(spelling, prefs.scheme()) : "";
        InputConnection input = getCurrentInputConnection();
        if (input != null) input.setComposingText(mechanical.isEmpty() ? spelling : mechanical, 1);
        display();
        Request request = request();
        if (request == null) return;
        lookup = () -> search(request, false, found -> {
            hits = found;
            hitRevision = request.revision;
            display();
        });
        main.postDelayed(lookup, 32);
    }

    private Request request() {
        DictionaryStore.State state = dictionary.state();
        if (prefs.flag("strict", false) || (!pastedWord && (prefs.flag("jamo", false) || english))
                || protectedField || state.count() == 0 || raw.length() == 0) return null;
        return new Request(raw.toString(), prefs.scheme(), prefs.flag("roman", true),
                prefs.flag("pinyin", true), prefs.flag("loan", true), state.revision(), generation);
    }

    private void search(Request request, boolean exactOnly, Consumer<List<DictionaryStore.Hit>> apply) {
        reads.execute(() -> {
            if (request.generation != generation) return;
            List<DictionaryStore.Hit> result;
            try {
                result = dictionary.find(request.text, request.scheme, request.roman, request.pinyin,
                        request.loan, exactOnly, request.revision);
            } catch (RuntimeException unavailable) {
                result = Collections.emptyList();
            }
            List<DictionaryStore.Hit> found = result;
            main.post(() -> {
                if (request.generation == generation)
                    apply.accept(dictionary.state().revision() == request.revision ? found : Collections.emptyList());
            });
        });
    }

    private void display() {
        if (keyboard == null) return;
        List<Candidate> list = new ArrayList<>();
        if (raw.length() > 0) {
            for (DictionaryStore.Hit hit : hits) if (hit.preferred()) list.add(hit.candidate());
            String plain = plainHeadword(hits);
            Candidate plainCandidate = null;
            if (!plain.isEmpty()) {
                plainCandidate = hits.stream().filter(DictionaryStore.Hit::exact).map(DictionaryStore.Hit::candidate)
                        .filter(c -> c.word().equals(plain) && c.segments().isEmpty())
                        .findFirst().orElseGet(() -> Candidate.plain(plain));
                list.add(plainCandidate);
            }
            for (DictionaryStore.Hit hit : hits) {
                Candidate candidate = hit.candidate();
                if (hit.exact() && !hit.preferred() && candidate != plainCandidate) list.add(candidate);
            }
            if (!mechanical.isEmpty() && list.stream().noneMatch(c -> c.word().equals(mechanical)))
                list.add(Candidate.plain(mechanical));
            String literal = raw.toString();
            if (list.stream().noneMatch(c -> c.word().equals(literal))) list.add(Candidate.plain(literal));
            for (DictionaryStore.Hit hit : hits) if (!hit.exact() && !hit.preferred()) list.add(hit.candidate());
        }
        keyboard.setCandidates(list, c -> commit(c.output(prefs.output()), ""), this::menu);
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

    private String plainHeadword(List<DictionaryStore.Hit> candidates) {
        for (DictionaryStore.Hit hit : candidates)
            if (hit.exact() && hit.candidate().variant() >= 0) return hit.candidate().word();
        return mechanical;
    }

    private String best(List<DictionaryStore.Hit> candidates) {
        for (DictionaryStore.Hit hit : candidates)
            if (hit.exact() && hit.candidate().variant() >= 0) return hit.candidate().output(prefs.output());
        return mechanical.isEmpty() ? raw.toString() : mechanical;
    }

    private void showBoundaries() {
        if (keyboard == null || raw.length() == 0 || protectedField || english || prefs.flag("jamo", false)) return;
        String primary = plainHeadword(hits);
        if (primary.isEmpty()) return;
        java.util.Set<String> spellings = new java.util.LinkedHashSet<>();
        spellings.add(primary);
        if (!mechanical.isEmpty()) spellings.add(mechanical);
        spellings.addAll(Romanizer.alternateBoundaries(primary));
        if (!mechanical.isEmpty()) spellings.addAll(Romanizer.alternateBoundaries(mechanical));
        panelGeneration++;
        keyboard.showPanel("分字 · " + primary, stack -> {
            for (String word : spellings)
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
        generation++;
        if (lookup != null) main.removeCallbacks(lookup);
        hits = Collections.emptyList();
        hitRevision = -1;
    }

    private void clearWord() {
        raw.setLength(0);
        pastedWord = false;
        mechanical = "";
        invalidate();
        dismissPanel();
        display();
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
                if (cp == '-' || cp == '\'') { action("boundary:" + (char) cp); return true; }
                if (cp >= 32 && cp <= Character.MAX_CODE_POINT) {
                    action("text:" + new String(Character.toChars(cp)));
                    return true;
                }
        }
        return super.onKeyDown(keyCode, event);
    }

    private void menu(Candidate item) {
        if (keyboard == null || finishing || raw.length() == 0) return;
        boolean origins = prefs.flag("origins", true) && !item.origin().isEmpty();
        boolean verbs = prefs.flag("conjugation", true) && Conjugator.supports(item.word(), item.pos());
        if (!origins && !verbs && item.entryId() == 0) return;
        panelGeneration++;
        keyboard.showPanel(item.word(), stack -> {
            if (verbs) keyboard.textAction(stack, "活用", () -> loadDetail(item, true));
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
        });
    }

    private void loadDetail(Candidate item, boolean verbs) {
        long ticket = ++panelGeneration;
        long revision = hitRevision;
        keyboard.showPanel(item.word(), stack -> keyboard.note(stack, "读取词条…"));
        reads.execute(() -> {
            List<DictionaryStore.Detail> result;
            try {
                if (verbs) {
                    DictionaryStore.Detail detail = dictionary.detail(item.entryId(), revision);
                    result = detail == null ? Collections.emptyList() : Collections.singletonList(detail);
                } else result = dictionary.details(item, revision);
            } catch (RuntimeException unavailable) {
                result = Collections.emptyList();
            }
            List<DictionaryStore.Detail> details = result;
            main.post(() -> {
                if (ticket != panelGeneration || raw.length() == 0) return;
                if (verbs) showForms(item, details.isEmpty() ? null : details.get(0));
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

    private void showForms(Candidate item, DictionaryStore.Detail detail) {
        Conjugator.Style style = prefs.style();
        boolean honorific = prefs.flag("honorific", false);
        List<String> attested = detail == null ? Collections.emptyList() : detail.forms();
        List<Conjugator.Form> forms = Conjugator.forms(item.word(), item.pos(), attested, style, honorific);
        keyboard.showPanel(item.word() + " · 活用", stack -> {
            keyboard.textAction(stack, "语体  " + style.label + (honorific ? " · 主语敬语" : ""),
                    () -> showStyles(item, detail));
            for (Conjugator.Form form : forms)
                keyboard.conjugationRow(stack, form.label(), item, form.text(),
                        () -> commit(item.output(form.text(), prefs.output()), ""));
        });
    }

    private void showStyles(Candidate item, DictionaryStore.Detail detail) {
        keyboard.showPanel("活用语体", stack -> {
            for (Conjugator.Style style : Conjugator.Style.values())
                keyboard.textAction(stack, style.label, () -> {
                    prefs.set("style", style);
                    showForms(item, detail);
                });
            boolean honorific = prefs.flag("honorific", false);
            keyboard.textAction(stack, honorific ? "关闭主语敬语 -(으)시" : "启用主语敬语 -(으)시", () -> {
                prefs.set("honorific", !honorific);
                showForms(item, detail);
            });
        });
    }
}
