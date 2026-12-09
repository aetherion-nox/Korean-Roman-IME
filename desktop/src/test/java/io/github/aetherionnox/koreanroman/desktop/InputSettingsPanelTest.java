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

    @Test public void appearanceSavesAfterDragAndResetIsTheOnlyButton() throws Exception {
        Path home = storage.newFolder().toPath();
        var custom = new Shortcuts(Shortcuts.parse("Ctrl + Tab"), Shortcuts.parse("Shift + F10"), 54);
        custom.save(home);
        var settings = new Settings(new Engine(home, Path.of("app/src/main/assets")));
        var ui = Settings.class.getDeclaredField("language");
        ui.setAccessible(true);
        ui.set(settings, UiText.ENGLISH);
        var appearance = Settings.class.getDeclaredMethod("appearance");
        appearance.setAccessible(true);
        SwingUtilities.invokeAndWait(() -> {
            try {
                var items = children((JPanel) appearance.invoke(settings));
                var slider = items.stream().filter(javax.swing.JSlider.class::isInstance)
                        .map(javax.swing.JSlider.class::cast).findFirst().orElseThrow();
                var preview = items.stream().filter(c -> c instanceof javax.swing.JLabel label
                        && label.getText().startsWith("\ud55c\uae00"))
                        .map(javax.swing.JLabel.class::cast).findFirst().orElseThrow();
                var reset = items.stream().filter(c -> "reset-candidate-font-size".equals(c.getName()))
                        .map(JButton.class::cast).findFirst().orElseThrow();
                assertEquals("Reset", reset.getText());
                assertEquals(1L, items.stream().filter(JButton.class::isInstance).count());
                assertEquals(54, slider.getValue());
                assertEquals(54f, preview.getFont().getSize2D(), 0.0f);
                slider.setValueIsAdjusting(true);
                slider.setValue(37);
                assertEquals(custom, Shortcuts.load(home));
                assertEquals(37f, preview.getFont().getSize2D(), 0.0f);
                slider.setValueIsAdjusting(false);
                assertEquals(new Shortcuts(custom.action(), custom.settings(), 37), Shortcuts.load(home));
                slider.setValue(38); // Keyboard adjustment commits without a drag.
                assertEquals(new Shortcuts(custom.action(), custom.settings(), 38), Shortcuts.load(home));
                reset.doClick();
                assertEquals(26, slider.getValue());
                assertEquals(26f, preview.getFont().getSize2D(), 0.0f);
                assertEquals(new Shortcuts(custom.action(), custom.settings(), 26), Shortcuts.load(home));
            } catch (ReflectiveOperationException error) {
                throw new AssertionError(error);
            }
        });
    }
}
