package io.github.aetherionnox.koreanroman.ime;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.ShapeDrawable;
import android.graphics.drawable.shapes.Shape;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityManager;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Switch;

import io.github.aetherionnox.koreanroman.core.Conjugator;
import android.widget.Toast;

import io.github.aetherionnox.koreanroman.Prefs;
import io.github.aetherionnox.koreanroman.UiLanguage;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.Locale;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.function.IntConsumer;

@android.annotation.SuppressLint("ViewConstructor")
final class KeyboardView extends LinearLayout {
    private final Consumer<String> action;
    private Consumer<String> prepareLetter;
    void onLetterDown(Consumer<String> prepare) { prepareLetter = prepare; }
    private BackspaceKey backspaceKey;
    private final FrameLayout keys;
    private final HorizontalScrollView strip;
    private final LinearLayout candidates;
    private final TextView expandCandidates;
    private final LinearLayout keyboard;
    private final LinearLayout toolbar, candidateBar;
    private final FrameLayout topBand;
    private final int candidateHeight;
    private final RubyView.StripMetrics stripMetrics;
    private final Runnable extendStrip = this::fillCandidateStrip;
    private boolean englishMode, standaloneMode, modeLocked;
    private TextView languageKey;
    private String rawInput = "";
    private final TextView scheme, paste;
    private final List<TextView> letterKeys = new ArrayList<>();
    private final int letterHeight, numberHeight;
    private int availableOffsetPx;
    private boolean numberRowEnabled;
    private String currentPage = "letters";
    private TextView capsKey;
    private enum Caps { LOWER, ONCE, LOCKED }
    private Caps englishCaps = Caps.LOWER;
    private Caps koreanCaps = Caps.LOWER;
    private int bottomOffsetPx;

    private static final String[] COMMON_SYMBOLS = {"@#$%&*()-+", "!?;:'\"/_="};
    private static final String[] MORE_SYMBOLS = {"[]{}<>\\|~", "€£¥₩×÷±≠≤≥", "·…—`^「」《》"};
    private Romanizer.Scheme romanScheme = Romanizer.Scheme.RR2000;
    private View panel;
    private ToIntFunction<Candidate> candidateBadges = item -> 0;
    private List<Candidate> candidateItems = Collections.emptyList();
    private List<Candidate> rankedCandidateItems = Collections.emptyList();
    private Romanizer.Scheme drawnCandidateScheme;
    private String drawnCandidateInput = "";
    private Consumer<Candidate> selectCandidate, holdCandidate;
    private boolean candidatesExpanded;
    private LinearLayout expandedCandidateRows;
    private boolean expandedResultsPending;
    private final Set<PanelCandidateKey> expandedInitialKeys = new HashSet<>();

    // The quick and full dictionaries can describe the same displayed choice
    // with different entry IDs or details.
    private record PanelCandidateKey(String word, String origin, String homonym) {
        static PanelCandidateKey of(Candidate item) {
            return new PanelCandidateKey(item.word(), item.origin(), item.homonym());
        }
    }
    private boolean candidateResultsComplete = true;
    private boolean candidateGesture;
    private Runnable pendingCandidateUpdate;

