package io.github.aetherionnox.koreanroman.desktop;

import java.awt.Component;
import java.awt.Container;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.swing.JButton;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.SwingUtilities;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import static org.junit.Assert.*;

public class InputSettingsPanelTest {
    @Rule public TemporaryFolder storage = new TemporaryFolder();

    private static List<Component> children(Container panel) {
        var items = new ArrayList<Component>();
        for (var child : panel.getComponents()) {
            items.add(child);
            if (child instanceof Container container) items.addAll(children(container));
        }
        return items;
    }

    @Test public void oneSharedShortcutSavesAutomaticallyAndBottomResetPreservesFont() throws Exception {
        Path home = storage.newFolder().toPath();
        new Shortcuts(Shortcuts.SPACE, Shortcuts.DEFAULT.settings(), 34).save(home);
        var settings = new Settings(new Engine(home, Path.of("app/src/main/assets")));
        var ui = Settings.class.getDeclaredField("language");
        ui.setAccessible(true);
        ui.set(settings, UiText.ENGLISH);
        var method = Settings.class.getDeclaredMethod("input");
        method.setAccessible(true);
        var panels = new JPanel[1];
        SwingUtilities.invokeAndWait(() -> {
            try { panels[0] = (JPanel) method.invoke(settings); }
            catch (ReflectiveOperationException error) { throw new AssertionError(error); }
        });
        var items = children(panels[0]);
        var fields = items.stream().filter(c -> "annotation-action-shortcut".equals(c.getName())).toList();
        assertEquals(1, fields.size());
        assertEquals(1, items.stream().filter(c -> "open-settings-shortcut".equals(c.getName())).count());
        var resets = items.stream().filter(c -> "reset-input-shortcuts".equals(c.getName())).toList();
        assertEquals(1, resets.size());
        assertFalse(items.stream().anyMatch(c -> c instanceof JButton b && b.getText().startsWith("Save")));
        var field = (JTextField) fields.get(0);
        SwingUtilities.invokeAndWait(() -> {
            var grid = field.getParent();
            grid.setSize(750, 420);
            grid.doLayout();
            var labels = java.util.Arrays.stream(grid.getComponents())
                    .filter(c -> c instanceof javax.swing.JLabel l && l.getLabelFor() instanceof JTextField)
                    .map(c -> (javax.swing.JLabel)c).toList();
            assertEquals(5, labels.size());
            for (var label : labels) {
                var input = label.getLabelFor();
                assertEquals(label.getText(), label.getY(), input.getY());
                assertTrue(label.getText(), label.getX() < input.getX());
            }
        });
        SwingUtilities.invokeAndWait(() -> field.setText("Ctrl + Tab"));
        long until = System.nanoTime() + 3_000_000_000L;
        while (Shortcuts.load(home).action() != 265 && System.nanoTime() < until) Thread.sleep(30);
        assertEquals(265, Shortcuts.load(home).action());
        SwingUtilities.invokeAndWait(() -> { field.setText("unrecognized"); field.postActionEvent(); });
        assertEquals(265, Shortcuts.load(home).action());
        SwingUtilities.invokeAndWait(() -> ((JButton) resets.get(0)).doClick());
        assertEquals(new Shortcuts(Shortcuts.SPACE, Shortcuts.DEFAULT.settings(), 34), Shortcuts.load(home));
    }
}
