package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Intent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class SettingsOnDeviceTest {
    @Test public void englishRomanizationFitsNarrowSettingsRow() {
        Instrumentation instr = InstrumentationRegistry.getInstrumentation();
        Prefs prefs = new Prefs(instr.getTargetContext());
        UiLanguage previous = prefs.uiLanguage();
        prefs.set(UiLanguage.KEY, UiLanguage.ENGLISH);
        SettingsActivity screen = (SettingsActivity) instr.startActivitySync(
                new Intent(instr.getTargetContext(), SettingsActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        try {
            instr.runOnMainSync(() -> {
                var matches = new java.util.ArrayList<View>();
                screen.getWindow().getDecorView().findViewsWithText(matches, "Romanization",
                        View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
                Spinner spinner = matches.stream().filter(Spinner.class::isInstance).map(Spinner.class::cast)
                        .filter(view -> "Romanization".contentEquals(view.getContentDescription()))
                        .findFirst().orElseThrow(AssertionError::new);
                var row = (LinearLayout) spinner.getParent();
                int width = Math.round(264 * screen.getResources().getDisplayMetrics().density);
                row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                row.layout(0, 0, width, row.getMeasuredHeight());
                assertFullyVisible((TextView) row.getChildAt(0));
                assertFullyVisible((TextView) spinner.getSelectedView());
            });
        } finally {
            instr.runOnMainSync(screen::finish);
            prefs.set(UiLanguage.KEY, previous);
        }
    }

    private static void assertFullyVisible(TextView text) {
        var layout = text.getLayout();
        assertNotNull(layout);
        int last = layout.getLineCount() - 1;
        assertEquals(text.length(), layout.getLineEnd(last));
        assertTrue(text.getCompoundPaddingTop() + layout.getHeight() + text.getCompoundPaddingBottom()
                <= text.getHeight());
        for (int line = 0; line <= last; line++) assertEquals(0, layout.getEllipsisCount(line));
    }

    @Test public void importsFromAndroidDocumentPicker() {
        String filename = InstrumentationRegistry.getArguments().getString("pickerFile");
        Assume.assumeTrue(filename != null);
        Instrumentation instr = InstrumentationRegistry.getInstrumentation();
        UiDevice device = UiDevice.getInstance(instr);
        DictionaryStore store = DictionaryStore.get(instr.getTargetContext());
        instr.startActivitySync(new Intent(instr.getTargetContext(), SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        UiObject2 list = device.wait(Until.findObject(By.clazz("android.widget.ScrollView")), 10_000);
        assertNotNull(list);
        for (int i = 0; i < 9 && !device.hasObject(By.text("导入或替换词典")); i++)
            list.scroll(Direction.DOWN, 0.80f);
        UiObject2 button = device.wait(Until.findObject(By.text("导入或替换词典")), 10_000);
        assertNotNull(button);
        long version = store.state().revision();
        button.click();

        UiObject2 file = device.wait(Until.findObject(By.text(filename)), 5_000);
        if (file == null) {
            UiObject2 roots = device.wait(Until.findObject(By.desc("Show roots")), 5_000);
            assertNotNull("system file picker navigation", roots);
            roots.click();
            UiObject2 downloads = device.wait(Until.findObject(By.text("Downloads")), 10_000);
            assertNotNull("system Downloads location", downloads);
            downloads.click();
            file = device.wait(Until.findObject(By.text(filename)), 10_000);
        }
        assertNotNull("synthetic ZIP in picker", file);
        file.click();
        Fixtures.await("index installed from SAF URI", 45_000,
                () -> store.state().revision() > version && store.state().count() == 24);
        assertEquals(filename, store.state().name());
        assertTrue(store.state().error().isEmpty());
    }
}
