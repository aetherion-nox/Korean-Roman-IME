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
        var keys = new Shortcuts(Shortcuts.parse("Ctrl + Tab"), Shortcuts.parse("Alt + CapsLock"),
                Shortcuts.parse("Shift + F10"), 28);
        keys.save(root);
        assertEquals("265 532 1145 28\n", java.nio.file.Files.readString(root.resolve("shortcuts.txt")));
        assertEquals(keys, Shortcuts.load(root));
        assertEquals("Alt + CapsLock", Shortcuts.label(keys.candidate()));
    }

    @Test public void rejectsDuplicatesAndKeysThatWouldInterfereWithTyping() {
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("Alt + Tab"));
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("CapsLock"));
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("Shift + A"));
        assertThrows(IllegalArgumentException.class, () -> Shortcuts.parse("Ctrl +"));
        assertThrows(IllegalArgumentException.class,
                () -> new Shortcuts(0x109, 0x109, Shortcuts.DEFAULT.settings()));
    }
}
