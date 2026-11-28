package io.github.aetherionnox.koreanroman.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.MotionEvent;
import android.view.View;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.aetherionnox.koreanroman.Prefs;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.Romanizer;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public final class RubyOnDeviceTest {
    @Test public void sameHeightWithIndependentUpperAndLowerLines() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Candidate mixed = candidate("개인택시다", "個人taxi다");
        Bitmap ruby = draw(context, mixed);
        Bitmap plain = draw(context, Candidate.plain("택시"));
        assertEquals(plain.getHeight(), ruby.getHeight());
        int[] reading = bounds(ruby, 0xFF345887);
        int[] base = bounds(ruby, 0xFF162237);
        int[] plainBase = bounds(plain, 0xFF162237);
        int[] lower = bounds(ruby, 0xFF4B617C);
        assertTrue("romanization is visible below the base", lower[0] > base[1] && lower[1] > lower[0]);
        assertTrue("romanization is fully visible", lower[1] < ruby.getHeight() - 1);
        assertTrue("plain Hangul has a romanization line", bounds(plain, 0xFF4B617C)[1] > plainBase[1]);
        assertTrue("readings render above bases", reading[1] > 0 && reading[1] < base[0]);
        assertTrue("scan includes an independent base line", base[1] > base[0]);
        assertTrue("plain candidates have an empty top line", bounds(plain, 0xFF345887)[1] == -1);
        assertTrue("base text is fully visible", base[1] < ruby.getHeight() - 1);
        assertTrue("base glyphs align across candidates", Math.abs(base[1] - plainBase[1]) <= 3);
    }

    @Test public void shiftSendsTheUppercaseLetterAndResets() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), actions::add, offset -> {});
            ArrayList<View> matches = new ArrayList<>();
            keyboard.findViewsWithText(matches, "大写", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1, matches.size());
            matches.get(0).performClick();
            matches.clear();
            keyboard.findViewsWithText(matches, "A", View.FIND_VIEWS_WITH_TEXT);
            TextView letter = (TextView) matches.stream().filter(view -> view instanceof TextView
                    && "A".contentEquals(((TextView) view).getText())).findFirst().get();
            letter.performClick();
            assertEquals(Collections.singletonList("text:A"), actions);
            assertEquals("a", letter.getText().toString());
        });
    }

    @Test public void hanjaReadingAndRomanizationShareEachCharactersColumn() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Bitmap ruby = draw(context, candidate("경제", "經濟"));
        int firstWidth = draw(context, candidate("경", "經")).getWidth() - Ui.dp(context, 24);
        int middle = Ui.dp(context, 12) + firstWidth + Ui.dp(context, 3) / 2;
        for (int left : new int[]{0, middle}) {
            int right = left == 0 ? middle : ruby.getWidth();
            float body = horizontalCenter(ruby, 0xFF162237, left, right);
            assertTrue(Math.abs(body - horizontalCenter(ruby, 0xFF345887, left, right)) <= 3);
            assertTrue(Math.abs(body - horizontalCenter(ruby, 0xFF4B617C, left, right)) <= 3);
        }
        Bitmap loan = draw(context, candidate("컴퓨터", "computer"));
        assertTrue(Math.abs(loan.getWidth() / 2f
                - horizontalCenter(loan, 0xFF345887, 0, loan.getWidth())) <= 3);
    }

    @Test public void symbolPagesAndMainKeyLongPressSendLiteralSymbols() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), actions::add, offset -> {});
            assertTrue(key(keyboard, "q").performLongClick());
            assertTrue(key(keyboard, "1").performLongClick());
            key(keyboard, "切换数字和标点").performClick();
            key(keyboard, "'").performClick();
            assertTrue(key(keyboard, "'").performLongClick());
            key(keyboard, "更多符号").performClick();
            key(keyboard, "「").performClick();
            key(keyboard, "常用符号").performClick();
            key(keyboard, "？").performClick();
            key(keyboard, "返回字母键盘").performClick();
            key(keyboard, "q").performClick();
            assertEquals(Arrays.asList("text:@", "text:!", "text:'", "boundary:'",
                    "text:「", "text:？", "text:q"), actions);
        });
    }

    @Test public void dragUpdatesPositionAndSavesOnRelease() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            Prefs prefs = new Prefs(context);
            int previous = prefs.keyboardOffsetPx();
            KeyboardView keyboard = new KeyboardView(context, action -> {}, prefs::setKeyboardOffsetPx);
            try {
                prefs.setKeyboardOffsetPx(160);
                keyboard.setBottomOffsetPx(prefs.keyboardOffsetPx());
                int padding = Ui.dp(context, 4);
                View handle = key(keyboard, "上下拖动键盘");
                touch(handle, MotionEvent.ACTION_DOWN, 80);
                touch(handle, MotionEvent.ACTION_MOVE, 56);
                assertEquals(padding + 184, keyboard.getPaddingBottom());
                assertEquals(160, prefs.keyboardOffsetPx());
                touch(handle, MotionEvent.ACTION_UP, 56);
                assertEquals(184, new Prefs(context).keyboardOffsetPx());

                touch(handle, MotionEvent.ACTION_DOWN, 100);
                touch(handle, MotionEvent.ACTION_MOVE, 20);
                touch(handle, MotionEvent.ACTION_UP, 20);
                assertEquals(padding + 240, keyboard.getPaddingBottom());
                assertEquals(240, new Prefs(context).keyboardOffsetPx());

                touch(handle, MotionEvent.ACTION_DOWN, 60);
                touch(handle, MotionEvent.ACTION_MOVE, 100);
                touch(handle, MotionEvent.ACTION_CANCEL, 100);
                assertEquals(padding + 240, keyboard.getPaddingBottom());
                assertEquals(240, prefs.keyboardOffsetPx());
            } finally {
                prefs.setKeyboardOffsetPx(previous);
            }
        });
    }

    private static void touch(View handle, int action, int y) {
        MotionEvent event = MotionEvent.obtain(0, 0, action, 8, y, 0);
        try { assertTrue(handle.dispatchTouchEvent(event)); }
        finally { event.recycle(); }
    }

    private View key(KeyboardView keyboard, String description) {
        ArrayList<View> matches = new ArrayList<>();
        keyboard.findViewsWithText(matches, description, View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
        return matches.stream().filter(v -> description.contentEquals(v.getContentDescription()))
                .findFirst().get();
    }

    private Candidate candidate(String surface, String origin) {
        return new Candidate(1, 0, surface, "", "", "", "", "", "", Origin.variants(surface, origin).get(0));
    }

    private float horizontalCenter(Bitmap bitmap, int color, int left, int right) {
        int min = right, max = -1;
        for (int y = 0; y < bitmap.getHeight(); y++) {
            for (int x = left; x < right; x++) {
                if (bitmap.getPixel(x, y) == color) {
                    min = Math.min(min, x);
                    max = Math.max(max, x);
                }
            }
        }
        assertTrue("ink is visible in this column", min <= max);
        return (min + max) / 2f;
    }

    private Bitmap draw(Context context, Candidate candidate) {
        RubyView v = new RubyView(context, candidate.ruby(candidate.word(), Romanizer.Scheme.RR2000));
        v.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        v.layout(0, 0, v.getMeasuredWidth(), v.getMeasuredHeight());
        Bitmap bmp = Bitmap.createBitmap(v.getWidth(), v.getHeight(), Bitmap.Config.ARGB_8888);
        v.draw(new Canvas(bmp));
        return bmp;
    }

    private int[] bounds(Bitmap bitmap, int color) {
        int top = bitmap.getHeight(), bottom = -1;
        for (int y = 0; y < bitmap.getHeight(); y++) {
            for (int x = 0; x < bitmap.getWidth(); x++) {
                if (bitmap.getPixel(x, y) == color) {
                    top = Math.min(top, y);
                    bottom = y;
                }
            }
        }
        return new int[]{top, bottom};
    }
}
