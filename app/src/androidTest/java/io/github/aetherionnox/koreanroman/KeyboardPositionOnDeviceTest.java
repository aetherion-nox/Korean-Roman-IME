package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Point;
import android.widget.EditText;
import android.widget.SeekBar;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.Configurator;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class KeyboardPositionOnDeviceTest {
    @Test public void sliderMovesTheOpenKeyboardAndPersists() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        Prefs prefs = new Prefs(context);
        context.getSharedPreferences("keyboard_settings", Context.MODE_PRIVATE)
                .edit().remove(Prefs.KEYBOARD_OFFSET).remove("keyboard_offset_dp").commit();
        assertEquals(160, prefs.keyboardOffsetPx());
        SettingsActivity activity = (SettingsActivity) instrumentation.startActivitySync(
                new Intent(context, SettingsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        SeekBar slider = activity.findViewById(SettingsActivity.KEYBOARD_POSITION_ID);
        UiDevice device = testDevice(instrumentation);
        instrumentation.runOnMainSync(() -> assertEquals(160, slider.getProgress()));
        UiObject2 editor = device.wait(Until.findObject(By.clazz(EditText.class.getName())), 20000);
        assertNotNull(editor);
        editor.click();
        UiObject2 schemeKey = device.wait(Until.findObject(By.desc("切换罗马字方案")), 20000);
        assertNotNull(schemeKey);
        int defaultY = schemeKey.getVisibleCenter().y;
        instrumentation.runOnMainSync(() -> prefs.setKeyboardOffsetPx(0));
        Fixtures.await("original keyboard position", 5000, () -> keyY(device) == defaultY + 160);
        assertEquals(0, new Prefs(context).keyboardOffsetPx());
        instrumentation.runOnMainSync(() -> prefs.setKeyboardOffsetPx(160));
        Fixtures.await("default keyboard position", 5000, () -> keyY(device) == defaultY);

        Point grip = findKey(device, "上下拖动键盘").getVisibleCenter();
        device.swipe(grip.x, grip.y, grip.x, grip.y - 24, 20);
        Fixtures.await("dragged keyboard position", 5000, () -> keyY(device) == defaultY - 24);
        assertEquals(184, new Prefs(context).keyboardOffsetPx());
        instrumentation.runOnMainSync(() -> assertEquals(184, slider.getProgress()));

        grip = findKey(device, "上下拖动键盘").getVisibleCenter();
        device.swipe(grip.x, grip.y, grip.x, grip.y - 100, 20);
        Fixtures.await("maximum keyboard position", 5000, () -> keyY(device) == defaultY - 80);
        assertEquals(240, new Prefs(context).keyboardOffsetPx());
        findKeyByText(device, "恢复默认").click();
        Fixtures.await("restored default keyboard position", 5000, () -> keyY(device) == defaultY);
        assertEquals(160, new Prefs(context).keyboardOffsetPx());
    }

    @Test public void symbolsCommitWhileKoreanTextIsComposing() {
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        Prefs prefs = new Prefs(context);
        prefs.set("scheme", Romanizer.Scheme.RR2000);
        prefs.set("jamo", false);
        prefs.set("strict", true);
        try {
            SettingsActivity activity = (SettingsActivity) instrumentation.startActivitySync(
                    new Intent(context, SettingsActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
            EditText editor = activity.findViewById(SettingsActivity.TEST_EDITOR_ID);
            UiDevice device = testDevice(instrumentation);
            UiObject2 field = device.wait(Until.findObject(By.clazz(EditText.class.getName())), 20000);
            assertNotNull(field);
            field.click();
            for (char letter : "hanguk".toCharArray()) findKey(device, Character.toString(letter)).click();
            findKey(device, "q").longClick();
            findKey(device, "切换数字和标点").click();
            findKey(device, "?").longClick();
            findKey(device, "更多符号").click();
            findKey(device, "《").click();
            findKey(device, "返回字母键盘").click();
            instrumentation.runOnMainSync(() -> assertEquals("한국1？《", editor.getText().toString()));
        } finally {
            prefs.set("strict", false);
        }
    }

    private static UiDevice testDevice(Instrumentation instrumentation) {
        Configurator.getInstance().setWaitForIdleTimeout(300);
        return UiDevice.getInstance(instrumentation);
    }

    private static UiObject2 findKeyByText(UiDevice device, String label) {
        UiObject2 key = device.wait(Until.findObject(By.text(label)), 10000);
        assertNotNull(label, key);
        return key;
    }

    private static UiObject2 findKey(UiDevice device, String name) {
        UiObject2 key = device.wait(Until.findObject(By.desc(name)), 20000);
        assertNotNull(name, key);
        return key;
    }

    private static int keyY(UiDevice device) {
        UiObject2 key = device.findObject(By.desc("切换罗马字方案"));
        return key == null ? -1 : key.getVisibleCenter().y;
    }
}
