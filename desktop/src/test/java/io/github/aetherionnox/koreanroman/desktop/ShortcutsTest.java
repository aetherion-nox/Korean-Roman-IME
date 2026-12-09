package io.github.aetherionnox.koreanroman.desktop;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public class ShortcutsTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    @Test public void customChordsRoundTripInTheNativeFormat() throws Exception {
        var root = storage.newFolder().toPath();
        assertEquals(Shortcuts.DEFAULT, Shortcuts.load(root));
        assertEquals(0x520, Shortcuts.parse("Control + Shift + Space"));
        assertEquals(0x3bc, Shortcuts.parse("Ctrl + Alt + ,"));
        var keys = new Shortcuts(Shortcuts.parse("Ctrl + Tab"), Shortcuts.parse("Shift + F10"), 54);
        keys.save(root);
        assertEquals("v2 265 1145 54\n", java.nio.file.Files.readString(root.resolve("shortcuts.txt")));
        assertEquals(keys, Shortcuts.load(root));
        assertEquals("Ctrl + Tab", Shortcuts.label(keys.action()));
    }

    @Test public void resettingFontPersistsLegacySizeWithoutChangingCustomChords() throws Exception {
        var root = storage.newFolder().toPath();
        var keys = new Shortcuts(Shortcuts.parse("Ctrl + Tab"), Shortcuts.parse("Shift + F10"), 54);
        keys.save(root);
        Shortcuts.saveFontSize(root, 29);
        assertEquals(new Shortcuts(keys.action(), keys.settings(), 29), Shortcuts.load(root));
        Shortcuts.saveFontSize(root, Shortcuts.DEFAULT_FONT);
        assertEquals(new Shortcuts(keys.action(), keys.settings(), 26), Shortcuts.load(root));
        assertEquals("v2 265 1145 26\n", java.nio.file.Files.readString(root.resolve("shortcuts.txt")));
    }

    @Test public void migratesLegacyShortcutsWithoutRewritingTheFile() throws Exception {
        var root = storage.newFolder().toPath();
        var file = root.resolve("shortcuts.txt");
        java.nio.file.Files.writeString(file, "1312 800 956 42");
        assertEquals(Shortcuts.SPACE, Shortcuts.load(root).action());
        assertEquals(42, Shortcuts.load(root).fontSize());
        assertEquals("1312 800 956 42", java.nio.file.Files.readString(file));
        java.nio.file.Files.writeString(file, "1312 532 956 42");
        assertEquals(532, Shortcuts.load(root).action());
        java.nio.file.Files.writeString(file, "265 532 956 42");
        assertEquals(new Shortcuts(265, 956, 42), Shortcuts.load(root));
        assertEquals(Shortcuts.SPACE, Shortcuts.parse("Space"));
    }

    @Test public void rejectsDuplicatesAndKeysThatWouldInterfereWithTyping() {
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("Alt + Tab"));
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("CapsLock"));
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("Shift + A"));
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("Ctrl +"));
        assertThrows(IllegalArgumentException.class,
                () -> new Shortcuts(0x109, 0x109, 26));
    }
}
