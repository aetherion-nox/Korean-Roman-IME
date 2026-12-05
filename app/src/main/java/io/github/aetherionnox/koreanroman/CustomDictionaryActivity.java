package io.github.aetherionnox.koreanroman;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

public final class CustomDictionaryActivity extends Activity {
    private static final int IMPORT = 61, EXPORT = 62, PAGE_SIZE = 40;
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private DictionaryStore dictionary;
    private LinearLayout rows;
    private EditText search;
    private Button showMore;
    private TextView status;
    private int generation, offset;
    private final Runnable runSearch = this::reload;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle(t("自建词典"));
        dictionary = DictionaryStore.getForAndroidIme(this);
        LinearLayout body = column();
        setContentView(body);
        body.setOnApplyWindowInsetsListener((view, insets) -> {
            int top = insets.getSystemWindowInsetTop();
            int bottom = insets.getSystemWindowInsetBottom();
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                top = insets.getInsets(WindowInsets.Type.systemBars()).top;
                bottom = insets.getInsets(WindowInsets.Type.systemBars()).bottom;
            }
            view.setPadding(dp(14), top + dp(6), dp(14), bottom + dp(6));
            return insets;
        });
        TextView title = new TextView(this);
        title.setText(t("自建词典"));
        title.setTextSize(23);
        body.addView(title);
        search = field("搜索自建词条", false);
        body.addView(search);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                generation++;
                main.removeCallbacks(runSearch);
                main.postDelayed(runSearch, 180);
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout actions = new LinearLayout(this);
        action(actions, "新增词条", () -> edit(null));
        action(actions, "导入 JSON", () -> choose(IMPORT));
        action(actions, "导出 JSON", () -> choose(EXPORT));
        body.addView(actions);

        status = new TextView(this);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status);
        ScrollView scroll = new ScrollView(this);
        rows = column();
        scroll.addView(rows);
        body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        showMore = button("显示更多词条", () -> loadPage(generation, offset));
        body.addView(showMore);
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        reload();
    }

    private void reload() {
        generation++;
        offset = 0;
        rows.removeAllViews();
        loadPage(generation, 0);
    }

    private void loadPage(int ticket, int start) {
        String query = search.getText().toString();
        showMore.setVisibility(View.GONE);
        background(() -> dictionary.listCustom(query, start, PAGE_SIZE + 1), entries -> {
            if (ticket != generation) return;
            int shown = Math.min(PAGE_SIZE, entries.size());
            for (int i = 0; i < shown; i++) showEntry(entries.get(i));
            offset = start + shown;
            status.setText(offset == 0 ? t("没有匹配的自建词条") : "");
            showMore.setVisibility(entries.size() > PAGE_SIZE ? View.VISIBLE : View.GONE);
        });
    }

    private void showEntry(DictionaryStore.CustomEntry entry) {
        Button row = button(entry.prototype() + " · " + entry.origin()
                + (entry.definition().isEmpty() ? "" : "\n" + entry.definition()), () -> edit(entry));
        row.setAllCaps(false);
        row.setGravity(android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL);
        row.setMaxLines(3);
        row.setEllipsize(android.text.TextUtils.TruncateAt.END);
        rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
    }

    private void edit(DictionaryStore.CustomEntry entry) {
        LinearLayout inputs = column();
        inputs.setPadding(dp(20), dp(4), dp(20), dp(4));
        EditText prototype = field("原型（必填）", false);
        EditText origin = field("词源（必填）", false);
        EditText definition = field("释义（选填）", true);
        EditText pos = field("词性（选填）", false);
        if (entry != null) {
            prototype.setText(entry.prototype());
            origin.setText(entry.origin());
            definition.setText(entry.definition());
            pos.setText(entry.partOfSpeech());
        }
        inputs.addView(prototype);
        inputs.addView(origin);
        inputs.addView(definition);
        inputs.addView(pos);
        ScrollView editor = new ScrollView(this);
        editor.addView(inputs);
        long id = entry == null ? 0 : entry.id();
        AlertDialog.Builder builder = new AlertDialog.Builder(this)
                .setTitle(t(entry == null ? "新增词条" : "编辑词条")).setView(editor)
                .setNegativeButton(t("取消"), null).setPositiveButton(t("保存词条"), null);
        if (id != 0) builder.setNeutralButton(t("删除"), null);
        AlertDialog dialog = builder.create();
        dialog.setOnShowListener(ignored -> {
            Button save = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
            save.setOnClickListener(view -> save(dialog, save, id, prototype.getText().toString(),
                    origin.getText().toString(), definition.getText().toString(), pos.getText().toString(), false));
            if (id != 0) dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view ->
                    new AlertDialog.Builder(this).setTitle(t("删除自建词条？"))
                            .setMessage(entry.prototype() + " · " + entry.origin())
                            .setNegativeButton(t("取消"), null).setPositiveButton(t("删除"), (d, which) ->
                                    background(() -> dictionary.deleteCustom(id), deleted -> {
                                        dialog.dismiss();
                                        reload();
                                    })).show());
        });
        dialog.show();
    }

    private void save(AlertDialog dialog, Button save, long id, String prototype, String origin,
                      String definition, String pos, boolean allowWarning) {
        save.setEnabled(false);
        background(() -> dictionary.saveCustom(id, prototype, origin, definition, pos, allowWarning), result -> {
            if (!dialog.isShowing()) return;
            save.setEnabled(true);
            if (result.saved()) {
                dialog.dismiss();
                reload();
            } else if (!result.error().isEmpty()) {
                message("无法保存词条", t(result.error()));
            } else {
                new AlertDialog.Builder(this).setTitle(t("词源校验警告")).setMessage(t(result.warning()))
                        .setNegativeButton(t("取消"), null).setPositiveButton(t("仍然保存"), (d, which) ->
                                save(dialog, save, id, prototype, origin, definition, pos, true)).show();
            }
        }, () -> save.setEnabled(true));
    }

    private void choose(int action) {
        Intent pick = new Intent(action == IMPORT ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .setType(action == IMPORT ? "*/*" : "application/json")
                .addCategory(Intent.CATEGORY_OPENABLE);
        if (action == EXPORT) pick.putExtra(Intent.EXTRA_TITLE, "korean-custom-dictionary.json");
        startActivityForResult(pick, action);
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (request == IMPORT) importFile(uri, false);
        else if (request == EXPORT) background(() -> {
            try (var out = getContentResolver().openOutputStream(uri, "wt")) {
                if (out == null) throw new IOException("无法打开 JSON 文件");
                dictionary.exportCustom(out);
                return true;
            }
        }, completed -> message("导出 JSON", t("已导出自建词典")));
    }

    private void importFile(Uri uri, boolean allowWarnings) {
        status.setText(t("正在导入自建词典…"));
        background(() -> {
            try (var in = getContentResolver().openInputStream(uri)) {
                if (in == null) throw new IOException("无法打开 JSON 文件");
                return dictionary.importCustom(in, allowWarnings);
            }
        }, report -> {
            reload();
            showReport(uri, report);
        }, this::reload);
    }

    private void showReport(Uri uri, DictionaryStore.CustomImport report) {
        List<DictionaryStore.ImportIssue> issues = report.issues();
        StringBuilder summary = new StringBuilder(t("已导入")).append(" ").append(report.added())
                .append(" · ").append(t("重复词条")).append(" ").append(report.duplicates())
                .append(" · ").append(t("未导入")).append(" ").append(issues.size());
        for (DictionaryStore.ImportIssue issue : issues)
            summary.append("\n#").append(issue.row()).append("  ").append(t(issue.message()));
        AlertDialog.Builder dialog = new AlertDialog.Builder(this).setTitle(t("导入 JSON"))
                .setMessage(summary).setNegativeButton(t("关闭"), null);
        if (issues.stream().anyMatch(DictionaryStore.ImportIssue::warning))
            dialog.setPositiveButton(t("仍然导入警告词条"), (d, which) -> importFile(uri, true));
        dialog.show();
    }

    private void message(String title, String text) {
        new AlertDialog.Builder(this).setTitle(t(title)).setMessage(text).setPositiveButton(t("关闭"), null).show();
    }

    private interface Work<T> { T run() throws Exception; }

    private <T> void background(Work<T> work, Consumer<T> apply) {
        background(work, apply, () -> {});
    }

    private <T> void background(Work<T> work, Consumer<T> apply, Runnable onFailure) {
        IO.execute(() -> {
            try {
                T result = work.run();
                main.post(() -> { if (active()) apply.accept(result); });
            } catch (Exception error) {
                android.util.Log.w("RomanIME", "Personal dictionary operation failed", error);
                String detail = error instanceof org.json.JSONException ? "不支持的自建词典 JSON 格式"
                        : error instanceof IOException ? error.getMessage() : null;
                main.post(() -> {
                    if (!active()) return;
                    onFailure.run();
                    message("自建词典操作失败", t(detail == null ? "无法读取或写入自建词典" : detail));
                });
            }
        });
    }

    private boolean active() { return !isFinishing() && !isDestroyed(); }
    private String t(String key) { return UiLanguage.text(this, key); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private EditText field(String label, boolean multi) {
        EditText field = new EditText(this);
        field.setInputType(InputType.TYPE_CLASS_TEXT | (multi ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        field.setSingleLine(!multi);
        if (multi) field.setMaxLines(4);
        field.setHint(t(label));
        return field;
    }

    private Button button(String name, Runnable onClick) {
        Button button = new Button(this);
        button.setText(t(name));
        button.setOnClickListener(v -> onClick.run());
        return button;
    }

    private void action(LinearLayout parent, String name, Runnable onClick) {
        parent.addView(button(name, onClick), new LinearLayout.LayoutParams(0, -2, 1));
    }
}
