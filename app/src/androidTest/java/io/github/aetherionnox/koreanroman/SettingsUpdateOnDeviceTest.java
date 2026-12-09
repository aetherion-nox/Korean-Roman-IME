package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Intent;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.Until;
import java.io.File;
import java.util.regex.Pattern;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class SettingsUpdateOnDeviceTest {
    @Test public void installedAppChecksSeparateAndroidChannels() {
        Instrumentation instr = InstrumentationRegistry.getInstrumentation();
        UiDevice device = UiDevice.getInstance(instr);
        var context = instr.getTargetContext();
        var prefs = new Prefs(context);
        var previous = prefs.uiLanguage();
        prefs.set(UiLanguage.KEY, UiLanguage.SIMPLIFIED);
        var activity = instr.startActivitySync(new Intent(context, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        try {
            var check = device.wait(Until.findObject(By.text("检查更新")), 10_000);
            assertNotNull("manual update button", check);
            check.click();
            var results = device.wait(Until.findObject(By.text(Pattern.compile(
                    "(?s)当前版本：.*正式版: v[0-9].*预发布版: v[0-9].*"))), 30_000);
            device.takeScreenshot(new File(context.getFilesDir(), "update-dialog-qa.png"));
            assertNotNull("live GitHub stable and prerelease results", results);
            assertTrue(results.getText().contains("当前版本：" + context.getString(R.string.app_version)));
            assertNotNull("explicit link to stable release", device.findObject(By.text("正式版页面")));
            assertNotNull("explicit link to prerelease", device.findObject(By.text("预发布版页面")));
        } finally {
            instr.runOnMainSync(activity::finish);
            prefs.set(UiLanguage.KEY, previous);
        }
    }
}
