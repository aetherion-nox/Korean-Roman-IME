package io.github.aetherionnox.koreanroman.desktop;

import android.net.Uri;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.FuzzyConfig;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;
import javax.swing.*;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.GridLayout;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

final class Settings {
    private static final String VERSION = loadVersion();
    private final Engine engine;
    private final DictionaryStore dictionary;
    private JFrame frame;
    private JTabbedPane tabs;
    private UiText language;
    private final DefaultListModel<DictionaryStore.CustomEntry> entries = new DefaultListModel<>();
    private final JList<DictionaryStore.CustomEntry> list = new JList<>(entries);
    private final JTextField filter = new JTextField();
    private final JLabel status = new JLabel();
    private final JLabel stage = new JLabel();
    private final JLabel dictionaryStorage = new JLabel();
    private final JProgressBar progress = new JProgressBar();
    private JButton importDictionary;
    private JButton restoreDictionary;
    private JButton rebuildIndex;
    private final JLabel page = new JLabel();
    private int offset;
    private boolean busy, rebuilding, storageReading;
    private DictionaryStore.Storage lastStorage;

    Settings(Engine engine) { this.engine = engine; dictionary = engine.dictionary; }

    private static String loadVersion() {
        try (var stream = Settings.class.getResourceAsStream("/windows-version.txt")) {
            if (stream != null) return new String(stream.readAllBytes(), java.nio.charset.StandardCharsets.US_ASCII).strip();
        } catch (java.io.IOException unavailable) {
            // An unpackaged developer build may omit the version resource.
        }
        return "development";
    }

