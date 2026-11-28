package io.github.aetherionnox.koreanroman.ime;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Paint;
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
import android.widget.Toast;

import io.github.aetherionnox.koreanroman.Prefs;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

@android.annotation.SuppressLint("ViewConstructor")
final class KeyboardView extends LinearLayout {
    private final Consumer<String> action;
    private final FrameLayout keys;
    private final HorizontalScrollView strip;
    private final LinearLayout candidates;
    private final LinearLayout keyboard;
    private final TextView scheme, language, jamo, paste;
    private final List<TextView> letterKeys = new ArrayList<>();
    private final int letterHeight, numberHeight, availableOffsetPx;
    private boolean shift;
    private int bottomOffsetPx;

    private static final String[] COMMON_SYMBOLS = {"@#$%&*()-+", "!?;:'\"/[]", "_=<>，。？"};
    private static final String[] MORE_SYMBOLS = {"~`^|\\{}€£¥", "·…—×÷±≠≤≥", "「」『』《》、"};
    private Romanizer.Scheme romanScheme = Romanizer.Scheme.RR2000;
    private View panel;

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
        int screenHeight = getResources().getConfiguration().screenHeightDp;
        int keyboardHeight = numberHeight + 4 * letterHeight + RubyView.rowHeight(context) + dp(50);
        availableOffsetPx = screenHeight > 0
                ? Prefs.clampKeyboardOffsetPx(dp(screenHeight - 72) - keyboardHeight)
                : Prefs.MAX_KEYBOARD_OFFSET_PX;

        LinearLayout toolbar = row();
        scheme = key(toolbar, "2000", "scheme", "切换罗马字方案", 1.15f, Ui.LIGHT, 13);
        language = key(toolbar, "韩", "language", "切换韩语或英文", 0.8f, Ui.ACTIVE, 15);
        jamo = key(toolbar, "字母", "jamo", "切换独立字母模式", 1.1f, Ui.LIGHT, 13);
        paste = key(toolbar, "粘贴", "paste", "粘贴查词", 1.1f, Ui.LIGHT, 13);
        key(toolbar, "分字", "split", "查看分字候选", 0.9f, Ui.LIGHT, 12);
        key(toolbar, "◉", "picker", "系统输入法切换", 0.8f, Ui.LIGHT, 17);
        key(toolbar, "⚙", "settings", "输入法设置", 0.8f, Ui.LIGHT, 18);
        TextView grip = key(toolbar, "↕", "move-keyboard", "上下拖动键盘", 0.8f, Ui.MUTED, 17);
        grip.setOnClickListener(v -> Toast.makeText(context, "按住 ↕ 上下拖动键盘", Toast.LENGTH_SHORT).show());
        grip.setOnTouchListener(new PositionDrag(savePosition));
        addView(toolbar, new LayoutParams(LayoutParams.MATCH_PARENT, dp(38)));

        strip = new HorizontalScrollView(context);
        strip.setHorizontalScrollBarEnabled(false);
        strip.setFillViewport(true);
        strip.setBackground(Ui.tile(context, Ui.WHITE, 8));
        candidates = row();
        candidates.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        strip.addView(candidates, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        LayoutParams band = new LayoutParams(LayoutParams.MATCH_PARENT, RubyView.rowHeight(context));
        band.setMargins(dp(2), dp(2), dp(2), dp(3));
        addView(strip, band);

        keys = new FrameLayout(context);
        keyboard = new LinearLayout(context);
        keyboard.setOrientation(VERTICAL);
        buildKeyboard("letters");
        keys.addView(keyboard, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        addView(keys, new LayoutParams(LayoutParams.MATCH_PARENT, numberHeight + 4 * letterHeight));
    }

    private void buildKeyboard(String page) {
        keyboard.removeAllViews();
        letterKeys.clear();
        boolean letters = page.equals("letters");
        boolean more = page.equals("more-symbols");

        LinearLayout numbers = row();
        String digits = "1234567890";
        String shiftedDigits = "!@#$%^&*()";
        for (int i = 0; i < digits.length(); i++) {
            String digit = digits.substring(i, i + 1);
            key(numbers, digit, "text:" + digit, digit, 1, Ui.WHITE, 18,
                    letters ? shiftedDigits.substring(i, i + 1) : "");
        }
        keyboard.addView(numbers, new LayoutParams(LayoutParams.MATCH_PARENT, numberHeight));

        if (letters) {
            letterRow("qwertyuiop", COMMON_SYMBOLS[0], false, false);
            letterRow("asdfghjkl", COMMON_SYMBOLS[1], false, true);
            letterRow("zxcvbnm", COMMON_SYMBOLS[2], true, false);
            if (shift) setShift(true);
        } else {
            String[] symbols = more ? MORE_SYMBOLS : COMMON_SYMBOLS;
            symbolRow(symbols[0], false, false);
            symbolRow(symbols[1], true, false);
            symbolRow(symbols[2], false, true);
        }

        LinearLayout footer = row();
        key(footer, letters ? "?123" : "ABC", letters ? "symbols" : "letters",
                letters ? "切换数字和标点" : "返回字母键盘", 1.25f, Ui.MUTED, 13);
        if (letters) {
            key(footer, "-", "boundary:-", "连字符或音节边界", 0.85f, Ui.WHITE, 18)
                    .setOnLongClickListener(v -> { action.accept("text:-"); return true; });
        } else {
            key(footer, more ? "?123" : "#+=", more ? "symbols" : "more-symbols",
                    more ? "常用符号" : "更多符号", 1.05f, Ui.MUTED, 13);
        }
        key(footer, ",", "text:,", "逗号", 0.85f, Ui.WHITE, 19);
        key(footer, "空格", "space", "空格", 3.7f, Ui.WHITE, 14)
                .setOnLongClickListener(v -> { action.accept("picker"); return true; });
        key(footer, ".", "text:.", "句号", 0.85f, Ui.WHITE, 19);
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

    private void letterRow(String letters, String alternates, boolean withShift, boolean padded) {
        LinearLayout row = row();
        if (padded) row.setPadding(dp(11), 0, dp(11), 0);
        if (withShift) key(row, "⇧", "shift", "大写", 1.2f, Ui.MUTED, 18);
        for (int i = 0; i < letters.length(); i++) {
            String letter = letters.substring(i, i + 1);
            TextView key = key(row, letter, "letter:" + letter, letter, 1, Ui.WHITE, 21,
                    alternates.substring(i, i + 1));
            key.setTag(letter);
            letterKeys.add(key);
        }
        if (withShift) key(row, "⌫", "backspace", "退格", 1.2f, Ui.MUTED, 19);
        keyboard.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, letterHeight));
    }

