package io.github.aetherionnox.koreanroman.desktop;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.stream.Collectors;

/** Shared on-disk settings for the Java broker and the native TSF front end. */
record SeparationKeys(String characters) {
    static final String FILE = "separation-keys.txt";
    static final String INVALID = "分词符号仅接受标点和符号，最多 32 个；空白表示关闭。";
    static final SeparationKeys DEFAULT = new SeparationKeys("'");

    static SeparationKeys parse(String input) {
        var ordered = new StringBuilder();
        for (int code : input.codePoints().toArray()) {
            if (Character.isWhitespace(code) || Character.isSpaceChar(code)) continue;
            if (code > 0xffff || !isSymbol(code)) throw new IllegalArgumentException(INVALID);
            if (ordered.indexOf(Character.toString(code)) >= 0) continue;
            if (ordered.length() == 32) throw new IllegalArgumentException(INVALID);
            ordered.append((char) code);
        }
        return new SeparationKeys(ordered.toString());
    }

    private static boolean isSymbol(int code) {
        return switch (Character.getType(code)) {
            case Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION,
                    Character.START_PUNCTUATION, Character.END_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION,
                    Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION, Character.MATH_SYMBOL,
                    Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL -> true;
            default -> false;
        };
    }

    static SeparationKeys load(Path root) {
        Path file = root.resolve(FILE);
        try {
            if (Files.size(file) > 256) return DEFAULT;
            String[] parts = Files.readString(file).strip().split("\\s+");
            if (!parts[0].equals("v1") || parts.length > 33) return DEFAULT;
            var characters = new StringBuilder();
            for (int i = 1; i < parts.length; i++) {
                if (!parts[i].matches("[0-9a-fA-F]{4}")) return DEFAULT;
                characters.append((char) Integer.parseInt(parts[i], 16));
            }
            var result = parse(characters.toString());
            return result.characters.contentEquals(characters) ? result : DEFAULT;
        } catch (IOException | IllegalArgumentException invalid) {
            return DEFAULT;
        }
    }

    String normalize(String input) {
        if (characters.isEmpty() || equals(DEFAULT)) return input;
        var canonical = new StringBuilder(input);
        for (int i = 0; i < input.length(); i++)
            if (characters.indexOf(input.charAt(i)) >= 0) canonical.setCharAt(i, '\'');
        return canonical.toString();
    }

    void save(Path root) throws IOException {
        String encoded = characters.chars().mapToObj(c -> String.format(Locale.ROOT, " %04x", c))
                .collect(Collectors.joining());
        Path temporary = Files.createTempFile(root, "separation-", ".txt");
        try {
            Files.writeString(temporary, "v1" + encoded + "\n");
            Files.move(temporary, root.resolve(FILE), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
