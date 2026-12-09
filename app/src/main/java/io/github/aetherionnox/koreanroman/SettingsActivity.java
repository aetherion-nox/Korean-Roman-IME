package io.github.aetherionnox.koreanroman;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.util.Arrays;
import java.util.function.IntConsumer;

public final class SettingsActivity extends Activity {
    public static final int KEYBOARD_POSITION_ID = 0x51300002;
    public static final int TEST_EDITOR_ID = 0x51300001;
    public static final int CHOOSE_DICTIONARY = 25;
    private final Handler main = new Handler(Looper.getMainLooper());
    private Prefs prefs;
    private DictionaryStore dictionary;
    private LinearLayout content;
    private TextView indexState;
    private Button importButton, restoreButton, rebuildButton, deleteButton;
    private Switch jamo;
    private Spinner schemeSelection, styleSelection;
    private SeekBar keyboardOffsetSlider;
    private final SharedPreferences.OnSharedPreferenceChangeListener syncKeyboardSettings = (ignored, key) -> {
        if (key != null) {
            switch (key) {
                case "scheme" -> schemeSelection.setSelection(prefs.scheme().ordinal());
                case "jamo" -> jamo.setChecked(prefs.flag("jamo", false));
                case "style" -> styleSelection.setSelection(prefs.style().ordinal());
                case Prefs.KEYBOARD_OFFSET -> keyboardOffsetSlider.setProgress(prefs.keyboardOffsetPx());
                default -> { }
            }
        }
    };
    private final Runnable update = new Runnable() {
        @Override public void run() {
            refreshDictionary();
            main.postDelayed(this, 500);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = new Prefs(this);
        dictionary = DictionaryStore.getForAndroidIme(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(246, 248, 252));
        scroll.setClipToPadding(false);
        scroll.setFillViewport(true);
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                top = insets.getInsets(WindowInsets.Type.systemBars()).top;
                bottom = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
            }
            view.setPadding(0, top, 0, bottom);
            return insets;
        });
        setContentView(scroll);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(18), dp(14), dp(18), dp(36));
        content.setFocusableInTouchMode(true);
        scroll.addView(content);

        TextView title = text("韩语罗马字输入法", 27);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(title);
        TextView version = text("Android 输入法 · v" + getString(R.string.app_version), 13);
        version.setTextColor(0xFF47576E);
        content.addView(version);
        AndroidUpdateDialog updates = new AndroidUpdateDialog(this, prefs.uiLanguage());
        Button updateButton = button(updates.label(), () -> {});
        updateButton.setOnClickListener(view -> updates.check(updateButton, getString(R.string.app_version)));
        content.addView(updateButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        choice("界面语言 / Language", Arrays.stream(UiLanguage.values()).map(v -> v.label).toArray(String[]::new),
                prefs.uiLanguage().ordinal(), selected -> {
                    UiLanguage next = UiLanguage.values()[selected];
                    if (next != prefs.uiLanguage()) {
                        prefs.set(UiLanguage.KEY, next);
                        recreate();
                    }
                });
        content.addView(text(UiLanguage.LANGUAGE_NAMES, 11));
        LinearLayout system = new LinearLayout(this);
        Button enable = button("启用输入法", () -> startActivity(new Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)));
        Button picker = button("切换输入法", () -> ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
                .showInputMethodPicker());
        system.addView(enable, new LinearLayout.LayoutParams(0, dp(52), 1));
        system.addView(picker, new LinearLayout.LayoutParams(0, dp(52), 1));
        content.addView(system);

        section("键盘测试");
        EditText test = new EditText(this);
        test.setId(TEST_EDITOR_ID);
        test.setTextSize(17);
        test.setMinLines(2);
        test.setMaxLines(4);
        test.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        test.setHint(t("试试 hanguk、jingji、hatten 或 computer"));
        test.setPadding(dp(12), dp(9), dp(12), dp(9));
        GradientDrawable frame = new GradientDrawable();
        frame.setColor(Color.WHITE);
        frame.setStroke(dp(1), 0xFFB8C7DC);
        frame.setCornerRadius(dp(9));
        test.setBackground(frame);
        content.addView(test, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        keyboardPosition();
        section("键盘");
        toggle("显示独立数字行", Prefs.NUMBER_ROW, false);
        schemeSelection = choice("罗马字方案", new String[]{"1959 文教部式", "2000 文化观光部式"},
                prefs.scheme().ordinal(), i -> prefs.set("scheme", Romanizer.Scheme.values()[i]));
        choice("输入方式", new String[]{"词典辅助", "严格转写"}, prefs.flag("strict", false) ? 1 : 0,
                i -> prefs.set("strict", i == 1));
        choice("2000 式收音模式", new String[]{"发音与拼写", "拼写优先"},
                prefs.codaMode().ordinal(), i -> prefs.set("rrCodaMode", Romanizer.CodaMode.values()[i]));
        toggle("韩语罗马字候选", "roman", true);
        toggle("汉语拼音与汉字候选", "pinyin", true);
        toggle("日语罗马音候选", "japanese", true);
        toggle("外来语原型候选", "loan", true);
        jamo = toggle("独立字母模式", "jamo", false);

        fuzzySettings();

        section("候选显示");
        LinearLayout badgeRules = settingsBranch(content, "显示候选词检索来源角标", "badge.enabled");
        toggleIn(badgeRules, "显示拼音角标「拼」", "badge.pinyin", true);
        toggleIn(badgeRules, "显示外来语角标「外」", "badge.loan", true);
        toggleIn(badgeRules, "显示日语角标「日」", "badge.japanese", true);

        section("词源与活用");
        toggle("汉谚混写", "mixedHanja", false);
        TextView outputHelp = text("开启时，点选候选直接输出汉字部分。外来语原文可长按输出。", 13);
        outputHelp.setTextColor(0xFF47576E);
        content.addView(outputHelp);
        toggle("长按词源功能", "origins", true);
        toggle("长按活用功能", "conjugation", true);
        styleSelection = choice("默认活用语体", Arrays.stream(Conjugator.Style.values()).map(s -> s.label).toArray(String[]::new),
                prefs.style().ordinal(), i -> prefs.set("style", Conjugator.Style.values()[i]));

        section("词典");
        fullButton("自建词典", () -> startActivity(new Intent(this, CustomDictionaryActivity.class)));
        indexState = text("", 15);
        indexState.setPadding(0, dp(5), 0, dp(6));
        content.addView(indexState);
        importButton = fullButton("导入或替换词典", this::pickFile);
        if (dictionary.hasBuiltin()) restoreButton = fullButton("恢复内置词典", () -> showBusy(dictionary.restoreBuiltin()));
        rebuildButton = fullButton("重新建立索引", () -> showBusy(dictionary.rebuild()));
        deleteButton = fullButton("删除词典", () -> new AlertDialog.Builder(this)
                .setTitle(t("删除导入词典"))
                .setMessage(t("删除后可通过原文件重新导入。"))
                .setNegativeButton(t("取消"), null)
                .setPositiveButton(t("删除"), (dialog, which) -> showBusy(dictionary.remove())).show());
        TextView formats = text("支持国立国语院官方 JSON ZIP 和解压后的 hanja_dict.db。", 13);
        formats.setPadding(0, dp(5), 0, 0);
        formats.setTextColor(0xFF47576E);
        content.addView(formats);
        fullButton("词典来源与许可", this::showDictionaryLicenses);
        content.requestFocus();
    }

    @Override protected void onStart() {
        super.onStart();
        jamo.setChecked(prefs.flag("jamo", false));
        schemeSelection.setSelection(prefs.scheme().ordinal());
        styleSelection.setSelection(prefs.style().ordinal());
        keyboardOffsetSlider.setProgress(prefs.keyboardOffsetPx());
        prefs.observe(syncKeyboardSettings);
        main.post(update);
    }

    @Override protected void onStop() {
        prefs.stopObserving(syncKeyboardSettings);
        main.removeCallbacks(update);
        super.onStop();
    }

    private void showDictionaryLicenses() {
        TextView sources = text("국립국어원 한국어기초사전 · CC BY-SA 2.0 KR\nhttps://krdict.korean.go.kr/\n"
                + "https://creativecommons.org/licenses/by-sa/2.0/kr/\n\n"
                + "Korean Web Annotator · hanja_dict.db\n"
                + "https://github.com/aetherion-nox/korean-web-annotator/releases/tag/v1.1.24\n\n"
                + "JMdict · Electronic Dictionary Research and Development Group · CC BY-SA 4.0\n"
                + "https://www.edrdg.org/edrdg/licence.html\n\nOpenCC · Apache-2.0\n"
                + "https://github.com/BYVoid/OpenCC", 15);
        sources.setPadding(dp(20), dp(12), dp(20), dp(12));
        android.text.util.Linkify.addLinks(sources, android.text.util.Linkify.WEB_URLS);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(sources);
        new AlertDialog.Builder(this).setTitle(t("词典来源与许可")).setView(scroll)
                .setPositiveButton(android.R.string.ok, null).show();
    }

    private void pickFile() {
        Intent action = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        action.addCategory(Intent.CATEGORY_OPENABLE);
        action.setType("*/*");
        startActivityForResult(action, CHOOSE_DICTIONARY);
    }

    @Override protected void onActivityResult(int request, int result, Intent intent) {
        super.onActivityResult(request, result, intent);
        if (request != CHOOSE_DICTIONARY || result != RESULT_OK || intent == null || intent.getData() == null) return;
        Uri uri = intent.getData();
        String name = uri.getLastPathSegment();
        try (Cursor cursor = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) name = cursor.getString(0);
        } catch (RuntimeException ignored) {
            // Some document providers only offer a stream.
        }
        showBusy(dictionary.importFile(uri, name == null ? "词典" : name));
    }

    private void showBusy(boolean accepted) {
        if (!accepted) Toast.makeText(this, t("词典任务正在进行"), Toast.LENGTH_SHORT).show();
        else indexState.setText(t("正在处理词典…"));
    }

    private void refreshDictionary() {
        DictionaryStore.State state = dictionary.state();
        boolean busy = !state.phase().isEmpty();
        String message = state.count() == 0 ? (busy ? "" : t("尚未导入词典")) : state.name() + "\n"
                + String.format(java.util.Locale.CHINA, t("%,d 条 · %s"), state.count(),
                        state.basicOnly() ? t("基础检索和部分模糊匹配可用") : t("索引就绪"));
        if (busy) {
            if (!message.isEmpty()) message += "\n";
            message += t(state.phase()) + (state.percent() < 0 ? "" : " · " + state.percent() + "%")
                    + (state.processed() == 0 ? "" : String.format(java.util.Locale.CHINA, " · %,d %s",
                            state.processed(), state.phase().contains("模糊") || state.phase().contains("拼写")
                                    ? t("个拼写") : t("条")));
            if (state.basicOnly()) {
                message += "\n" + t("可继续输入。留在此页可减少系统暂停建库的机会。");
            }
        }
        if (!state.error().isEmpty()) message += "\n" + t(state.error());
        var storage = dictionary.storage();
        if (!storage.empty()) {
            if (!message.isEmpty()) message += "\n";
            String[] sizes = storage.formatted();
            message += String.format(java.util.Locale.ROOT, t("词典占用：原始词典 %s · 查询库 %s · WAL %s · 其他词典目录 %s"),
                    sizes[0], sizes[1], sizes[2], sizes[3]);
        }
        indexState.setText(message);
        importButton.setEnabled(!busy);
        if (restoreButton != null) restoreButton.setEnabled(!busy);
        rebuildButton.setEnabled(!busy && (state.count() > 0 || !state.error().isEmpty()));
        deleteButton.setEnabled(!busy && (state.count() > 0 || !state.error().isEmpty()));
    }

    private void keyboardPosition() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView position = text(positionLabel(prefs.keyboardOffsetPx()), 15);
        row.addView(position, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        SeekBar slider = new SeekBar(this);
        keyboardOffsetSlider = slider;
        slider.setId(KEYBOARD_POSITION_ID);
        slider.setSaveEnabled(false);
        slider.setContentDescription("键盘上移距离");
        slider.setMax(Prefs.MAX_KEYBOARD_OFFSET_PX);
        slider.setProgress(prefs.keyboardOffsetPx());
        row.addView(button("恢复默认", () -> prefs.setKeyboardOffsetPx(Prefs.DEFAULT_KEYBOARD_OFFSET_PX)));
        content.addView(row);
        content.addView(slider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(38)));
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int value, boolean fromUser) {
                if (fromUser) prefs.setKeyboardOffsetPx(value);
                position.setText(t(positionLabel(value)));
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
    }

    private String positionLabel(int offsetPx) {
        return offsetPx == 0 ? "键盘位置 · 原位" : "键盘位置 · 上移 " + offsetPx + " px";
    }

    private void section(String name) {
        TextView view = text(name, 19);
        view.setPadding(0, dp(18), 0, dp(6));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        content.addView(view);
    }

    private String t(String value) { return UiLanguage.text(this, value); }

    private TextView text(String value, int sp) {
        TextView view = new TextView(this);
        view.setText(t(value));
        view.setTextSize(sp);
        view.setTextColor(0xFF19283F);
        return view;
    }

    private Button button(String name, Runnable click) {
        Button control = new Button(this);
        control.setAllCaps(false);
        control.setText(t(name));
        control.setOnClickListener(view -> click.run());
        return control;
    }

    private Button fullButton(String name, Runnable click) {
        Button control = button(name, click);
        content.addView(control, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
        return control;
    }

    private void fuzzySettings() {
        section("模糊输入");
        toggle("模糊输入总开关", FuzzyConfig.MASTER, true);
        ruleSettings(settingsBranch(content, "汉语拼音模糊匹配", FuzzyConfig.PINYIN), FuzzyConfig.PINYIN);
        LinearLayout english = settingsBranch(content, "英语模糊匹配", FuzzyConfig.ENGLISH);
        ruleSettings(settingsBranch(english, "拼写纠错", FuzzyConfig.SPELL), FuzzyConfig.SPELL);
        ruleSettings(settingsBranch(english, "近似发音匹配", FuzzyConfig.SOUND), FuzzyConfig.SOUND);
        toggleIn(english, "英美拼写兼容", FuzzyConfig.EQUIVALENTS, true);
        toggleIn(english, "模糊前缀匹配", FuzzyConfig.PREFIX, true);
        choiceIn(english, "模糊匹配强度", new String[]{"保守", "均衡", "宽松"}, prefs.fuzzyStrength().ordinal(),
                i -> prefs.set("fuzzy.strength", FuzzyConfig.Strength.values()[i]));
        ruleSettings(settingsBranch(content, "韩语罗马音模糊匹配", FuzzyConfig.KOREAN), FuzzyConfig.KOREAN);
        ruleSettings(settingsBranch(content, "日语模糊音", FuzzyConfig.JAPANESE), FuzzyConfig.JAPANESE);
    }

    private LinearLayout settingsBranch(LinearLayout parent, String label, String key) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(toggleControl(label, key, true), new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(12), 0, 0, 0);
        body.setVisibility(View.GONE);
        Button disclosure = button("展开", () -> {});
        disclosure.setContentDescription("展开" + label);
        disclosure.setOnClickListener(ignored -> {
            boolean open = body.getVisibility() != View.VISIBLE;
            body.setVisibility(open ? View.VISIBLE : View.GONE);
            disclosure.setText(t(open ? "收起" : "展开"));
            disclosure.setContentDescription((open ? "收起" : "展开") + label);
        });
        row.addView(disclosure, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));
        parent.addView(row);
        parent.addView(body);
        return body;
    }

    private void ruleSettings(LinearLayout body, String group) {
        LinearLayout actions = new LinearLayout(this);
        body.addView(actions);
        java.util.List<Switch> rules = new java.util.ArrayList<>();
        actions.addView(button("全部开启", () -> rules.forEach(rule -> rule.setChecked(true))),
                new LinearLayout.LayoutParams(0, dp(44), 1));
        actions.addView(button("全部关闭", () -> rules.forEach(rule -> rule.setChecked(false))),
                new LinearLayout.LayoutParams(0, dp(44), 1));
        actions.addView(button("恢复默认", () -> rules.forEach(rule -> rule.setChecked(true))),
                new LinearLayout.LayoutParams(0, dp(44), 1));
        for (FuzzyConfig.Rule rule : FuzzyConfig.Rule.values())
            if (rule.group.equals(group)) rules.add(toggleIn(body, rule.label, rule.key(), true));
    }

    private Switch toggle(String label, String key, boolean fallback) {
        return toggleIn(content, label, key, fallback);
    }

    private Switch toggleIn(LinearLayout parent, String label, String key, boolean fallback) {
        Switch control = toggleControl(label, key, fallback);
        parent.addView(control, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return control;
    }

    private Switch toggleControl(String label, String key, boolean fallback) {
        Switch control = new Switch(this);
        control.setText(t(label));
        control.setTextSize(15);
        control.setMinHeight(dp(43));
        control.setChecked(prefs.flag(key, fallback));
        control.setOnCheckedChangeListener((view, on) -> prefs.set(key, on));
        return control;
    }

    private Spinner choice(String label, String[] values, int selected, IntConsumer update) {
        return choiceIn(content, label, values, selected, update);
    }

    private Spinner choiceIn(LinearLayout parent, String label, String[] values, int selected, IntConsumer update) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = text(label, 15);
        title.setMinHeight(dp(30));
        title.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Spinner spinner = new Spinner(this);
        spinner.setContentDescription(t(label));
        spinner.setMinimumHeight(dp(44));
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item,
                Arrays.stream(values).map(this::t).toArray(String[]::new)) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                TextView value = (TextView) super.getView(position, recycled, parent);
                value.setSingleLine(false);
                value.setEllipsize(null);
                return value;
            }

            @Override public View getDropDownView(int position, View recycled, ViewGroup parent) {
                TextView value = (TextView) super.getDropDownView(position, recycled, parent);
                value.setSingleLine(false);
                value.setEllipsize(null);
                return value;
            }
        };
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinner.setAdapter(adapter);
        spinner.setSelection(selected);
        spinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(android.widget.AdapterView<?> parent, View view, int position, long id) {
                update.accept(position);
            }
            @Override public void onNothingSelected(android.widget.AdapterView<?> parent) {}
        });
        row.addView(spinner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.6f));
        parent.addView(row);
        return spinner;
    }

    private int dp(float size) { return Math.round(size * getResources().getDisplayMetrics().density); }
}
