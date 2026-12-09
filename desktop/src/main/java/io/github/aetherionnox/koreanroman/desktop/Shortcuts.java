package io.github.aetherionnox.koreanroman.desktop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

record Shortcuts(int action, int settings, int fontSize) {
    private static final int CTRL = 0x100, ALT = 0x200, SHIFT = 0x400;
    private static final Map<String, Integer> KEYS = new LinkedHashMap<>();
    static {
        KEYS.put("Space", 0x20);
        KEYS.put("Tab", 0x09);
        KEYS.put("CapsLock", 0x14);
        KEYS.put("Enter", 0x0d);
        KEYS.put("Comma", 0xbc);
        KEYS.put("Period", 0xbe);
        for (char key = 'A'; key <= 'Z'; key++) KEYS.put(String.valueOf(key), (int) key);
        for (char key = '0'; key <= '9'; key++) KEYS.put(String.valueOf(key), (int) key);
        for (int i = 1; i <= 12; i++) KEYS.put("F" + i, 0x6f + i);
    }
    static final int DEFAULT_FONT = 26, SPACE = 0x20;
    private static final int LEGACY_FORMS = CTRL | SHIFT | SPACE, LEGACY_CANDIDATE = CTRL | ALT | SPACE;
    static final Shortcuts DEFAULT = new Shortcuts(SPACE, CTRL | ALT | 0xbc, DEFAULT_FONT);

    Shortcuts {
        if (fontSize < 12 || fontSize > 56) throw new IllegalArgumentException("候选字号须为 12 到 56。");
        if (action == settings)
            throw new IllegalArgumentException("两个快捷键必须不同。");
        validate(action, true);
        validate(settings, false);
    }

    static int parse(String value) {
        int flags = 0, key = 0;
        for (String part : value.trim().split("\\+", -1)) {
            String name = part.trim();
            int flag = switch (name.toLowerCase(Locale.ROOT)) {
                case "ctrl", "control" -> CTRL;
                case "alt" -> ALT;
                case "shift" -> SHIFT;
                default -> 0;
            };
            if (flag != 0) {
                if ((flags & flag) != 0 || key != 0) throw new IllegalArgumentException("请将修饰键写在主键之前。");
                flags |= flag;
            } else {
                if (key != 0) throw new IllegalArgumentException("每个组合只能有一个主键。");
                if (name.equals(",")) name = "Comma";
                if (name.equals(".")) name = "Period";
                for (var item : KEYS.entrySet())
                    if (item.getKey().equalsIgnoreCase(name)) { key = item.getValue(); break; }
                if (key == 0) throw new IllegalArgumentException("无法识别按键：" + name);
            }
        }
        int result = flags | key;
        validate(result, true);
        return result;
    }

    private static void validate(int chord, boolean allowSpace) {
        int key = chord & 0xff, flags = chord & ~0xff;
        if (!KEYS.containsValue(key) || (flags & ~(CTRL | ALT | SHIFT)) != 0)
            throw new IllegalArgumentException("请选择有效的主键。");
        boolean function = key >= 0x70 && key <= 0x7b;
        if (!function && flags == 0 && !(allowSpace && chord == SPACE))
            throw new IllegalArgumentException("请添加 Ctrl、Alt 或 Shift，以保留主键的日常功能。");
        if (flags == SHIFT && ((key >= '0' && key <= '9') || (key >= 'A' && key <= 'Z')))
            throw new IllegalArgumentException("字母或数字快捷键须包含 Ctrl 或 Alt。");
        if (chord == (ALT | 0x09) || chord == (ALT | SHIFT | 0x09))
            throw new IllegalArgumentException("Alt + Tab 已用于 Windows 窗口切换。");
    }

    static String label(int chord) {
        var label = new StringBuilder();
        if ((chord & CTRL) != 0) label.append("Ctrl + ");
        if ((chord & ALT) != 0) label.append("Alt + ");
        if ((chord & SHIFT) != 0) label.append("Shift + ");
        int key = chord & 0xff;
        for (var item : KEYS.entrySet())
            if (item.getValue() == key) return label.append(item.getKey()).toString();
        throw new IllegalArgumentException("Unknown key");
    }

    static Shortcuts load(Path root) {
        try {
            String[] values = Files.readString(root.resolve("shortcuts.txt")).trim().split("\\s+");
            if (values.length == 4 && values[0].equals("v2"))
                return new Shortcuts(Integer.parseInt(values[1]), Integer.parseInt(values[2]), Integer.parseInt(values[3]));
            if (values.length == 3 || values.length == 4) {
                int forms = Integer.parseInt(values[0]), candidate = Integer.parseInt(values[1]);
                int settings = Integer.parseInt(values[2]);
                validate(forms, false);
                validate(candidate, false);
                if (forms == candidate || candidate == settings || forms == settings) return DEFAULT;
                int action = forms != LEGACY_FORMS ? forms : candidate != LEGACY_CANDIDATE ? candidate : SPACE;
                return new Shortcuts(action, settings, values.length == 4 ? Integer.parseInt(values[3]) : DEFAULT_FONT);
            }
        } catch (IOException | IllegalArgumentException unavailable) {
            // Use defaults if there is no usable configuration.
        }
        return DEFAULT;
    }

    static void saveFontSize(Path root, int size) throws IOException {
        var current = load(root);
        new Shortcuts(current.action(), current.settings(), size).save(root);
    }

    void save(Path root) throws IOException {
        Path temporary = Files.createTempFile(root, "shortcuts-", ".txt");
        try {
            Files.writeString(temporary, "v2 " + action + " " + settings + " " + fontSize + "\n");
            Files.move(temporary, root.resolve("shortcuts.txt"),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