    void show() {
        if (frame != null) {
            showFrame();
            return;
        }
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            SwingUtilities.updateComponentTreeUI(list);
            SwingUtilities.updateComponentTreeUI(filter);
        } catch (ReflectiveOperationException | UnsupportedLookAndFeelException unavailable) {
            // The standard Java look and feel remains available.
        }
        frame = new JFrame();
        Path icon = engine.assets.resolve("ime.png");
        if (Files.isRegularFile(icon)) frame.setIconImage(new ImageIcon(icon.toString()).getImage());
        frame.setDefaultCloseOperation(WindowConstants.HIDE_ON_CLOSE);
        rebuildUi(0);
        frame.setMinimumSize(new Dimension(630, 470));
        frame.setSize(850, 620);
        frame.setLocationByPlatform(true);
        showFrame();
        new Timer(750, event -> {
            if (!frame.isVisible()) return;
            refreshDictionary();
        }).start();
    }

    private void rebuildUi(int tab) {
        rebuilding = true;
        language = UiText.selected(engine.settings);
        JComponent.setDefaultLocale(language.locale);
        frame.setLocale(language.locale);
        frame.setTitle(t("韩语罗马字输入法设置") + " · Windows v" + VERSION);
        var languages = new JComboBox<>(UiText.values());
        languages.setSelectedItem(language);
        languages.addActionListener(event -> {
            UiText selected = (UiText) languages.getSelectedItem();
            if (rebuilding || selected == null || selected == language) return;
            int current = tabs.getSelectedIndex();
            SwingUtilities.invokeLater(() -> {
                engine.settings.put(UiText.KEY, selected.name());
                rebuildUi(current);
            });
        });
        var locale = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.TRAILING));
        var updates = new JButton(t("检查更新"));
        updates.setName("check-windows-update");
        updates.addActionListener(event -> checkForUpdates(updates));
        locale.add(updates);
        locale.add(new JLabel(t("界面语言 / Language")));
        locale.add(languages);
        tabs = new JTabbedPane();
        tabs.addTab(t("词库与索引"), dictionaries());
        tabs.addTab(t("输入与快捷键"), input());
        tabs.addTab(t("候选显示"), appearance());
        tabs.addTab(t("自建词典"), personal());
        tabs.addTab(t("模糊输入"), fuzzy());
        tabs.setSelectedIndex(tab);
        tabs.addChangeListener(event -> { if (tabs.getSelectedIndex() == 3) refresh(); });
        var content = new JPanel(new BorderLayout());
        content.setBorder(BorderFactory.createEmptyBorder(12, 16, 14, 16));
        var header = new JPanel(new BorderLayout(12, 0));
        header.setBorder(BorderFactory.createEmptyBorder(0, 4, 10, 0));
        var heading = new JLabel(t("输入法设置"));
        heading.setFont(heading.getFont().deriveFont(Font.BOLD, 20f));
        header.add(heading, BorderLayout.WEST);
        header.add(locale, BorderLayout.EAST);
        content.add(header, BorderLayout.NORTH);
        content.add(tabs);
        frame.setContentPane(content);
        refreshDictionary();
        if (tab == 3) refresh();
        frame.revalidate();
        frame.repaint();
        rebuilding = false;
    }

    private void checkForUpdates(JButton button) {
        button.setEnabled(false);
        button.setText(t("正在检查更新…"));
        new SwingWorker<WindowsUpdate.Result, Void>() {
            @Override protected WindowsUpdate.Result doInBackground() throws java.io.IOException {
                return WindowsUpdate.check(VERSION);
            }

            @Override protected void done() {
                button.setEnabled(true);
                button.setText(t("检查更新"));
                try {
                    var result = get();
                    var stable = result.stable();
                    var prerelease = result.prerelease();
                    String summary = t("当前安装的 Windows 版本：v%s", VERSION) + "\n\n"
                            + t("正式版：%s", stable.map(release -> "v" + release.version()).orElseGet(() -> t("没有可下载的更新")))
                            + "\n" + t("预发行版：%s", prerelease.map(release -> "v" + release.version()).orElseGet(() -> t("没有可下载的更新")));
                    if (stable.isEmpty() && prerelease.isEmpty()) {
                        JOptionPane.showMessageDialog(frame, summary, t("检查更新"), JOptionPane.INFORMATION_MESSAGE);
                        return;
                    }
                    var options = new java.util.ArrayList<String>();
                    var releases = new java.util.ArrayList<WindowsUpdate.Release>();
                    stable.ifPresent(release -> { options.add(t("打开正式版页面")); releases.add(release); });
                    prerelease.ifPresent(release -> { options.add(t("打开预发行版页面")); releases.add(release); });
                    options.add(t("关闭"));
                    int answer = JOptionPane.showOptionDialog(frame, summary + "\n\n" + t("更新不会自动安装。"),
                            t("检查更新"), JOptionPane.DEFAULT_OPTION, JOptionPane.INFORMATION_MESSAGE,
                            null, options.toArray(), options.get(options.size() - 1));
                    if (answer >= 0 && answer < releases.size()) openUpdatePage(releases.get(answer));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                } catch (java.util.concurrent.ExecutionException | RuntimeException unavailable) {
                    JOptionPane.showMessageDialog(frame, t("无法检查更新。请稍后重试。"),
                            t("检查更新"), JOptionPane.WARNING_MESSAGE);
                }
            }
        }.execute();
    }

    private void openUpdatePage(WindowsUpdate.Release release) {
        try {
            if (java.awt.Desktop.isDesktopSupported()
                    && java.awt.Desktop.getDesktop().isSupported(java.awt.Desktop.Action.BROWSE)) {
                java.awt.Desktop.getDesktop().browse(release.page());
                return;
            }
        } catch (java.io.IOException | RuntimeException unavailable) {
            // The available update is still valid if no browser can be launched.
        }
        JOptionPane.showInputDialog(frame, t("复制发行页面地址："), release.page().toString());
    }

    private String t(String key, Object... args) { return language.text(key, args); }

    private void showFrame() {
        frame.setExtendedState(JFrame.NORMAL);
        frame.setAlwaysOnTop(true);
        frame.setVisible(true);
        frame.toFront();
        SwingUtilities.invokeLater(() -> frame.setAlwaysOnTop(false));
    }

    private JPanel input() {
        var panel = new JPanel(new GridLayout(0, 2, 6, 6));
        panel.add(new JLabel(t("罗马字方案")));
        var schemes = new JComboBox<>(new String[]{t("2000 文化观光部式"), t("1959 文教部式")});
        schemes.setSelectedIndex(engine.settings.getBoolean("moe", false) ? 1 : 0);
        schemes.addActionListener(event -> engine.settings.putBoolean("moe", schemes.getSelectedIndex() == 1));
        panel.add(schemes);
        panel.add(new JLabel(t("2000 式收音模式")));
        String[] codaLabels = {"发音与拼写", "拼写优先"};
        var codaModes = new JComboBox<>(java.util.Arrays.stream(codaLabels).map(this::t).toArray(String[]::new));
        codaModes.setSelectedIndex(engine.codaMode().ordinal());
        codaModes.addActionListener(event -> engine.settings.put("rrCodaMode",
                Romanizer.CodaMode.values()[codaModes.getSelectedIndex()].name()));
        panel.add(codaModes);
        toggle(panel, "韩语罗马字", "roman", true);
        toggle(panel, "汉语拼音", "pinyin", true);
        toggle(panel, "外来语原文", "loan", true);
        toggle(panel, "日语读音", "japanese", true);
        toggle(panel, "汉谚混写", "mixed", false);
        // Finish the odd checkbox row before adding paired labels and fields.
        panel.add(Box.createGlue());
        var styles = new JComboBox<>(Conjugator.Style.values());
        styles.setRenderer((list, style, index, selected, focus) -> new DefaultListCellRenderer()
                .getListCellRendererComponent(list, style == null ? "" : t(style.label), index, selected, focus));
        styles.setSelectedItem(Conjugator.Style.valueOf(engine.settings.get("style", "POLITE")));
        styles.addActionListener(event -> engine.settings.put("style", ((Conjugator.Style) styles.getSelectedItem()).name()));
        panel.add(new JLabel(t("默认活用语体")));
        panel.add(styles);
        var separators = new JTextField(SeparationKeys.load(engine.home).characters(), 12);
        addKeyField(panel, "分词符号", separators);
        separators.setToolTipText(t(SeparationKeys.INVALID));

        CandidatePagingKeys paging = CandidatePagingKeys.load(engine.home);
        var previousPage = new JTextField(CandidatePagingKeys.label(paging.previous()), 12);
        var nextPage = new JTextField(CandidatePagingKeys.label(paging.next()), 12);
        addKeyField(panel, "候选上一页", previousPage);
        addKeyField(panel, "候选下一页", nextPage);
        previousPage.setToolTipText(t(CandidatePagingKeys.INVALID));
        nextPage.setToolTipText(t(CandidatePagingKeys.INVALID));

        Shortcuts saved = Shortcuts.load(engine.home);
        var action = new JTextField(Shortcuts.label(saved.action()), 12);
        var settings = new JTextField(Shortcuts.label(saved.settings()), 12);
        action.setName("annotation-action-shortcut");
        settings.setName("open-settings-shortcut");
        addKeyField(panel, "活用／词尾、候选与词源", action);
        addKeyField(panel, "打开设置", settings);

        var status = new JLabel(" ");
        bindAutosave(status, () -> SeparationKeys.parse(separators.getText()).save(engine.home), separators);
        bindAutosave(status, () -> CandidatePagingKeys.parse(previousPage.getText(), nextPage.getText())
                .save(engine.home), previousPage, nextPage);
        bindAutosave(status, () -> new Shortcuts(Shortcuts.parse(action.getText()), Shortcuts.parse(settings.getText()),
                Shortcuts.load(engine.home).fontSize()).save(engine.home), action, settings);

        var section = new JPanel(new BorderLayout(0, 12));
        section.setBorder(BorderFactory.createEmptyBorder(18, 24, 18, 24));
        var scroll = new JScrollPane(panel);
        scroll.setBorder(null);
        section.add(scroll, BorderLayout.CENTER);
        var footer = new JPanel(new BorderLayout(0, 6));
        footer.add(new JLabel("<html>" + t("更改按键后自动保存。例如 Space、Ctrl + Tab、Alt + CapsLock。")
                + "<br>" + t("Enter：提交；Shift 单按：韩英切换；CapsLock：韩语字母／英文大小写")
                + "<br>" + t("每种语体同时列出普通形和主语敬语形。") + "</html>"), BorderLayout.NORTH);
        footer.add(status, BorderLayout.CENTER);
        var reset = new JButton(t("恢复默认"));
        reset.setName("reset-input-shortcuts");
        reset.addActionListener(event -> {
            separators.setText(SeparationKeys.DEFAULT.characters());
            previousPage.setText(CandidatePagingKeys.label(CandidatePagingKeys.DEFAULT.previous()));
            nextPage.setText(CandidatePagingKeys.label(CandidatePagingKeys.DEFAULT.next()));
            action.setText(Shortcuts.label(Shortcuts.DEFAULT.action()));
            settings.setText(Shortcuts.label(Shortcuts.DEFAULT.settings()));
            for (var field : new JTextField[]{separators, nextPage, settings}) field.postActionEvent();
        });
        var bottom = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.TRAILING, 0, 0));
        bottom.add(reset);
        footer.add(bottom, BorderLayout.SOUTH);
        section.add(footer, BorderLayout.SOUTH);
        return section;
    }

    private void addKeyField(JPanel panel, String message, JTextField field) {
        var label = new JLabel(t(message));
        label.setLabelFor(field);
        panel.add(label);
        panel.add(field);
    }

    @FunctionalInterface
    private interface SaveKeys { void run() throws java.io.IOException; }

    private void bindAutosave(JLabel status, SaveKeys save, JTextField... fields) {
        var timer = new javax.swing.Timer(450, event -> {
            try {
                save.run();
                status.setText(" ");
            } catch (IllegalArgumentException | java.io.IOException error) {
                status.setText(language.error(error.getMessage()));
            }
        });
        timer.setRepeats(false);
        var listener = new javax.swing.event.DocumentListener() {
            public void insertUpdate(javax.swing.event.DocumentEvent event) { timer.restart(); }
            public void removeUpdate(javax.swing.event.DocumentEvent event) { timer.restart(); }
            public void changedUpdate(javax.swing.event.DocumentEvent event) { timer.restart(); }
        };
        for (var field : fields) {
            field.getDocument().addDocumentListener(listener);
            var flush = (Runnable) () -> {
                if (timer.isRunning()) {
                    timer.stop();
                    timer.getActionListeners()[0].actionPerformed(
                            new java.awt.event.ActionEvent(field, java.awt.event.ActionEvent.ACTION_PERFORMED, ""));
                }
            };
            field.addActionListener(event -> flush.run());
            field.addFocusListener(new java.awt.event.FocusAdapter() {
                @Override public void focusLost(java.awt.event.FocusEvent event) { flush.run(); }
            });
        }
    }

    private JPanel appearance() {
        var panel = new JPanel();
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        panel.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));
        var label = new JLabel();
        var preview = new JLabel("한글  한국어  공부하다");
        var slider = new JSlider(12, 56, Shortcuts.load(engine.home).fontSize());
        slider.setAlignmentX(0);
        label.setLabelFor(slider);
        Runnable refresh = () -> {
            label.setText(t("候选谚文字号 %d", slider.getValue()));
            preview.setFont(preview.getFont().deriveFont((float) slider.getValue()));
        };
        slider.addChangeListener(event -> refresh.run());
        panel.add(label);
        panel.add(slider);
        panel.add(preview);
        var controls = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 12));
        controls.setAlignmentX(0);
        button(controls, "保存字号", () -> saveCandidateFontSize(slider.getValue()));
        button(controls, "恢复默认", () -> {
            if (saveCandidateFontSize(Shortcuts.DEFAULT_FONT))
                slider.setValue(Shortcuts.DEFAULT_FONT); // Refresh the preview after the write succeeds.
        }).setName("reset-candidate-font-size");
        panel.add(controls);
        refresh.run();
        return panel;
    }

    private boolean saveCandidateFontSize(int size) {
        try {
            Shortcuts.saveFontSize(engine.home, size);
            return true;
        } catch (java.io.IOException error) {
            message(language.error(error.getMessage()));
            return false;
        }
    }

    private JPanel fuzzy() {
        var body = vertical();
        body.setBorder(BorderFactory.createEmptyBorder(16, 24, 16, 24));
        body.add(settingCheck("模糊输入总开关", FuzzyConfig.MASTER, true));
        fuzzyGroup(body, "汉语拼音模糊匹配", FuzzyConfig.PINYIN, group -> rules(group, FuzzyConfig.PINYIN));
        fuzzyGroup(body, "英语模糊匹配", FuzzyConfig.ENGLISH, group -> {
            fuzzyGroup(group, "拼写纠错", FuzzyConfig.SPELL, child -> rules(child, FuzzyConfig.SPELL));
            fuzzyGroup(group, "近似发音匹配", FuzzyConfig.SOUND, child -> rules(child, FuzzyConfig.SOUND));
            group.add(settingCheck("英美拼写兼容", FuzzyConfig.EQUIVALENTS, true));
            group.add(settingCheck("模糊前缀匹配", FuzzyConfig.PREFIX, true));
            var strength = new JComboBox<>(new String[]{t("保守"), t("均衡"), t("宽松")});
            strength.setSelectedIndex(FuzzyPreferences.strength(engine.settings).ordinal());
            strength.addActionListener(event -> engine.settings.put(FuzzyPreferences.STRENGTH,
                    FuzzyConfig.Strength.values()[strength.getSelectedIndex()].name()));
            var row = new JPanel(new FlowLayout(FlowLayout.LEADING, 8, 2));
            row.setAlignmentX(0);
            var label = new JLabel(t("模糊匹配强度"));
            label.setLabelFor(strength);
            row.add(label);
            row.add(strength);
            group.add(row);
        });
        fuzzyGroup(body, "韩语罗马音模糊匹配", FuzzyConfig.KOREAN, group -> rules(group, FuzzyConfig.KOREAN));
        fuzzyGroup(body, "日语模糊音", FuzzyConfig.JAPANESE, group -> rules(group, FuzzyConfig.JAPANESE));
        body.add(Box.createVerticalGlue());
        var pane = new JScrollPane(body);
        pane.setBorder(null);
        pane.getVerticalScrollBar().setUnitIncrement(18);
        var tab = new JPanel(new BorderLayout());
        tab.add(pane);
        return tab;
    }

    private static JPanel vertical() {
        var panel = new JPanel();
        panel.setAlignmentX(0);
        panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
        return panel;
    }

    private void fuzzyGroup(JPanel parent, String label, String key, Consumer<JPanel> fill) {
        var section = vertical();
        section.setBorder(BorderFactory.createEmptyBorder(4, 0, 6, 0));
        var header = new JPanel(new BorderLayout(10, 0));
        header.setBorder(BorderFactory.createCompoundBorder(BorderFactory.createMatteBorder(0, 0, 1, 0,
                UIManager.getColor("Separator.foreground") == null ? java.awt.Color.LIGHT_GRAY :
                    UIManager.getColor("Separator.foreground")), BorderFactory.createEmptyBorder(3, 8, 3, 8)));
        header.setAlignmentX(0);
        var checkbox = settingCheck(label, key, true);
        header.add(checkbox, BorderLayout.WEST);
        var disclosure = new JButton(t("展开"));
        disclosure.getAccessibleContext().setAccessibleDescription(t(label));
        header.add(disclosure, BorderLayout.EAST);
        header.setMaximumSize(new Dimension(Integer.MAX_VALUE, header.getPreferredSize().height));
        var details = vertical();
        details.setBorder(BorderFactory.createEmptyBorder(6, 18, 4, 0));
        fill.accept(details);
        details.setVisible(false);
        disclosure.addActionListener(event -> {
            boolean visible = !details.isVisible();
            details.setVisible(visible);
            disclosure.setText(t(visible ? "收起" : "展开"));
            parent.revalidate();
            parent.repaint();
        });
        section.add(header);
        section.add(details);
        parent.add(section);
    }

    private void rules(JPanel panel, String group) {
        var actions = new JPanel(new FlowLayout(FlowLayout.LEADING, 6, 4));
        actions.setAlignmentX(0);
        var rules = new java.util.ArrayList<JCheckBox>();
        button(actions, "全部开启", () -> rules.forEach(box -> { if (!box.isSelected()) box.doClick(0); }));
        button(actions, "全部关闭", () -> rules.forEach(box -> { if (box.isSelected()) box.doClick(0); }));
        panel.add(actions);
        for (var rule : FuzzyConfig.Rule.values()) if (rule.group.equals(group)) {
            var box = settingCheck(rule.label, rule.key(), true);
            rules.add(box);
            panel.add(box);
        }
    }

    private JCheckBox settingCheck(String label, String key, boolean fallback) {
        var control = new JCheckBox(t(label), engine.settings.getBoolean(key, fallback));
        control.setAlignmentX(0);
        control.addActionListener(event -> engine.settings.putBoolean(key, control.isSelected()));
        return control;
    }

    private void toggle(JPanel panel, String label, String key, boolean fallback) {
        panel.add(settingCheck(label, key, fallback));
    }

    private JPanel dictionaries() {
        var panel = new JPanel(new BorderLayout(0, 18));
        panel.setBorder(BorderFactory.createEmptyBorder(24, 24, 24, 24));
        var body = new JPanel();
        body.setLayout(new BoxLayout(body, BoxLayout.Y_AXIS));
        var title = new JLabel(t("当前词库"));
        title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD, 19f));
        body.add(title);
        body.add(Box.createVerticalStrut(10));
        body.add(status);
        body.add(stage);
        body.add(dictionaryStorage);
        body.add(Box.createVerticalStrut(6));
        progress.setAlignmentX(0);
        body.add(progress);
        body.add(Box.createVerticalStrut(18));
        body.add(new JLabel(t("支持官方 JSON ZIP 或 SQLite .db 文件。建库期间仍可输入。")));
        var buttons = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEADING, 8, 0));
        importDictionary = button(buttons, "导入词典…", () -> {
            Path path = choose(false, new javax.swing.filechooser.FileNameExtensionFilter(
                    t("词典文件（ZIP / SQLite）"), "zip", "db", "sqlite", "sqlite3"));
            if (path != null) submitted(dictionary.importFile(new Uri(path), path.getFileName().toString()));
        });
        restoreDictionary = button(buttons, "恢复内置词库", () -> {
            if (dictionary.state().count() == 0 || JOptionPane.showConfirmDialog(frame,
                    t("恢复内置词库会替换当前主词库。自建词条会保留。"), t("恢复内置词库"),
                    JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
                submitted(dictionary.restoreBuiltin());
        });
        rebuildIndex = button(buttons, "重建索引", () -> submitted(dictionary.rebuild()));
        panel.add(body, BorderLayout.NORTH);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    private void refreshDictionary() {
        var state = dictionary.state();
        boolean working = dictionary.isBusy();
        status.setText(state.count() == 0 ? t("暂无可搜索的词条")
                : t("%s · %,d 条 · %s", t(state.name()), state.count(),
                        t(state.basicOnly() ? "基础检索和部分模糊匹配可用" : "索引就绪")));
        stage.setText(state.error().isEmpty() ? t(state.phase()) : t("词库处理失败：%s", t(state.error())));
        if (lastStorage != null) renderStorage(lastStorage);
        if (!storageReading) {
            storageReading = true;
            new SwingWorker<DictionaryStore.Storage, Void>() {
                @Override protected DictionaryStore.Storage doInBackground() { return dictionary.storage(); }
                @Override protected void done() {
                    storageReading = false;
                    try { lastStorage = get(); renderStorage(lastStorage); }
                    catch (Exception ignored) { }
                }
            }.execute();
        }
        progress.setVisible(working);
        progress.setIndeterminate(working && state.percent() < 0);
        progress.setStringPainted(state.percent() >= 0);
        progress.setValue(Math.max(0, state.percent()));
        importDictionary.setEnabled(!working);
        restoreDictionary.setEnabled(!working && dictionary.hasBuiltin());
        rebuildIndex.setEnabled(!working && (state.count() > 0 || !state.error().isEmpty()));
    }

    private void renderStorage(DictionaryStore.Storage storage) {
        String[] sizes = storage.formatted();
        dictionaryStorage.setVisible(!storage.empty());
        dictionaryStorage.setText(t("词典占用：原始词典 %s · 查询库 %s · WAL %s · 其他词典目录 %s",
                sizes[0], sizes[1], sizes[2], sizes[3]));
    }

    private void submitted(boolean accepted) {
        if (!accepted) message(t("词库正在处理，或当前安装包未附带内置词库。"));
        refreshDictionary();
    }

    private JPanel personal() {
        var panel = new JPanel(new BorderLayout());
        var search = new JPanel(new BorderLayout());
        search.add(filter);
        var searchButton = new JButton(t("搜索"));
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
            page.setText(t("第 %d 页", from / 100 + 1));
        });
    }

    private void edit(DictionaryStore.CustomEntry item) {
        var values = new JPanel(new GridLayout(0, 2));
        var prototype = new JTextField(item == null ? "" : item.prototype());
        var origin = new JTextField(item == null ? "" : item.origin());
        var definition = new JTextField(item == null ? "" : item.definition());
        var pos = new JTextField(item == null ? "" : item.partOfSpeech());
        for (var field : List.of("原型", prototype, "词源", origin, "释义（可选）", definition, "词性（可选）", pos))
            values.add(field instanceof String text ? new JLabel(t(text)) : (JTextField) field);
        if (JOptionPane.showConfirmDialog(frame, values, t("自建词条"), JOptionPane.OK_CANCEL_OPTION) == JOptionPane.OK_OPTION)
            save(item == null ? 0 : item.id(), prototype.getText(), origin.getText(), definition.getText(), pos.getText(), false);
    }

    private void save(long id, String prototype, String origin, String definition, String pos, boolean override) {
        work(() -> dictionary.saveCustom(id, prototype, origin, definition, pos, override), result -> {
            if (result.saved()) refresh();
            else if (!result.warning().isEmpty()) {
                if (JOptionPane.showConfirmDialog(frame, t(result.warning()), t("仍然保存？"),
                        JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
                    save(id, prototype, origin, definition, pos, true);
            } else message(t(result.error()));
        });
    }

    private void delete() {
        DictionaryStore.CustomEntry item = list.getSelectedValue();
        if (item != null && JOptionPane.showConfirmDialog(frame, item.prototype() + " · " + item.origin(),
                t("删除词条？"), JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION)
            work(() -> dictionary.deleteCustom(item.id()), result -> refresh());
    }

    private void importJson() {
        Path path = choose(false);
        if (path == null) return;
        work(() -> {
            try (var source = Files.newInputStream(path)) { return dictionary.importCustom(source, false); }
        }, result -> {
            StringBuilder summary = new StringBuilder(t("新增 %d，重复 %d", result.added(), result.duplicates()));
            for (var issue : result.issues().stream().limit(15).toList())
                summary.append("\n").append(t("第 %d 行：%s", issue.row(), t(issue.message())));
            message(summary.toString());
            refresh();
        });
    }

    private void exportJson() {
        Path path = choose(true);
        if (path == null) return;
        if (Files.exists(path) && JOptionPane.showConfirmDialog(frame, path.getFileName().toString(),
                t("替换已有文件？"), JOptionPane.YES_NO_OPTION) != JOptionPane.YES_OPTION) return;
        work(() -> {
            Path temporary = Files.createTempFile(path.toAbsolutePath().getParent(), "ime-export-", ".json");
            try {
                try (var output = Files.newOutputStream(temporary)) { dictionary.exportCustom(output); }
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return path;
            } finally { Files.deleteIfExists(temporary); }
        }, saved -> message(t("已导出 %s", saved.getFileName())));
    }

    private Path choose(boolean save) {
        return choose(save, new javax.swing.filechooser.FileNameExtensionFilter(t("JSON 词条文件"), "json"));
    }

    private Path choose(boolean save, javax.swing.filechooser.FileNameExtensionFilter filter) {
        var chooser = new JFileChooser();
        chooser.setFileFilter(filter);
        int result = save ? chooser.showSaveDialog(frame) : chooser.showOpenDialog(frame);
        return result == JFileChooser.APPROVE_OPTION ? chooser.getSelectedFile().toPath() : null;
    }

    private JButton button(JPanel panel, String label, Runnable action) {
        var button = new JButton(t(label));
        button.addActionListener(event -> action.run());
        panel.add(button);
        return button;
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