    KeyboardView(Context context, Consumer<String> action, IntConsumer savePosition) {
        super(context);
        this.action = action;
        setOrientation(VERTICAL);
        setLayoutDirection(LAYOUT_DIRECTION_LTR);
        setBackgroundColor(0xFFE9EFF8);
        setPadding(dp(3), dp(3), dp(3), dp(4));
        setClipToPadding(false);
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        letterHeight = dp(landscape ? 38 : 51);
        numberHeight = dp(landscape ? 34 : 42);
        stripMetrics = new RubyView.StripMetrics(context);
        candidateHeight = stripMetrics.height;
        numberRowEnabled = new Prefs(context).flag(Prefs.NUMBER_ROW, false);
        updateAvailableOffset();

        toolbar = row();
        scheme = key(toolbar, "2000", "scheme", "切换罗马字方案", 1.15f, Ui.LIGHT, 13);
        key(toolbar, "UI", "ui-language", UiLanguage.LANGUAGE_NAMES, 0.8f, Ui.LIGHT, 12);
        paste = key(toolbar, "粘贴", "paste", "粘贴查词", 1.1f, Ui.LIGHT, 13);
        key(toolbar, "◉", "picker", "系统输入法切换", 0.8f, Ui.LIGHT, 17);
        key(toolbar, "", "settings", "输入法设置", 0.8f, Ui.LIGHT, 18);
        TextView grip = key(toolbar, "↕", "move-keyboard", "上下拖动键盘", 0.8f, Ui.MUTED, 17);
        grip.setOnClickListener(v -> Toast.makeText(context, t("按住 ↕ 上下拖动键盘"), Toast.LENGTH_SHORT).show());
        grip.setOnTouchListener(new PositionDrag(savePosition));
        topBand = new FrameLayout(context);
        strip = new HorizontalScrollView(context);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFillViewport(true);
        candidates = candidateRow();
        strip.setOnScrollChangeListener((v, x, y, oldX, oldY) -> {
            if (x > oldX && x + v.getWidth() * 3 / 2 >= candidates.getWidth()) queueStripFill();
        });
        strip.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l > or - ol) queueStripFill();
        });
        strip.setBackground(Ui.tile(context, Ui.WHITE, 8));
        strip.addView(candidates, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        candidateBar = row();
        candidateBar.addView(strip, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        expandCandidates = Ui.label(context, "⌄", 24);
        expandCandidates.setBackground(Ui.tile(context, Ui.LIGHT, 7));
        expandCandidates.setFocusable(true);
        expandCandidates.setOnClickListener(v -> action.accept("candidate-panel"));
        expandCandidates.setOnLongClickListener(v -> { action.accept("split"); return true; });
        LayoutParams expandParams = new LayoutParams(dp(38), LayoutParams.MATCH_PARENT);
        expandParams.leftMargin = dp(2);
        candidateBar.addView(expandCandidates, expandParams);
        updateExpandButton();
        FrameLayout.LayoutParams band = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, candidateHeight);
        band.setMargins(dp(2), 0, dp(2), 0);
        topBand.addView(candidateBar, band);
        topBand.addView(toolbar, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, candidateHeight, Gravity.CENTER_VERTICAL));
        addView(topBand, new LayoutParams(LayoutParams.MATCH_PARENT, candidateHeight));
        updateTopBand();

        keys = new FrameLayout(context);
        keyboard = new LinearLayout(context);
        keyboard.setOrientation(VERTICAL);
        buildKeyboard("letters");
        keys.addView(keyboard, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(keys, new LayoutParams(LayoutParams.MATCH_PARENT, keysHeight()));
    }

    private int keysHeight() { return 4 * letterHeight + (numberRowEnabled ? numberHeight : 0); }

    private void updateAvailableOffset() {
        int screenHeight = getResources().getConfiguration().screenHeightDp;
        int keyboardHeight = keysHeight() + candidateHeight + dp(12);
        availableOffsetPx = screenHeight > 0
                ? Prefs.clampKeyboardOffsetPx(dp(screenHeight - 72) - keyboardHeight)
                : Prefs.MAX_KEYBOARD_OFFSET_PX;
    }

    void setNumberRowEnabled(boolean enabled) {
        if (numberRowEnabled == enabled) return;
        stopBackspaceRepeat();
        closePanel();
        numberRowEnabled = enabled;
        updateAvailableOffset();
        ViewGroup.LayoutParams layout = keys.getLayoutParams();
        layout.height = keysHeight();
        keys.setLayoutParams(layout);
        buildKeyboard(currentPage);
        setBottomOffsetPx(new Prefs(getContext()).keyboardOffsetPx());
    }

    private void buildKeyboard(String page) {
        currentPage = page;
        keyboard.removeAllViews();
        letterKeys.clear();
        capsKey = null;
        boolean letters = page.equals("letters");
        boolean more = page.equals("more-symbols");

        if (letters) {
            if (numberRowEnabled) digitRow(numberHeight);
            letterRow("qwertyuiop", "1234567890", false, false);
            letterRow("asdfghjkl", "-/:;()~\"'", false, true);
            letterRow("zxcvbnm", "@.#\\?!…", true, false);
            refreshCaps();
        } else if (!more) {
            digitRow(0);
            symbolRow(COMMON_SYMBOLS[0], false);
            symbolRow(COMMON_SYMBOLS[1], true);
        } else {
            symbolRow(MORE_SYMBOLS[0], false);
            symbolRow(MORE_SYMBOLS[1], false);
            symbolRow(MORE_SYMBOLS[2], true);
        }

        LinearLayout footer = row();
        key(footer, letters ? "?123" : "ABC", letters ? "symbols" : "letters",
                letters ? "切换数字和标点" : "返回字母键盘", 1.25f, Ui.MUTED, 13);
        if (!letters) {
            key(footer, more ? "?123" : "#+=", more ? "symbols" : "more-symbols",
                    more ? "常用符号" : "更多符号", 1.05f, Ui.MUTED, 13);
        }
        key(footer, ",", "text:,", "逗号", 0.85f, Ui.WHITE, 19, "。");
        key(footer, "空格", "space", "空格", letters ? 3.45f : 2.6f, Ui.WHITE, 14)
                .setOnLongClickListener(v -> { action.accept("picker"); return true; });
        key(footer, ".", "text:.", "句号", 0.85f, Ui.WHITE, 19, "，");
        languageKey = key(footer, "한/A", "language", "切换韩语或英文", 1.15f, Ui.ACTIVE, 14);
        languageKey.setOnLongClickListener(v -> {
            if (!rawInput.isEmpty() && !englishMode && !standaloneMode) action.accept("split");
            else action.accept("ui-language");
            return true;
        });
        updateLanguageKey();
        key(footer, "↵", "enter", "回车", 1.35f, Ui.ACTIVE, 22);
        keyboard.addView(footer, new LayoutParams(LayoutParams.MATCH_PARENT, letterHeight));
    }

    void setBottomOffsetPx(int offsetPx) {
        bottomOffsetPx = Math.min(Prefs.clampKeyboardOffsetPx(offsetPx), availableOffsetPx);
        int bottom = dp(4) + bottomOffsetPx;
        if (getPaddingBottom() != bottom) {
            setPadding(getPaddingLeft(), getPaddingTop(), getPaddingRight(), bottom);
        }
    }

    private final class PositionDrag implements View.OnTouchListener {
        private final IntConsumer savePosition;
        private final int touchSlop = ViewConfiguration.get(getContext()).getScaledTouchSlop();
        private float startY;
        private int startOffset;
        private boolean dragging;

        PositionDrag(IntConsumer savePosition) { this.savePosition = savePosition; }

        @Override public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    startY = event.getRawY();
                    startOffset = bottomOffsetPx;
                    dragging = false;
                    view.setPressed(true);
                }
                case MotionEvent.ACTION_MOVE -> {
                    float distance = startY - event.getRawY();
                    if (dragging || Math.abs(distance) >= touchSlop) {
                        dragging = true;
                        setBottomOffsetPx(startOffset + Math.round(distance));
                    }
                }
                case MotionEvent.ACTION_UP -> {
                    view.setPressed(false);
                    if (dragging) {
                        setBottomOffsetPx(startOffset + Math.round(startY - event.getRawY()));
                        savePosition.accept(bottomOffsetPx);
                    } else view.performClick();
                }
                case MotionEvent.ACTION_CANCEL -> {
                    view.setPressed(false);
                    setBottomOffsetPx(startOffset);
                }
                default -> { }
            }
            return true;
        }
    }

    private void digitRow(int height) {
        LinearLayout numbers = row();
        String digits = "1234567890";
        String shifted = "!@#$%^&*()";
        for (int i = 0; i < digits.length(); i++) {
            String digit = digits.substring(i, i + 1);
            key(numbers, digit, "text:" + digit, digit, 1, Ui.WHITE, 18, shifted.substring(i, i + 1));
        }
        keyboard.addView(numbers, height == 0
                ? new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1)
                : new LayoutParams(LayoutParams.MATCH_PARENT, height));
    }

    private void letterRow(String letters, String alternates, boolean withShift, boolean padded) {
        LinearLayout row = row();
        if (padded) row.setPadding(dp(11), 0, dp(11), 0);
        if (withShift) {
            capsKey = key(row, "⇧", "shift", "大写", 1.2f, Ui.MUTED, 18);
            capsKey.setOnLongClickListener(v -> {
                if (separating()) {
                    if (!standaloneMode) action.accept("split");
                    else action.accept("boundary:'");
                    return true;
                }
                if (!englishMode) { cycleCaps(); return true; }
                return false;
            });
        }
        for (int i = 0; i < letters.length(); i++) {
            String letter = letters.substring(i, i + 1);
            TextView key = key(row, letter, "letter:" + letter, letter, 1, Ui.WHITE, 21,
                    alternates.substring(i, i + 1));
            key.setOnTouchListener((view, event) -> {
                if (prepareLetter != null && !englishMode && !standaloneMode) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN)
                        prepareLetter.accept(activeCaps() == Caps.LOWER ? letter : letter.toUpperCase(Locale.ROOT));
                    else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) prepareLetter.accept(null);
                }
                return false; // Android still decides tap vs long press vs cancellation.
            });
            key.setTag(letter);
            letterKeys.add(key);
        }
        if (withShift) key(row, "⌫", "backspace", "退格", 1.2f, Ui.MUTED, 19);
        keyboard.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, letterHeight));
    }

    private void symbolRow(String symbols, boolean withBackspace) {
        LinearLayout row = row();
        for (int i = 0; i < symbols.length(); i++) {
            String symbol = symbols.substring(i, i + 1);
            String alternate = switch (symbol) {
                case "?" -> "？";
                case "!" -> "！";
                case ":" -> "：";
                case ";" -> "；";
                case "·" -> "、";
                case "「" -> "『";
                case "」" -> "』";
                default -> "";
            };
            TextView key = key(row, symbol, "text:" + symbol, symbol, 1, Ui.WHITE, 21, alternate);
            if (symbol.equals("'")) {
                key.setOnLongClickListener(v -> { action.accept("boundary:'"); return true; });
            }
        }
        if (withBackspace) key(row, "⌫", "backspace", "退格", 1.2f, Ui.MUTED, 19);
        keyboard.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(getContext());
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private TextView key(LinearLayout parent, String label, String code, String accessible,
                         float weight, int color, int size) {
        return key(parent, label, code, accessible, weight, color, size, "");
    }

    private TextView key(LinearLayout parent, String label, String code, String accessible,
                         float weight, int color, int size, String alternate) {
        TextView key;
        if (code.equals("backspace")) {
            backspaceKey = new BackspaceKey(getContext(), label, size, () -> action.accept(code));
            key = backspaceKey;
        } else if (code.equals("settings")) {
            key = new SettingsKey(getContext());
        } else {
            key = alternate.isEmpty() ? Ui.label(getContext(), label, size)
                    : new KeyWithHint(getContext(), label, size, alternate);
        }
        key.setBackground(Ui.tile(getContext(), color, 7));
        key.setContentDescription(t(accessible));
        key.setFocusable(true);
        key.setOnClickListener(v -> {
            if (code.equals("symbols") || code.equals("more-symbols") || code.equals("letters")) {
                buildKeyboard(code);
            } else if (code.equals("shift")) {
                if (englishMode) cycleCaps();
                else if (separating()) action.accept("boundary:'");
                else action.accept("jamo");
            } else if (code.startsWith("letter:")) {
                String letter = code.substring(7);
                boolean wasEnglish = englishMode;
                Caps state = activeCaps();
                action.accept("text:" + (state == Caps.LOWER ? letter : letter.toUpperCase(Locale.ROOT)));
                if (state == Caps.ONCE) {
                    if (wasEnglish) englishCaps = Caps.LOWER;
                    else koreanCaps = Caps.LOWER;
                    refreshCaps();
                }
            } else {
                action.accept(code);
            }
        });
        if (!alternate.isEmpty()) {
            key.setOnLongClickListener(v -> {
                action.accept("text:" + alternate);
                return true;
            });
        }
        LayoutParams p = new LayoutParams(0, LayoutParams.MATCH_PARENT, weight);
        int gap = code.startsWith("letter:") || code.startsWith("text:") ? dp(1.5f) : dp(2);
        p.setMargins(gap, dp(2), gap, dp(2));
        parent.addView(key, p);
        return key;
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private static final class SettingsKey extends TextView {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        SettingsKey(Context context) {
            super(context);
            stroke.setColor(0xFF152540);
            stroke.setStrokeWidth(Ui.dp(context, 1.6f));
            stroke.setStrokeCap(Paint.Cap.ROUND);
        }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float unit = Math.min(Ui.dp(getContext(), 20), Math.min(getWidth(), getHeight()) - Ui.dp(getContext(), 6)) / 24f;
            if (unit <= 0) return;
            canvas.save();
            canvas.translate(getWidth() / 2f, getHeight() / 2f);
            canvas.scale(unit, unit);
            stroke.setStrokeWidth(1.8f);
            for (int i = 0; i < 3; i++) {
                float y = -7 + i * 7;
                float x = i == 1 ? 3 : -3;
                canvas.drawLine(-10, y, x - 2.5f, y, stroke);
                canvas.drawLine(x + 2.5f, y, 10, y, stroke);
                stroke.setStyle(Paint.Style.STROKE);
                canvas.drawCircle(x, y, 2.5f, stroke);
                stroke.setStyle(Paint.Style.FILL);
            }
            canvas.restore();
        }
    }

    void stopBackspaceRepeat() {
        if (backspaceKey != null) backspaceKey.stop();
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private static final class BackspaceKey extends TextView {
        private static final int HOLD_MS = 275;
        private static final int REPEAT_MS = 45;
        private final Runnable delete;
        private final int slop;
        private int pointer = -1;

        private final Runnable repeat = new Runnable() {
            @Override public void run() {
                if (pointer < 0 || !isShown()) return;
                delete.run();
                if (pointer >= 0) postDelayed(this, REPEAT_MS);
            }
        };

        BackspaceKey(Context context, String label, int size, Runnable delete) {
            super(context);
            this.delete = delete;
            slop = ViewConfiguration.get(context).getScaledTouchSlop();
            setText(label);
            setTextSize(size);
            setTextColor(0xFF152540);
            setGravity(Gravity.CENTER);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    if (!isEnabled()) return false;
                    pointer = event.getPointerId(0);
                    setPressed(true);
                    performClick();
                    if (pointer >= 0) postDelayed(repeat, HOLD_MS);
                }
                case MotionEvent.ACTION_MOVE -> {
                    int index = event.findPointerIndex(pointer);
                    if (index < 0 || event.getX(index) < -slop || event.getY(index) < -slop
                            || event.getX(index) >= getWidth() + slop || event.getY(index) >= getHeight() + slop)
                        stop();
                }
                case MotionEvent.ACTION_POINTER_UP -> {
                    if (event.getPointerId(event.getActionIndex()) == pointer) stop();
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> stop();
                default -> { }
            }
            return true;
        }

        @Override public boolean performClick() { return super.performClick(); }

        @Override protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }

        void stop() {
            pointer = -1;
            removeCallbacks(repeat);
            setPressed(false);
        }
    }

    @android.annotation.SuppressLint("ViewConstructor")
    private static final class KeyWithHint extends TextView {
        private final Paint hintPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String hint;
        private final int inset;

        KeyWithHint(Context context, String label, int size, String hint) {
            super(context);
            this.hint = hint;
            inset = Ui.dp(context, 3);
            setText(label);
            setTextSize(size);
            setTextColor(0xFF152540);
            setGravity(Gravity.CENTER);
            hintPaint.setTextAlign(Paint.Align.RIGHT);
            hintPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 9,
                    context.getResources().getDisplayMetrics()));
            hintPaint.setColor(0xFF4B617C);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawText(hint, getWidth() - inset, inset - hintPaint.ascent(), hintPaint);
        }
    }

    void setCapsLock(boolean enabled) {
        englishCaps = enabled ? Caps.LOCKED : Caps.LOWER;
        refreshCaps();
    }

    private Caps activeCaps() {
        return englishMode ? englishCaps : koreanCaps;
    }

    private void cycleCaps() {
        Caps next = switch (activeCaps()) {
            case LOWER -> Caps.ONCE;
            case ONCE -> Caps.LOCKED;
            case LOCKED -> Caps.LOWER;
        };
        if (englishMode) {
            englishCaps = next;
            if (next == Caps.LOCKED) action.accept("caps-lock-on");
            else if (next == Caps.LOWER) action.accept("caps-lock-off");
        } else {
            koreanCaps = next;
        }
        refreshCaps();
    }

    private boolean separating() { return !englishMode && !rawInput.isEmpty(); }

    private void refreshCapsKey(Caps state) {
        if (capsKey != null) {
            boolean split = separating();
            boolean active = englishMode ? state != Caps.LOWER : !split && standaloneMode;
            capsKey.setSelected(active);
            capsKey.setText(split ? t("’分字") : englishMode ? (state == Caps.LOCKED ? "⇪" : "⇧") : "자모");
            capsKey.setTextSize(englishMode ? 18 : 13);
            capsKey.setContentDescription(englishMode ? switch (state) {
                case LOWER -> "大写";
                case ONCE -> "单次大写";
                case LOCKED -> "持续大写";
            } : t(split ? "插入分隔符" : "切换独立字母模式"));
            capsKey.setBackground(Ui.tile(getContext(), active ? Ui.ACTIVE : Ui.MUTED, 7));
        }
    }

    private void refreshCaps() {
        Caps state = activeCaps();
        refreshCapsKey(state);
        for (TextView key : letterKeys) {
            String letter = (String) key.getTag();
            if (state != Caps.LOWER) letter = letter.toUpperCase(Locale.ROOT);
            key.setText(letter);
            key.setContentDescription(letter);
        }
        AccessibilityManager accessibility = getContext().getSystemService(AccessibilityManager.class);
        if (accessibility != null && accessibility.isEnabled()) {
            AccessibilityEvent change = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
            change.setContentChangeTypes(AccessibilityEvent.CONTENT_CHANGE_TYPE_SUBTREE);
            sendAccessibilityEventUnchecked(change);
        }
    }

    void setMode(boolean rr, boolean english, boolean standalone, boolean locked) {
        romanScheme = rr ? Romanizer.Scheme.RR2000 : Romanizer.Scheme.MOE1959;
        scheme.setText(rr ? "2000" : "1959");
        englishMode = english;
        standaloneMode = standalone && !english;
        modeLocked = locked;
        paste.setEnabled(!locked);
        updateLanguageKey();
        refreshCaps();
    }

    private void updateLanguageKey() {
        if (languageKey == null) return;
        android.text.SpannableString label = new android.text.SpannableString("한/A");
        int active = englishMode ? 2 : 0;
        int inactive = englishMode ? 0 : 2;
        label.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), active, active + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        label.setSpan(new android.text.style.ForegroundColorSpan(0xFF70839C), inactive, inactive + 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        languageKey.setText(label);
        languageKey.setSelected(englishMode);
        languageKey.setBackground(Ui.tile(getContext(), englishMode ? Ui.MUTED : Ui.ACTIVE, 7));
        languageKey.setEnabled(!modeLocked);
    }

    void setRawInput(String value) {
        if (!rawInput.equals(value)) {
            boolean wasSeparating = separating();
            rawInput = value;
            updateTopBand();
            if (wasSeparating != separating()) refreshCapsKey(activeCaps());
        }
    }

    private void updateTopBand() {
        boolean composing = !rawInput.isEmpty();
        candidateBar.setVisibility(composing ? VISIBLE : INVISIBLE);
        toolbar.setVisibility(composing ? GONE : VISIBLE);
    }

    void setCandidates(List<Candidate> items, Consumer<Candidate> click, Consumer<Candidate> longPress) {
        setCandidates(items, click, longPress, item -> 0);
    }

    void setCandidates(List<Candidate> items, Consumer<Candidate> click, Consumer<Candidate> longPress,
                       ToIntFunction<Candidate> badges) {
        setCandidates(items, click, longPress, badges, true);
    }

    void setCandidates(List<Candidate> items, Consumer<Candidate> click, Consumer<Candidate> longPress,
                       ToIntFunction<Candidate> badges, boolean complete) {
        if (candidateGesture && !items.isEmpty() && !candidateItems.isEmpty()
                && items.get(0).word().equals(candidateItems.get(0).word())) {
            pendingCandidateUpdate = () -> setCandidates(items, click, longPress, badges, complete);
            return;
        }
        pendingCandidateUpdate = null;
        boolean sameInput = drawnCandidateScheme == romanScheme && drawnCandidateInput.equals(rawInput);
        boolean sameLookup = sameInput && (!candidateResultsComplete
                || complete && rankedCandidateItems.equals(items));
        candidateResultsComplete = complete;
        rankedCandidateItems = items;
        // The expanded view can use the canonical ranking if it opens after
        // lookup finishes. The already-visible compact strip stays in place.
        int oldSize = candidates.getChildCount();
        List<Candidate> displayed = sameLookup && !items.isEmpty()
                ? appendToVisibleCandidates(candidateItems, items) : items;
        Map<Candidate, Integer> compactBadges = new IdentityHashMap<>(displayed.size());
        if (sameLookup && !items.isEmpty())
            for (Candidate item : candidateItems) compactBadges.put(item, candidateBadges.applyAsInt(item));
        for (Candidate item : items) compactBadges.put(item, badges.applyAsInt(item));
        int common = 0;
        if (sameInput) {
            int shared = Math.min(displayed.size(), oldSize);
            while (common < shared) {
                Candidate prior = candidateItems.get(common), next = displayed.get(common);
                if (!prior.equals(next) || candidateBadges.applyAsInt(prior)
                        != compactBadges.getOrDefault(next, 0)) break;
                common++;
            }
        }
        candidateItems = displayed;
        candidateBadges = item -> compactBadges.getOrDefault(item, 0);
        selectCandidate = click;
        holdCandidate = longPress;
        drawnCandidateScheme = romanScheme;
        drawnCandidateInput = rawInput;
        if (common < oldSize) candidates.removeViews(common, oldSize - common);
        if (!sameInput) strip.scrollTo(0, 0);
        fillCandidateStrip();
        if (candidatesExpanded) {
            if (!sameInput || items.isEmpty()) closePanel();
            else if (complete && expandedResultsPending) {
                expandedResultsPending = false;
                // Never move the choices already available under the user's
                // finger. Add the finished lookup's remaining results once,
                // using any free slots after the original snapshot.
                List<Candidate> remaining = new ArrayList<>();
                for (Candidate item : items)
                    if (!expandedInitialKeys.contains(PanelCandidateKey.of(item))) remaining.add(item);
                appendCandidateRows(expandedCandidateRows, remaining, false);
                expandedInitialKeys.clear();
            }
        }
        updateExpandButton();
    }

    private void queueStripFill() {
        if (candidates.getChildCount() >= candidateItems.size()) return;
        strip.removeCallbacks(extendStrip);
        strip.post(extendStrip);
    }

    // Keep all data for expansion and selection. Only inflate compact tiles
    // through a partial extra viewport. Queued scroll work always reads current data.
    void fillCandidateStrip() {
        int count = candidates.getChildCount();
        if (count >= candidateItems.size()) return;
        int viewport = strip.getWidth();
        if (viewport == 0) viewport = getResources().getDisplayMetrics().widthPixels;
        // Buy a little scroll headroom without laying out a second screen
        // of ruby tiles for every keystroke. The scroll listener extends it.
        int edge = strip.getScrollX() + viewport + viewport/3;
        int width = 0;
        for (int i = 0; i < count; i++)
            width += ((RubyView) candidates.getChildAt(i)).naturalWidth();
        for (int i = count; i < candidateItems.size() && (i < 6 || width < edge); i++) {
            RubyView tile = candidateTile(candidateItems.get(i), i == 0, true);
            width += tile.naturalWidth();
            candidates.addView(tile, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        }
    }

    private static List<Candidate> appendToVisibleCandidates(List<Candidate> visible, List<Candidate> ranked) {
        Map<PanelCandidateKey, ArrayDeque<Candidate>> slots = new HashMap<>();
        for (Candidate item : ranked) slots.computeIfAbsent(PanelCandidateKey.of(item),
                ignored -> new ArrayDeque<>()).addLast(item);
        Set<Candidate> placed = Collections.newSetFromMap(new IdentityHashMap<>());
        List<Candidate> ordered = new ArrayList<>(Math.max(visible.size(), ranked.size()));
        for (Candidate prior : visible) {
            var slot = slots.get(PanelCandidateKey.of(prior));
            Candidate next = slot == null || slot.isEmpty() ? null : slot.removeFirst();
            // Update entry details in place without moving a displayed choice.
            ordered.add(next == null ? prior : next);
            if (next != null) placed.add(next);
        }
        for (Candidate item : ranked) if (placed.add(item)) ordered.add(item);
        return ordered;
    }

    void toggleCandidatePanel() {
        if (candidatesExpanded) closePanel();
        else if (candidateItems.size() > 1) showCandidatePanel();
    }

    private void updateExpandButton() {
        int visibility = candidateItems.size() > 1 || candidatesExpanded ? VISIBLE : GONE;
        if (expandCandidates.getVisibility() != visibility) expandCandidates.setVisibility(visibility);
        String glyph = candidatesExpanded ? "⌃" : "⌄";
        if (!glyph.contentEquals(expandCandidates.getText())) expandCandidates.setText(glyph);
        String label = t(candidatesExpanded ? "收起候选" : "展开候选");
        if (!label.contentEquals(expandCandidates.getContentDescription() == null ? "" : expandCandidates.getContentDescription()))
            expandCandidates.setContentDescription(label);
    }

    private void showCandidatePanel() {
        showPanel("候选", stack -> {
            expandedCandidateRows = stack;
            appendCandidateRows(stack, candidateResultsComplete ? rankedCandidateItems : candidateItems, true);
        });
        candidatesExpanded = true;
        expandedResultsPending = !candidateResultsComplete;
        if (expandedResultsPending) {
            for (Candidate item : candidateItems) expandedInitialKeys.add(PanelCandidateKey.of(item));
        }
        updateExpandButton();
    }

    private void appendCandidateRows(LinearLayout stack, List<Candidate> items, boolean highlightFirst) {
        if (items.isEmpty()) return;
        int available = Math.max(1, keys.getWidth() - 2 * dp(6) - dp(7));
        int divider = dp(7);
        LinearLayout line = stack.getChildCount() == 0 ? candidateRow()
                : (LinearLayout) stack.getChildAt(stack.getChildCount() - 1);
        int used = Math.max(0, line.getChildCount() - 1) * divider;
        for (int i = 0; i < line.getChildCount(); i++)
            used += line.getChildAt(i).getLayoutParams().width;
        for (int i = 0; i < items.size(); i++) {
            RubyView tile = candidateTile(items.get(i), highlightFirst && i == 0);
            tile.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED);
            int width = Math.min(tile.getMeasuredWidth(), available);
            int gap = line.getChildCount() == 0 ? 0 : divider;
            if (line.getChildCount() > 0 && used + gap + width > available) {
                line = candidateRow();
                used = 0;
                gap = 0;
            }
            View cell = tile;
            if (tile.getMeasuredWidth() > available) {
                HorizontalScrollView scroll = new HorizontalScrollView(getContext());
                scroll.setHorizontalScrollBarEnabled(false);
                scroll.addView(tile, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
                cell = scroll;
            }
            if (line.getParent() == null)
                stack.addView(line, new LayoutParams(LayoutParams.MATCH_PARENT, RubyView.rowHeight(getContext())));
            line.addView(cell, new LayoutParams(width, LayoutParams.MATCH_PARENT));
            used += gap + width;
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        boolean handled = super.dispatchTouchEvent(event);
        int action = event.getActionMasked();
        if (candidateGesture && (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)) {
            candidateGesture = false;
            post(() -> {
                if (!candidateGesture && pendingCandidateUpdate != null) pendingCandidateUpdate.run();
            });
        }
        return handled;
    }

    private RubyView candidateTile(Candidate item, boolean first) {
        return candidateTile(item, first, false);
    }

    private RubyView candidateTile(Candidate item, boolean first, boolean compact) {
        RubyView tile = ruby(item, item.word(), compact);
        tile.setSourceBadges(candidateBadges.applyAsInt(item));
        tile.setBackground(Ui.tile(getContext(), first ? 0xFFF0F6FF : Ui.WHITE, 6));
        tile.setFocusable(true);
        tile.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) candidateGesture = true;
            return false;
        });
        tile.setOnClickListener(v -> selectCandidate.accept(item));
        tile.setOnLongClickListener(v -> { holdCandidate.accept(item); return true; });
        return tile;
    }

    private LinearLayout candidateRow() {
        LinearLayout row = row();
        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        row.setDividerDrawable(candidateDivider());
        row.setShowDividers(SHOW_DIVIDER_MIDDLE | SHOW_DIVIDER_END);
        row.setDividerPadding(dp(6));
        return row;
    }

    private ShapeDrawable candidateDivider() {
        int thickness = dp(1);
        int dash = dp(3);
        ShapeDrawable divider = new ShapeDrawable(new Shape() {
            @Override public void draw(Canvas canvas, Paint paint) {
                int left = (int) ((getWidth() - thickness) / 2);
                for (int y = 0; y < getHeight(); y += dash * 2) {
                    canvas.drawRect(left, y, left + thickness, Math.min(y + dash, getHeight()), paint);
                }
            }
        });
        divider.setIntrinsicWidth(dp(7));
        divider.getPaint().setColor(0xFFB6C4D6);
        return divider;
    }

    RubyView ruby(Candidate candidate, String surface) {
        return ruby(candidate, surface, false);
    }

    private record TileKey(Candidate candidate, Romanizer.Scheme scheme) {}
    private record TileData(RubyView.Geometry geometry, String description) {}
    private final Map<TileKey, TileData> compactLayouts = new java.util.LinkedHashMap<>(128, .75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<TileKey, TileData> eldest) {
            return size() > 512;
        }
    };

    private RubyView ruby(Candidate candidate, String surface, boolean compact) {
        TileKey key = compact && surface.equals(candidate.word()) ? new TileKey(candidate, romanScheme) : null;
        if (key != null) {
            TileData prior = compactLayouts.get(key);
            if (prior != null) {
                RubyView tile = new RubyView(getContext(), null, stripMetrics, prior.geometry());
                tile.setContentDescription(prior.description());
                return tile;
            }
        }
        String romanization = Romanizer.displaySpelling(surface, romanScheme);
        RubyView view = new RubyView(getContext(), candidate.ruby(surface, romanScheme), compact ? stripMetrics : null);
        String accessible = surface;
        if (surface.equals(candidate.word())) {
            String origin = candidate.origin();
            if (!origin.isEmpty()) accessible += " · " + origin;
        }
        if (!candidate.homonym().isEmpty() && surface.equals(candidate.word()))
            accessible += " · " + candidate.homonym();
        if (!candidate.definition().isEmpty() && surface.equals(candidate.word())) {
            String sense = candidate.definition();
            accessible += " · " + sense.substring(0, Math.min(sense.length(), 70));
        }
        if (!romanization.isEmpty()) accessible += " · " + romanization;
        if (key != null) compactLayouts.put(key, new TileData(view.geometry(), accessible));
        view.setContentDescription(accessible);
        return view;
    }

    boolean hasActionPanel() { return panel != null && !candidatesExpanded; }

    boolean closePanel() {
        if (panel == null) return false;
        keys.removeView(panel);
        panel = null;
        keyboard.setVisibility(VISIBLE);
        candidatesExpanded = false;
        expandedCandidateRows = null;
        expandedResultsPending = false;
        expandedInitialKeys.clear();
        updateTopBand();
        updateExpandButton();
        return true;
    }

    private String t(String value) { return UiLanguage.text(getContext(), value); }

    void showPanel(String title, Consumer<LinearLayout> contents) {
        showPanel(title, body -> {}, contents);
    }

    void showPanel(String title, Consumer<LinearLayout> controls, Consumer<LinearLayout> contents) {
        closePanel();
        LinearLayout body = new LinearLayout(getContext());
        body.setOrientation(VERTICAL);
        body.setPadding(dp(6), 0, dp(6), dp(3));
        body.setBackground(Ui.tile(getContext(), Ui.WHITE, 8));
        LinearLayout header = row();
        TextView label = Ui.label(getContext(), title, 15);
        label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        label.setPadding(dp(8), 0, 0, 0);
        label.setMaxLines(1);
        header.addView(label, new LayoutParams(0, LayoutParams.MATCH_PARENT, 3));
        key(header, "返回", "panel-back", "关闭候选菜单", 1, Ui.LIGHT, 13);
        body.addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, dp(38)));
        controls.accept(body);
        ScrollView scroll = new ScrollView(getContext());
        scroll.setFillViewport(false);
        LinearLayout stack = new LinearLayout(getContext());
        stack.setOrientation(VERTICAL);
        contents.accept(stack);
        scroll.addView(stack);
        body.addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        panel = body;
        keyboard.setVisibility(INVISIBLE);
        keys.addView(panel, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    void textAction(LinearLayout stack, String label, Runnable click) {
        TextView view = Ui.label(getContext(), label, 15);
        view.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        view.setPadding(dp(10), dp(6), dp(10), dp(6));
        view.setMinHeight(dp(40));
        view.setBackground(Ui.tile(getContext(), Ui.LIGHT, 8));
        view.setFocusable(true);
        view.setOnClickListener(v -> click.run());
        LayoutParams p = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        p.bottomMargin = dp(4);
        stack.addView(view, p);
    }

    void conjugationControls(LinearLayout body, Conjugator.Style current,
                             BiConsumer<Conjugator.Style, Boolean> render) {
        HorizontalScrollView strip = new HorizontalScrollView(getContext());
        strip.setHorizontalScrollBarEnabled(false);
        LinearLayout styles = row();
        styles.setBaselineAligned(false);
        Switch subject = new Switch(getContext());
        subject.setText(t("主语敬语 -(으)시"));
        subject.setContentDescription(t("主语敬语 -(으)시"));
        subject.setTextSize(14);
        subject.setPadding(dp(4), 0, dp(4), 0);
        subject.setMinHeight(dp(32));

        Conjugator.Style[] chosen = {current};
        TextView selected = null;
        for (Conjugator.Style style : Conjugator.Style.values()) {
            TextView button = Ui.label(getContext(), style.label, 14);
            button.setPadding(dp(8), 0, dp(8), 0);
            button.setFocusable(true);
            button.setTag(style);
            if (style == current) selected = button;
            markStyle(button, style == current);
            button.setOnClickListener(view -> {
                chosen[0] = style;
                for (int i = 0; i < styles.getChildCount(); i++) {
                    View item = styles.getChildAt(i);
                    markStyle(item, item.getTag() == style);
                }
                render.accept(style, subject.isChecked());
            });
            LayoutParams item = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
            item.rightMargin = dp(4);
            styles.addView(button, item);
        }
        strip.addView(styles, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        body.addView(strip, new LayoutParams(LayoutParams.MATCH_PARENT, dp(32)));
        TextView choice = selected;
        if (choice != null) strip.post(() -> strip.scrollTo(Math.max(0, choice.getRight() - strip.getWidth()), 0));
        subject.setOnCheckedChangeListener((button, checked) -> render.accept(chosen[0], checked));
        body.addView(subject, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private void markStyle(View item, boolean selected) {
        item.setSelected(selected);
        item.setBackground(Ui.tile(getContext(), selected ? Ui.ACTIVE : Ui.LIGHT, 6));
    }

    void conjugationRow(LinearLayout stack, String label, Candidate candidate, String surface, Runnable select) {
        LinearLayout row = row();
        row.setBackground(Ui.tile(getContext(), Ui.LIGHT, 8));
        TextView description = Ui.label(getContext(), label, 13);
        description.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        description.setPadding(dp(8), 0, 0, 0);
        row.addView(description, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        HorizontalScrollView word = new HorizontalScrollView(getContext());
        word.setHorizontalScrollBarEnabled(false);
        word.setFillViewport(true);
        View ruby = ruby(candidate, surface);
        word.addView(ruby, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        row.addView(word, new LayoutParams(0, LayoutParams.MATCH_PARENT, 2.4f));
        row.setFocusable(true);
        row.setContentDescription(label + " · " + surface);
        row.setOnClickListener(v -> select.run());
        ruby.setOnClickListener(v -> select.run());
        LayoutParams p = new LayoutParams(LayoutParams.MATCH_PARENT, RubyView.rowHeight(getContext()));
        p.bottomMargin = dp(4);
        stack.addView(row, p);
    }

    void note(LinearLayout stack, String value) {
        TextView label = Ui.label(getContext(), value, 14);
        label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        label.setPadding(dp(8), dp(7), dp(8), dp(8));
        stack.addView(label, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    private int dp(float size) { return Ui.dp(getContext(), size); }
}
