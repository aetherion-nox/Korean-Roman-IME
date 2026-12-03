package io.github.aetherionnox.koreanroman.desktop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;

/** Native TSF and the desktop settings broker share this small per-user file. */
record CandidatePagingKeys(int previous, int next) {
    static final String FILE = "candidate-page-keys.txt";
    static final String INVALID = "请输入两个不同的标点，或使用 PageUp、PageDown。";
    static final int PAGE_UP = 0x10000, PAGE_DOWN = 0x10001;
    static final CandidatePagingKeys DEFAULT = new CandidatePagingKeys('-', '+');

    CandidatePagingKeys {
        if (previous == next || !valid(previous) || !valid(next)) throw new IllegalArgumentException(INVALID);
    }

    static CandidatePagingKeys parse(String previous, String next) {
        return new CandidatePagingKeys(parseKey(previous), parseKey(next));
    }

    private static int parseKey(String label) {
        String value = label.strip();
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "pageup", "page up" -> PAGE_UP;
            case "pagedown", "page down" -> PAGE_DOWN;
            default -> {
                if (value.length() != 1 || !valid(value.charAt(0))) throw new IllegalArgumentException(INVALID);
                yield value.charAt(0);
            }
        };
    }

    private static boolean valid(int code) {
        if (code == PAGE_UP || code == PAGE_DOWN) return true;
        if (code < 0x21 || code > 0xffff) return false;
        try {
            return SeparationKeys.parse(Character.toString(code)).characters().length() == 1;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    static String label(int code) {
        return code == PAGE_UP ? "PageUp" : code == PAGE_DOWN ? "PageDown" : Character.toString(code);
    }

    static CandidatePagingKeys load(Path root) {
        Path file = root.resolve(FILE);
        try {
            if (Files.size(file) > 32) return DEFAULT;
            String[] parts = Files.readString(file).strip().split("\\s+");
            if (parts.length == 3 && parts[0].equals("v1"))
                return new CandidatePagingKeys(Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (IOException | IllegalArgumentException invalid) {
            // Existing installations don't have this file.
        }
        return DEFAULT;
    }

    void save(Path root) throws IOException {
        Path temporary = Files.createTempFile(root, "candidate-page-", ".txt");
        try {
            Files.writeString(temporary, "v1 " + previous + " " + next + "\n");
            Files.move(temporary, root.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