    private void symbolRow(String symbols, boolean padded, boolean withBackspace) {
        LinearLayout row = row();
        if (padded) row.setPadding(dp(11), 0, dp(11), 0);
        for (int i = 0; i < symbols.length(); i++) {
            String symbol = symbols.substring(i, i + 1);
            TextView key = key(row, symbol, "text:" + symbol, symbol, 1, Ui.WHITE, 21);
            if (symbol.equals("'")) {
                key.setOnLongClickListener(v -> { action.accept("boundary:'"); return true; });
            }
        }
        if (withBackspace) key(row, "⌫", "backspace", "退格", 1.2f, Ui.MUTED, 19);
        keyboard.addView(row, new LayoutParams(LayoutParams.MATCH_PARENT, letterHeight));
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
        TextView key = alternate.isEmpty() ? Ui.label(getContext(), label, size)
                : new KeyWithHint(getContext(), label, size, alternate);
        key.setBackground(Ui.tile(getContext(), color, 7));
        key.setContentDescription(accessible);
        key.setFocusable(true);
        key.setOnClickListener(v -> {
            if (code.equals("symbols") || code.equals("more-symbols") || code.equals("letters")) {
                buildKeyboard(code);
            } else if (code.equals("shift")) {
                setShift(!shift);
            } else if (code.startsWith("letter:")) {
                String letter = code.substring(7);
                action.accept("text:" + (shift ? letter.toUpperCase(Locale.ROOT) : letter));
                if (shift) setShift(false);
            } else {
                action.accept(code);
            }
        });
        if (!alternate.isEmpty()) {
            key.setOnLongClickListener(v -> {
                action.accept("text:" + alternate);
                if (shift) setShift(false);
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

    private void setShift(boolean enabled) {
        shift = enabled;
        for (TextView key : letterKeys) {
            String letter = (String) key.getTag();
            if (shift) letter = letter.toUpperCase(Locale.ROOT);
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
        language.setText(english ? "ABC" : "韩");
        language.setBackground(Ui.tile(getContext(), english ? Ui.MUTED : Ui.ACTIVE, 7));
        jamo.setBackground(Ui.tile(getContext(), standalone && !english ? Ui.ACTIVE : Ui.LIGHT, 7));
        paste.setEnabled(!locked);
        language.setEnabled(!locked);
    }

    void setCandidates(List<Candidate> items, Consumer<Candidate> click, Consumer<Candidate> longPress) {
        candidates.removeAllViews();
        for (int i = 0; i < items.size(); i++) {
            Candidate item = items.get(i);
            RubyView view = ruby(item, item.word());
            view.setBackground(Ui.tile(getContext(), i == 0 ? 0xFFF0F6FF : Ui.WHITE, 6));
            view.setFocusable(true);
            view.setOnClickListener(v -> click.accept(item));
            view.setOnLongClickListener(v -> { longPress.accept(item); return true; });
            LayoutParams params = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
            params.rightMargin = dp(2);
            candidates.addView(view, params);
        }
        strip.scrollTo(0, 0);
    }

    RubyView ruby(Candidate candidate, String surface) {
        String romanization = Romanizer.displaySpelling(surface, romanScheme);
        RubyView view = new RubyView(getContext(), candidate.ruby(surface, romanScheme));
        String accessible = surface;
        if (surface.equals(candidate.word()) && !candidate.origin().isEmpty())
            accessible += " · " + candidate.origin();
        if (!candidate.homonym().isEmpty() && surface.equals(candidate.word()))
            accessible += " · " + candidate.homonym();
        if (!candidate.definition().isEmpty() && surface.equals(candidate.word())) {
            String sense = candidate.definition();
            accessible += " · " + sense.substring(0, Math.min(sense.length(), 70));
        }
        if (!romanization.isEmpty()) accessible += " · " + romanization;
        view.setContentDescription(accessible);
        return view;
    }

    boolean closePanel() {
        if (panel == null) return false;
        keys.removeView(panel);
        panel = null;
        keyboard.setVisibility(VISIBLE);
        return true;
    }

    void showPanel(String title, Consumer<LinearLayout> contents) {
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

    void conjugationRow(LinearLayout stack, String label, Candidate candidate, String surface, Runnable select) {
        LinearLayout row = row();
        row.setBackground(Ui.tile(getContext(), Ui.LIGHT, 8));
        TextView description = Ui.label(getContext(), label, 13);
        description.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        description.setPadding(dp(8), 0, 0, 0);
        row.addView(description, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1));
        HorizontalScrollView word = new HorizontalScrollView(getContext());
        word.setHorizontalScrollBarEnabled(false);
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
