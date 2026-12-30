package io.github.aetherionnox.koreanroman;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.provider.Settings;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.uiautomator.By;
import androidx.test.uiautomator.BySelector;
import androidx.test.uiautomator.Direction;
import androidx.test.uiautomator.StaleObjectException;
import androidx.test.uiautomator.UiDevice;
import androidx.test.uiautomator.UiObject2;
import androidx.test.uiautomator.Until;

import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

@RunWith(AndroidJUnit4.class)
public final class KeyboardOnDeviceTest {
    private final Instrumentation instr = InstrumentationRegistry.getInstrumentation();
    private final UiDevice device = UiDevice.getInstance(instr);
    private final Context context = instr.getTargetContext();
    private final DictionaryStore store = DictionaryStore.getForAndroidIme(context);
    private EditText editor;

    @Test public void androidFactoryPrecomputesShortRomanKeys() throws Exception {
        Fixtures.await("dictionary initialization finished", 15_000,
                () -> !store.isBusy() && store.state().phase().isEmpty());
        java.io.File fixture = new java.io.File(context.getCacheDir(), "short-roman-preview.zip");
        try (var zip = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(fixture))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("dictionary.json"));
            String json = """
                    {"LexicalResource":{"Lexicon":{"LexicalEntry":[
                      {"val":"1","Lemma":{"feat":{"att":"writtenForm","val":"한"}},
                       "feat":[{"att":"origin","val":"韓"}]}
                    ]}}}
                    """;
            zip.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        long revision = Fixtures.install(store, fixture, 1).revision();
        assertTrue(store.previewRomanExact("han", revision).stream()
                .anyMatch(hit -> hit.candidate().word().equals("한") && hit.exact()));
        assertTrue(store.previewRomanExact("han", revision - 1).isEmpty());
        assertTrue(store.previewRomanExact("hanguk", revision).isEmpty());
    }

    @Test public void actualImeOffersAnImmediateChoiceInExpandedPanel() throws Exception {
        String service = context.getPackageName() + "/.ime.RomanImeService";
        assertEquals(service, Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));
        Fixtures.await("dictionary initialization finished", 15_000,
                () -> !store.isBusy() && store.state().phase().isEmpty());
        Fixtures.install(store, Fixtures.asset("dictionary-test.zip"), 24);
        Prefs prefs = new Prefs(context);
        prefs.set("scheme", Romanizer.Scheme.RR2000);
        prefs.set("strict", false);
        prefs.set("roman", true);
        prefs.set("jamo", false);
        prefs.set("pinyin", true);
        prefs.set("origins", true);
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        SettingsActivity activity = (SettingsActivity) instr.startActivitySync(new Intent(context, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        editor = activity.findViewById(SettingsActivity.TEST_EDITOR_ID);
        instr.runOnMainSync(() -> {
            editor.requestFocus();
            imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
        });
        androidx.test.uiautomator.Configurator.getInstance().setWaitForIdleTimeout(300);
        require(By.desc("回车"));
        long pressedAt = android.os.SystemClock.uptimeMillis();
        tap(By.clazz(android.widget.TextView.class).desc("a"));
        tap(By.desc("展开候选"));
        int headerBottom = require(By.text("候选")).getVisibleBounds().bottom;
        // The CI-only build delays lookup; real visible tiles must still be selectable.
        assertFalse(device.hasObject(By.text("正在查找候选…")));
        UiObject2 available = device.findObjects(By.descStartsWith("아 · ")).stream()
                .filter(view -> view.getVisibleBounds().top >= headerBottom).findFirst().orElse(null);
        assertNotNull("The expanded grid must offer the initial choice immediately", available);
        assertTrue("Provisional choice appears before the CI-only 8s lookup",
                android.os.SystemClock.uptimeMillis() - pressedAt < 7500);
        available.click();
        expect("아");
    }

    @Test public void actualImeCanSelectFromTheCompletedExpandedPanel() throws Exception {
        String service = context.getPackageName() + "/.ime.RomanImeService";
        assertEquals(service, Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));
        Fixtures.await("dictionary initialization finished", 15_000,
                () -> !store.isBusy() && store.state().phase().isEmpty());
        Fixtures.install(store, Fixtures.asset("dictionary-test.zip"), 24);
        Prefs prefs = new Prefs(context);
        prefs.set("scheme", Romanizer.Scheme.RR2000);
        prefs.set("strict", false);
        prefs.set("roman", true);
        prefs.set("jamo", false);
        prefs.set("pinyin", true);
        prefs.set("origins", true);
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        SettingsActivity activity = (SettingsActivity) instr.startActivitySync(new Intent(context, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        editor = activity.findViewById(SettingsActivity.TEST_EDITOR_ID);
        instr.runOnMainSync(() -> {
            editor.requestFocus();
            imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
        });
        androidx.test.uiautomator.Configurator.getInstance().setWaitForIdleTimeout(300);
        require(By.desc("回车"));
        keys("jingji");
        selectExpandedEconomyCandidate();
        expect("경제");
        require(By.desc("回车"));
        assertFalse(device.hasObject(By.desc("收起候选")));

        // A cancelled touch may warm a result but must never edit the field.
        clear();
        keys("ga");
        expect("가");
        android.graphics.Point pt = require(By.clazz(android.widget.TextView.class).desc("a")).getVisibleCenter();
        long down = android.os.SystemClock.uptimeMillis();
        for (int action : new int[]{android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_CANCEL}) {
            android.view.MotionEvent event = android.view.MotionEvent.obtain(down,
                    android.os.SystemClock.uptimeMillis(), action, pt.x, pt.y, 0);
            event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue(instr.getUiAutomation().injectInputEvent(event, true)); }
            finally { event.recycle(); }
            android.os.SystemClock.sleep(100);
            instr.runOnMainSync(() -> assertEquals("가", editor.getText().toString()));
        }
        tap(By.desc("退格"));
        tap(By.desc("退格"));
        expect("");
        require(By.clazz(android.widget.TextView.class).desc("q")).longClick();
        expect("1");
        // Touch the on-screen key, not the engine or a hardware key event.
        clear();
        for (int i = 0; i < 18; i++) {
            tap(By.clazz(android.widget.TextView.class).desc("a"));
            expect("아");
            require(By.descStartsWith("아 · "));
            tap(By.desc("退格"));
            expect("");
        }
    }

    @Test public void actualInputMethodAndCandidateMenusInAirplaneMode() throws Exception {
        String service = context.getPackageName() + "/.ime.RomanImeService";
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        assertTrue(imm.getEnabledInputMethodList().stream().anyMatch(info -> service.equals(info.getId())));
        assertEquals(service, Settings.Secure.getString(context.getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD));
        assertEquals(1, Settings.Global.getInt(context.getContentResolver(), Settings.Global.AIRPLANE_MODE_ON));

        Fixtures.await("initial state", 15_000, () -> store.state().phase().isEmpty());
        long version = store.state().revision();
        assertTrue(store.remove());
        Fixtures.await("empty dictionary", 15_000, () -> store.state().revision() > version);
        Prefs prefs = new Prefs(context);
        prefs.set("scheme", Romanizer.Scheme.RR2000);
        prefs.set("jamo", false);
        prefs.set("capsLock", false);
        prefs.set("strict", false);
        prefs.set("roman", true);
        prefs.set("pinyin", true);
        prefs.set("loan", true);
        prefs.set("style", Conjugator.Style.POLITE);
        prefs.set("mixedHanja", false);
        prefs.set("origins", true);
        prefs.set("conjugation", true);
        SettingsActivity activity = (SettingsActivity) instr.startActivitySync(new Intent(context, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        editor = activity.findViewById(SettingsActivity.TEST_EDITOR_ID);
        instr.runOnMainSync(() -> {
            editor.requestFocus();
            imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
        });

        androidx.test.uiautomator.Configurator.getInstance().setWaitForIdleTimeout(300);
        require(By.desc("回车"));
        int keyY = require(By.desc("h")).getVisibleCenter().y;
        require(By.text("한/A"));
        require(By.text("자모"));
        keys("hanguk");
        assertFalse(device.hasObject(By.desc("切换罗马字方案")));
        assertFalse(device.hasObject(By.text("hanguk")));
        assertEquals(keyY, require(By.desc("h")).getVisibleCenter().y);
        require(By.descStartsWith("한국 · "));
        tap(By.desc("回车"));
        expect("한국");
        require(By.desc("切换罗马字方案"));
        assertEquals(keyY, require(By.desc("h")).getVisibleCenter().y);
        tap(By.desc("回车"));
        expect("한국\n");

        clear();
        keys("hada");
        require(By.descStartsWith("하다 · ha")).longClick();
        tap(By.text("活用"));
        tap(By.desc("现在形 · 해요"));
        expect("해요");

        clear();
        keys("hada");
        require(By.descStartsWith("하다 · ha")).longClick();
        tap(By.text("活用"));
        BySelector past = By.desc("过去形 · 했어요");
        UiObject2 forms = require(By.clazz(android.widget.ScrollView.class)
                .hasDescendant(By.desc("现在形 · 해요")));
        if (!forms.hasObject(past)) forms.scroll(Direction.DOWN, 0.65f);
        tap(past);
        expect("했어요");

        clear();
        keys("da");
        require(By.descStartsWith("다 · ")).longClick();
        require(By.text("选择词尾"));
        assertFalse(device.hasObject(By.text("读取词条…")));
        tap(By.text("고"));
        expect("고");

        clear();
        keys("gatda");
        require(By.descStartsWith("갇다 · ")).longClick();
        tap(By.text("活用"));
        assertFalse(device.hasObject(By.text("读取词条…")));
        tap(By.desc("现在形 · 같아요"));
        expect("같아요");

        clear();
        keys("doeda");
        require(By.descStartsWith("되다 · doe")).longClick();
        tap(By.text("活用"));
        tap(By.desc("现在形 · 돼요"));
        expect("돼요");

        clear();
        tap(By.desc("切换罗马字方案"));
        require(By.text("1959"));
        keys("ddang");
        tap(By.desc("回车"));
        expect("땅");
        clear();
        tap(By.desc("切换独立字母模式"));
        keys("gg");
        tap(By.desc("回车"));
        expect("ㄲ");
        clear();
        tap(By.desc("切换独立字母模式"));
        tap(By.desc("切换韩语或英文"));
        require(By.text("한/A"));
        android.graphics.Point a = require(By.clazz(android.widget.TextView.class).desc("a")).getVisibleCenter();
        tap(By.desc("大写"));
        assertTrue(device.click(a.x, a.y));
        tap(By.desc("b"));
        tap(By.desc("大写"));
        tap(By.desc("单次大写"));
        tap(By.desc("C"));
        tap(By.desc("D"));
        require(By.desc("Q")).longClick();
        tap(By.desc("逗号"));
        tap(By.desc("退格"));
        tap(By.desc("空格"));
        expect("AbCD1 ");
        tap(By.desc("持续大写"));
        android.util.Log.i("RomanDemoTest", "Base keyboard verified, including uppercase English.");
        clear();
        tap(By.desc("切换韩语或英文"));
        tap(By.desc("切换罗马字方案"));

        AtomicInteger searches = new AtomicInteger();
        instr.runOnMainSync(() -> {
            editor.setSingleLine(true);
            editor.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            editor.setOnEditorActionListener((v, action, event) -> {
                if (action == EditorInfo.IME_ACTION_SEARCH) searches.incrementAndGet();
                return true;
            });
            imm.restartInput(editor);
        });
        keys("hanguk");
        tap(By.desc("回车"));
        expect("한국");
        assertEquals(0, searches.get());
        tap(By.desc("回车"));
        Fixtures.await("editor search action", 10_000, () -> searches.get() == 1);

        Fixtures.install(store, Fixtures.asset("dictionary-test.zip"), 24);
        clear();
        keys("deutda");
        longPressCandidate(By.descStartsWith("듣다 · "));
        tap(By.text("活用"));
        tap(By.desc("现在形 · 들어요"));
        expect("들어요");

        clear();
        keys("chupda");
        longPressCandidate(By.descStartsWith("춥다 · "));
        tap(By.text("活用"));
        tap(By.desc("现在形 · 추워요"));
        expect("추워요");

        clear();
        keys("jingji");
        selectExpandedEconomyCandidate();
        expect("경제");
        clear();
        keys("jingji");
        dictionaryCandidate("경제 · 經濟").longClick();
        tap(By.text("输出词源  經濟"));
        expect("經濟");
        clear();
        keys("computer");
        dictionaryCandidate("컴퓨터 · computer").longClick();
        tap(By.text("输出词源  computer"));
        expect("computer");
        clear();
        keys("gas");
        dictionaryCandidate("가스관 · gas管").longClick();
        tap(By.text("输出词源  gas管"));
        expect("gas管");
        clear();
        keys("gongbuhada");
        require(By.descStartsWith("공부하다 · gong")).longClick();
        assertNotNull(require(By.text("输出词源  工夫하다")));
        tap(By.text("活用"));
        tap(By.text("합쇼体"));
        tap(By.desc("主语敬语 -(으)시"));
        require(By.desc("现在形 · 공부하십니다"));
        assertEquals(Conjugator.Style.POLITE, prefs.style());
        tap(By.desc("主语敬语 -(으)시"));
        tap(By.desc("现在形 · 공부합니다"));
        expect("공부합니다");

        prefs.set("mixedHanja", true);
        clear();
        keys("jingji");
        dictionaryCandidate("경제 · 經濟").click();
        expect("經濟");
        clear();
        keys("computer");
        dictionaryCandidate("컴퓨터 · computer").click();
        expect("컴퓨터");
        clear();
        keys("computer");
        dictionaryCandidate("컴퓨터 · computer").longClick();
        tap(By.text("输出词源  computer"));
        expect("computer");
        clear();
        keys("gas");
        dictionaryCandidate("가스관 · gas管").click();
        expect("가스管");
        clear();
        keys("gas");
        dictionaryCandidate("가스관 · gas管").longClick();
        tap(By.text("输出外来语原文  gas"));
        expect("gas");
    }

    @Test public void literalHangulOpensConjugationFromFirstCandidate() throws Exception {
        assertTrue(store.saveCustom(0, "공부하다", "工夫하다", "", "동사", false).saved());
        long fixtureId = store.listCustom("공부하다", 0, 20).stream()
                .filter(entry -> entry.prototype().equals("공부하다") && entry.origin().equals("工夫하다"))
                .findFirst().orElseThrow().id();
        Prefs prefs = new Prefs(context);
        prefs.set("roman", false);
        prefs.set("strict", false);
        prefs.set("jamo", false);
        prefs.set("mixedHanja", false);
        prefs.set("conjugation", true);
        prefs.set("style", Conjugator.Style.POLITE);
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        SettingsActivity activity = (SettingsActivity) instr.startActivitySync(new Intent(context, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        editor = activity.findViewById(SettingsActivity.TEST_EDITOR_ID);
        try {
            instr.runOnMainSync(() -> {
                editor.requestFocus();
                imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
            });
            for (String hangul : new String[]{"공부하다", "공부해요"}) {
                clear();
                instr.runOnMainSync(() -> context.getSystemService(android.content.ClipboardManager.class)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Hangul", hangul)));
                tap(By.desc("粘贴查词"));
                require(By.descStartsWith(hangul + " · gong")).longClick();
                tap(By.text("活用"));
                tap(By.desc("现在形 · 공부해요"));
                expect("공부해요");
            }
        } finally {
            instr.runOnMainSync(activity::finish);
            prefs.set("roman", true);
            assertTrue(store.deleteCustom(fixtureId));
        }
    }

    @Test public void splitShowsOnlyHangulComposition() throws Exception {
        java.io.File fixture = new java.io.File(context.getCacheDir(), "split-test.zip");
        try (var zip = new java.util.zip.ZipOutputStream(new java.io.FileOutputStream(fixture))) {
            zip.putNextEntry(new java.util.zip.ZipEntry("dictionary.json"));
            String json = "{\"LexicalResource\":{\"Lexicon\":{\"LexicalEntry\":["
                    + "{\"val\":\"1\",\"Lemma\":{\"feat\":{\"att\":\"writtenForm\",\"val\":\"국\"}},"
                    + "\"feat\":[{\"att\":\"origin\",\"val\":\"國\"}]},"
                    + "{\"val\":\"2\",\"Lemma\":{\"feat\":{\"att\":\"writtenForm\",\"val\":\"과\"}},"
                    + "\"feat\":[{\"att\":\"origin\",\"val\":\"果\"}]}]}}}";
            zip.write(json.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
        long revision = Fixtures.install(store, fixture, 2).revision();
        assertEquals(2, store.find("guo", Romanizer.Scheme.RR2000, false, true, false, true, revision).size());

        Prefs prefs = new Prefs(context);
        prefs.set("scheme", Romanizer.Scheme.RR2000);
        prefs.set("jamo", false);
        prefs.set("strict", false);
        prefs.set("pinyin", true);
        prefs.set("roman", true);
        InputMethodManager imm = (InputMethodManager) context.getSystemService(Context.INPUT_METHOD_SERVICE);
        SettingsActivity activity = (SettingsActivity) instr.startActivitySync(new Intent(context, SettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        editor = activity.findViewById(SettingsActivity.TEST_EDITOR_ID);
        instr.runOnMainSync(() -> {
            editor.requestFocus();
            imm.showSoftInput(editor, InputMethodManager.SHOW_IMPLICIT);
        });
        androidx.test.uiautomator.Configurator.getInstance().setWaitForIdleTimeout(300);
        keys("guo");
        require(By.descStartsWith("국 · 國"));
        require(By.desc("切换韩语或英文")).longClick();
        require(By.text("分字 · 구오"));
        assertFalse(device.hasObject(By.text("국")));
        assertFalse(device.hasObject(By.text("과")));
        tap(By.clazz(android.widget.TextView.class).text("구오"));
        expect("구오");

        clear();
        keys("hanu");
        require(By.desc("插入分隔符")).longClick();
        require(By.text("分字 · 하누"));
        require(By.text("하누"));
        tap(By.clazz(android.widget.TextView.class).text("한우"));
        expect("한우");
    }

    private void selectExpandedEconomyCandidate() {
        require(By.descStartsWith("jingji"));
        tap(By.desc("展开候选"));
        int panelHeaderBottom = require(By.text("候选")).getVisibleBounds().bottom;
        AtomicReference<UiObject2> expandedEconomy = new AtomicReference<>();
        Fixtures.await("complete economy candidate in expanded panel", 15_000, () -> {
            expandedEconomy.set(device.findObjects(By.descStartsWith("경제 · 經濟")).stream()
                    .filter(view -> view.getVisibleBounds().top >= panelHeaderBottom).findFirst().orElse(null));
            return expandedEconomy.get() != null;
        });
        expandedEconomy.get().click();
    }

    private UiObject2 dictionaryCandidate(String description) {
        BySelector selector = By.descStartsWith(description);
        UiObject2 visible = device.wait(Until.findObject(selector), 2_000);
        if (visible != null) return visible;
        tap(By.desc("展开候选"));
        return require(selector);
    }

    private UiObject2 require(BySelector selector) {
        UiObject2 value = device.wait(Until.findObject(selector), 15_000);
        if (value == null) {
            try { device.dumpWindowHierarchy(new java.io.File(context.getFilesDir(), "ime-test-failed.xml")); }
            catch (java.io.IOException ignored) { }
        }
        assertNotNull(selector.toString(), value);
        return value;
    }

    private void longPressCandidate(BySelector selector) {
        try {
            require(selector).longClick();
        } catch (StaleObjectException updated) {
            // Fuzzy results can replace the candidate after the exact match appears.
            require(selector).longClick();
        }
    }

    private void tap(BySelector selector) { require(selector).click(); }
    private void keys(String value) {
        for (int i = 0; i < value.length(); i++) tap(By.clazz(android.widget.TextView.class).desc(value.substring(i, i + 1)));
    }
    private void clear() { instr.runOnMainSync(() -> editor.setText("")); }
    private void expect(String value) {
        AtomicReference<String> shown = new AtomicReference<>();
        long until = android.os.SystemClock.elapsedRealtime() + 10_000;
        do {
            instr.runOnMainSync(() -> shown.set(editor.getText().toString()));
            if (value.equals(shown.get())) return;
            android.os.SystemClock.sleep(80);
        } while (android.os.SystemClock.elapsedRealtime() < until);
        assertEquals(value, shown.get());
    }
}
