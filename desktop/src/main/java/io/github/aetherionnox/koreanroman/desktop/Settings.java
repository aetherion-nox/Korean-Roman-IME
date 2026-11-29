package io.github.aetherionnox.koreanroman.desktop;

import android.net.Uri;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.GridLayout;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class Settings {
    private final Engine engine;
    private final DictionaryStore dictionary;
    private JFrame frame;
    private final DefaultListModel<DictionaryStore.CustomEntry> entries = new DefaultListModel<>();
    private final JList<DictionaryStore.CustomEntry> list = new JList<>(entries);
    private final JTextField filter = new JTextField();
    private final JLabel status = new JLabel();
    private final JLabel page = new JLabel();
    private int offset;
    private boolean busy;

    Settings(Engine engine) { this.engine = engine; dictionary = engine.dictionary; }

    void show() {
        if (frame != null) {
            frame.setVisible(true);
            frame.toFront();
            return;
        }
        frame = new JFrame("Korean Roman IME");
        frame.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        var tabs = new JTabbedPane();
        tabs.addTab("输入设置", input());
        tabs.addTab("词库", dictionaries());
        tabs.addTab("自建词典", personal());
        frame.add(tabs);
        frame.setSize(690, 500);
        frame.setLocationByPlatform(true);
        frame.setVisible(true);
        refresh();
        new Timer(750, event -> {
            if (!frame.isVisible()) return;
            var state = dictionary.state();
            status.setText(state.error().isEmpty()
                    ? state.name() + "  " + state.count() + "  " + state.phase() + "  "
                        + (state.percent() < 0 ? "" : state.percent() + "%")
                    : state.error());
        }).start();
    }

    private JPanel input() {
        var panel = new JPanel(new GridLayout(0, 2, 6, 6));
        toggle(panel, "1959 式", "moe", false);
        toggle(panel, "独立字母模式", "jamo", false);
        toggle(panel, "韩语罗马字", "roman", true);
        toggle(panel, "汉语拼音", "pinyin", true);
        toggle(panel, "外来语原文", "loan", true);
        toggle(panel, "日语读音", "japanese", true);
        toggle(panel, "模糊匹配", "fuzzy", true);
        toggle(panel, "汉谚混写", "mixed", false);
        toggle(panel, "主体敬语", "honorific", false);
        var styles = new JComboBox<>(Conjugator.Style.values());
        styles.setSelectedItem(Conjugator.Style.valueOf(engine.settings.get("style", "POLITE")));
        styles.addActionListener(event -> engine.settings.put("style", ((Conjugator.Style) styles.getSelectedItem()).name()));
        panel.add(new JLabel("活用语体"));
        panel.add(styles);
        var keys = new JComboBox<>(new String[]{"F6", "F7", "F8", "F9"});
        keys.setSelectedIndex(Math.max(0, Math.min(3, engine.settings.getInt("menuKey", 118) - 117)));
        keys.addActionListener(event -> engine.settings.putInt("menuKey", keys.getSelectedIndex() + 117));
        panel.add(new JLabel("活用和词源菜单"));
        panel.add(keys);
        return panel;
    }

    private void toggle(JPanel panel, String title, String key, boolean fallback) {
        var item = new JCheckBox(title, engine.settings.getBoolean(key, fallback));
        item.addActionListener(event -> engine.settings.putBoolean(key, item.isSelected()));
        panel.add(item);
    }

    private JPanel dictionaries() {
        var panel = new JPanel(new BorderLayout());
        var buttons = new JPanel();
        button(buttons, "导入 ZIP / SQLite", () -> {
            Path path = choose(false);
            if (path != null) submitted(dictionary.importFile(new Uri(path), path.getFileName().toString()));
        });
        button(buttons, "初始化内置词库", () -> submitted(dictionary.restoreBuiltin()));
        button(buttons, "重建索引", () -> submitted(dictionary.rebuild()));
        panel.add(buttons, BorderLayout.NORTH);
        panel.add(status, BorderLayout.CENTER);
        return panel;
    }

    private void submitted(boolean accepted) {
        if (!accepted) message("词库正在处理，或当前安装包未附带内置词库。");
    }

    private JPanel personal() {
        var panel = new JPanel(new BorderLayout());
        var search = new JPanel(new BorderLayout());
        search.add(filter);
        var searchButton = new JButton("搜索");
        searchButton.addActionListener(event -> { offset = 0; refresh(); });
        search.add(searchButton, BorderLayout.EAST);
        panel.add(search, BorderLayout.NORTH);
        list.setCellRenderer((owner, value, index, selected, focus) -> new DefaultListCellRenderer()
                .getListCellRendererComponent(owner, value.prototype() + " · " + value.origin()
                        + "  " + value.partOfSpeech() + "  " + value.definition(), index, selected, focus));
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        panel.add(new JScrollPane(list));
        var buttons = new JPanel(new GridLayout(0, 4, 3, 3));
        button(buttons, "新增", () -> edit(null));
        button(buttons, "编辑", () -> { if (list.getSelectedValue() != null) edit(list.getSelectedValue()); });
        button(buttons, "删除", this::delete);
        button(buttons, "导入 JSON", this::importJson);
        button(buttons, "导出 JSON", this::exportJson);
        button(buttons, "上一页", () -> { offset = Math.max(0, offset - 100); refresh(); });
        button(buttons, "下一页", () -> { if (entries.size() == 100) { offset += 100; refresh(); } });
        buttons.add(page);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    private void refresh() {
        String text = filter.getText();
        int from = offset;
        work(() -> dictionary.listCustom(text, from, 100), items -> {
            entries.clear();
            entries.addAll(items);
            page.setText("第 " + (from / 100 + 1) + " 页");
        });
    }

    private void edit(DictionaryStore.CustomEntry item) {
        var values = new JPanel(new GridLayout(0, 2));
        var prototype = new JTextField(item == null ? "" : item.prototype());
        var origin = new JTextField(item == null ? "" : item.origin());
        var definition = new JTextField(item == null ? "" : item.definition());
        var pos = new JTextField(item == null ? "" : item.partOfSpeech());
        for (var field : List.of("原型", prototype, "词源", origin, "释义（可选）", definition, "词性（可选）", pos))
            values.add(field instanceof String text ? new JLabel(text) : (JTextField) field);
        if (JOptionPane.showConfirmDialog(frame, values, "自建词条", JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
            save(item == null ? 0 : item.id(), prototype.getText(), origin.getText(), definition.getText(), pos.getText(), false);
    }

    private void save(long id, String prototype, String origin, String definition, String pos, boolean override) {
        work(() -> dictionary.saveCustom(id, prototype, origin, definition, pos, override), result -> {
            if (result.saved()) refresh();
            else if (!result.warning().isEmpty()) {
                if (JOptionPane.showConfirmDialog(frame, result.warning(), "仍然保存？",
                        JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
                    save(id, prototype, origin, definition, pos, true);
            } else message(result.error());
        });
    }

    private void delete() {
        DictionaryStore.CustomEntry item = list.getSelectedValue();
        if (item != null && JOptionPane.showConfirmDialog(frame, item.prototype() + " · " + item.origin(),
                "删除词条？", JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
            work(() -> dictionary.deleteCustom(item.id()), result -> refresh());
    }

    private void importJson() {
        Path path = choose(false);
        if (path == null) return;
        work(() -> {
            try (var source = Files.newInputStream(path)) { return dictionary.importCustom(source, false); }
        }, result -> {
            StringBuilder summary = new StringBuilder("新增 " + result.added() + "，重复 " + result.duplicates());
            for (var issue : result.issues().stream().limit(15).toList())
                summary.append("\n第 ").append(issue.row()).append(" 行 ").append(issue.message());
            message(summary.toString());
            refresh();
        });
    }

    private void exportJson() {
        Path path = choose(true);
        if (path == null) return;
        if (Files.exists(path) && JOptionPane.showConfirmDialog(frame, path.getFileName().toString(),
                "替换已有文件？", JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        work(() -> {
            Path temporary = Files.createTempFile(path.toAbsolutePath().getParent(), "ime-export-", ".json");
            try {
                try (var output = Files.newOutputStream(temporary)) { dictionary.exportCustom(output); }
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return path;
            } finally { Files.deleteIfExists(temporary); }
        }, saved -> message("已导出 " + saved.getFileName()));
    }

    private Path choose(boolean save) {
        var chooser = new JFileChooser();
        int result = save ? chooser.showSaveDialog(frame) : chooser.showOpenDialog(frame);
        return result == JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile().toPath() : null;
    }

    private static void button(JPanel panel, String label, Runnable action) {
        var button = new JButton(label);
        button.addActionListener(event -> action.run());
        panel.add(button);
    }

    private <T> void work(Callable<T> action, Consumer<T> success) {
        if (busy) return;
        busy = true;
        new SwingWorker<T, Void>() {
            @Override protected T doInBackground() throws Exception { return action.call(); }
            @Override protected void done() {
                busy = false;
                try { success.accept(get()); }
                catch (Exception error) { message(error.getCause() == null ? error.toString() : error.getCause().toString()); }
            }
        }.execute();
    }

    private void message(String text) { JOptionPane.showMessageDialog(frame, text); }
}
