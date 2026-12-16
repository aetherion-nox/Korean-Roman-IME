package io.github.aetherionnox.koreanroman.ime;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import io.github.aetherionnox.koreanroman.Prefs;
import io.github.aetherionnox.koreanroman.core.Candidate;
import io.github.aetherionnox.koreanroman.core.Conjugator;
import io.github.aetherionnox.koreanroman.core.Origin;
import io.github.aetherionnox.koreanroman.core.Romanizer;
import io.github.aetherionnox.koreanroman.dict.DictionaryStore;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public final class RubyOnDeviceTest {
    @Test public void compactCandidatesKeepTheirSlotsWhileTheFinalGridUsesCanonicalOrder() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), action -> {}, offset -> {});
            keyboard.setRawInput("a");
            keyboard.measure(View.MeasureSpec.makeMeasureSpec(1050, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            keyboard.layout(0, 0, 1050, keyboard.getMeasuredHeight());
            LinearLayout bar = (LinearLayout) ((FrameLayout) keyboard.getChildAt(0)).getChildAt(0);
            LinearLayout strip = (LinearLayout) ((HorizontalScrollView) bar.getChildAt(0)).getChildAt(0);
            Candidate text = Candidate.plain("아"), latin = Candidate.plain("a");
            Candidate early = candidate("암", "癌"), better = candidate("암", "巖"), fuzzy = candidate("아틀라스", "atlas");
            List<Candidate> tapped = new ArrayList<>();
            keyboard.setCandidates(List.of(text, latin, early), tapped::add, tapped::add, c -> 0, false);
            View earlyTile = strip.getChildAt(2);
            keyboard.setCandidates(List.of(text, latin, better, early), tapped::add, tapped::add, c -> 0, false);
            assertSame(earlyTile, strip.getChildAt(2));
            keyboard.setCandidates(List.of(text, latin, better, early, fuzzy), tapped::add, tapped::add, c -> 0, true);
            assertSame(earlyTile, strip.getChildAt(2));
            assertEquals(5, strip.getChildCount());
            assertTrue(strip.getChildAt(2).performClick());
            assertTrue(strip.getChildAt(3).performClick());
            assertEquals(List.of(early, better), tapped);

            keyboard.toggleCandidatePanel();
            FrameLayout keys = (FrameLayout) keyboard.getChildAt(1);
            LinearLayout panel = (LinearLayout) keys.getChildAt(1);
            LinearLayout rows = (LinearLayout) ((ScrollView) panel.getChildAt(1)).getChildAt(0);
            assertTrue(((LinearLayout) rows.getChildAt(0)).getChildAt(2).performClick());
            assertEquals(better, tapped.get(2));
            keyboard.closePanel();

            keyboard.setRawInput("han");
            keyboard.setCandidates(List.of(Candidate.plain("한"), Candidate.plain("han")),
                    tapped::add, tapped::add, c -> 0, false);
            assertEquals(2, strip.getChildCount());
        });
    }

    @Test public void expandedCandidatesStartSelectableAndOnlyAppendSettledRows() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), action -> {}, offset -> {});
            FrameLayout keys = (FrameLayout) keyboard.getChildAt(1);
            keyboard.setRawInput("a");
            keyboard.measure(View.MeasureSpec.makeMeasureSpec(1800, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            keyboard.layout(0, 0, 1800, keyboard.getMeasuredHeight());

            Candidate first = Candidate.plain("아"), raw = Candidate.plain("a");
            Candidate early = candidate("암", "癌"), normal = candidate("암", "巖");
            Candidate fuzzy = candidate("아틀라스", "atlas");
            List<Candidate> chosen = new ArrayList<>();
            keyboard.setCandidates(List.of(first, raw, early), chosen::add, chosen::add, c -> 0, false);
            keyboard.toggleCandidatePanel();
            LinearLayout opened = (LinearLayout) keys.getChildAt(1);
            ScrollView scroll = (ScrollView) opened.getChildAt(1);
            LinearLayout rows = (LinearLayout) scroll.getChildAt(0);
            LinearLayout firstRow = (LinearLayout) rows.getChildAt(0);
            View firstTile = firstRow.getChildAt(0);
            assertTrue(firstTile instanceof RubyView);
            assertTrue(firstTile.performClick());
            assertEquals(List.of(first), chosen);
            assertEquals(1, rows.getChildCount());

            // New intermediate results cannot replace the grid or move the visible prefix.
            keyboard.setCandidates(List.of(first, raw, normal, early), chosen::add, chosen::add, c -> 0, false);
            assertSame(opened, keys.getChildAt(1));
            assertSame(firstTile, firstRow.getChildAt(0));
            assertEquals(1, rows.getChildCount());

            var enriched = new Candidate(123, early.variant(), early.word(), early.pos(), early.homonym(),
                    early.targetCode(), early.language(), "Full entry metadata", early.nativeStatus(), early.segments());
            Candidate wide = Candidate.plain("가".repeat(180));
            List<Candidate> all = List.of(first, raw, normal, enriched, fuzzy, wide);
            keyboard.setCandidates(all, chosen::add, chosen::add, c -> 0, true);
            assertSame(opened, keys.getChildAt(1));
            assertSame(firstRow, rows.getChildAt(0));
            assertSame(firstTile, firstRow.getChildAt(0));
            assertEquals(5, firstRow.getChildCount());
            assertEquals(2, rows.getChildCount());
            assertTrue(firstRow.getChildAt(3).performClick());
            assertTrue(firstRow.getChildAt(4).performClick());
            assertEquals(List.of(first, normal, fuzzy), chosen);
            assertEquals(1, ((LinearLayout) rows.getChildAt(1)).getChildCount());

            keyboard.setCandidates(all, chosen::add, chosen::add, c -> 0, true);
            assertEquals(2, rows.getChildCount());
            keyboard.closePanel();
            keyboard.setRawInput("da");
            var next = List.of(Candidate.plain("다"), Candidate.plain("da"));
            keyboard.setCandidates(next, chosen::add, chosen::add, c -> 0, false);
            keyboard.toggleCandidatePanel();
            keyboard.closePanel();
            keyboard.setCandidates(next, chosen::add, chosen::add, c -> 0, true);
            assertEquals(1, keys.getChildCount());
        });
    }

    @Test public void longStripLoadsOnScrollAndResetsForNextWord() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            KeyboardView keyboard = new KeyboardView(context, action -> {}, offset -> {});
            LinearLayout bar = (LinearLayout) ((FrameLayout) keyboard.getChildAt(0)).getChildAt(0);
            HorizontalScrollView strip = (HorizontalScrollView) bar.getChildAt(0);
            LinearLayout row = (LinearLayout) strip.getChildAt(0);
            List<Candidate> choices = new ArrayList<>(), selected = new ArrayList<>();
            for (int i = 0; i < 48; i++) choices.add(Candidate.plain("경제" + i));
            keyboard.setRawInput("g");
            layoutStrip(strip, context);
            keyboard.setCandidates(choices, selected::add, selected::add);
            assertTrue(row.getChildCount() < choices.size());
            while (row.getChildCount() < choices.size()) {
                int before = row.getChildCount();
                layoutStrip(strip, context);
                strip.scrollTo(row.getWidth(), 0);
                // The detached test view has no event loop for posted fills.
                keyboard.fillCandidateStrip();
                assertTrue(row.getChildCount() > before);
            }
            assertTrue(row.getChildAt(47).performClick());
            assertEquals(choices.get(47), selected.get(0));
            keyboard.setRawInput("ga");
            keyboard.setCandidates(List.of(Candidate.plain("가")), selected::add, selected::add);
            keyboard.fillCandidateStrip();
            assertEquals(1, row.getChildCount());
            assertEquals(0, strip.getScrollX());
        });
    }

    @Test public void dashedDividersOnlySeparateCandidatesAndFollowScroll() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            KeyboardView keyboard = new KeyboardView(context, action -> {}, offset -> {});
            LinearLayout bar = (LinearLayout) ((FrameLayout) keyboard.getChildAt(0)).getChildAt(0);
            HorizontalScrollView strip = (HorizontalScrollView) bar.getChildAt(0);
            LinearLayout row = (LinearLayout) strip.getChildAt(0);
            Candidate economy = candidate("경제", "經濟");
            Candidate computer = candidate("컴퓨터", "computer");
            List<Candidate> clicks = new ArrayList<>();
            List<Candidate> holds = new ArrayList<>();
            keyboard.setCandidates(Arrays.asList(economy, computer, Candidate.plain("대한민국")),
                    clicks::add, holds::add);
            layoutStrip(strip, context);
            assertEquals(3, row.getChildCount());

            View first = row.getChildAt(0);
            View second = row.getChildAt(1);
            int dividerX = (first.getRight() + second.getLeft()) / 2;
            assertEquals(0, first.getLeft());
            assertDashes(strip, dividerX);
            strip.scrollTo(Ui.dp(context, 18), 0);
            assertTrue(strip.getScrollX() > 0);
            assertDashes(strip, dividerX - strip.getScrollX());
            strip.scrollTo(second.getLeft(), 0);
            assertTrue(second.performClick());
            assertTrue(second.performLongClick());
            assertEquals(Collections.singletonList(computer), clicks);
            assertEquals(Collections.singletonList(computer), holds);

            keyboard.setCandidates(Collections.singletonList(economy), clicks::add, holds::add);
            layoutStrip(strip, context);
            assertEquals(0, strip.getScrollX());
            assertDashes(strip, row.getChildAt(0).getRight() + Ui.dp(context, 7) / 2);
        });
    }

    @Test public void onlyChangedCandidateTilesAreRebuiltAcrossLookupStages() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), action -> {}, offset -> {});
            keyboard.setRawInput("a");
            LinearLayout bar = (LinearLayout) ((FrameLayout) keyboard.getChildAt(0)).getChildAt(0);
            LinearLayout row = (LinearLayout) ((HorizontalScrollView) bar.getChildAt(0)).getChildAt(0);
            Candidate first = Candidate.plain("아"), raw = Candidate.plain("a");
            Candidate atlas = candidate("아틀라스", "atlas");
            List<Candidate> chosen = new ArrayList<>();
            keyboard.setCandidates(List.of(first, raw), chosen::add, chosen::add);
            View firstTile = row.getChildAt(0), rawTile = row.getChildAt(1);
            keyboard.setCandidates(List.of(first, raw, atlas), chosen::add, chosen::add);
            assertEquals(3, row.getChildCount());
            assertSame(firstTile, row.getChildAt(0));
            assertSame(rawTile, row.getChildAt(1));
            View atlasTile = row.getChildAt(2);
            keyboard.setCandidates(List.of(first, raw, atlas), chosen::add, chosen::add);
            assertSame(atlasTile, row.getChildAt(2));
            keyboard.setCandidates(List.of(first, raw, atlas), chosen::add, chosen::add,
                    item -> item.equals(atlas) ? DictionaryStore.LOAN_BADGE : 0);
            assertSame(firstTile, row.getChildAt(0));
            assertNotSame(atlasTile, row.getChildAt(2));
            assertTrue(row.getChildAt(2).performClick());
            assertEquals(List.of(atlas), chosen);
            keyboard.setMode(false, false, false, false);
            keyboard.setCandidates(List.of(first, raw, atlas), chosen::add, chosen::add);
            assertNotSame(firstTile, row.getChildAt(0));
        });
    }

    @Test public void sourceBadgesDoNotResizeOrReplaceRubyContent() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            KeyboardView keyboard = new KeyboardView(context, action -> {}, offset -> {});
            Candidate economy = candidate("경제", "經濟");
            RubyView tile = keyboard.ruby(economy, economy.word());
            tile.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            int width = tile.getMeasuredWidth(), height = tile.getMeasuredHeight();
            tile.layout(0, 0, width, height);
            Bitmap before = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            tile.draw(new Canvas(before));
            tile.setSourceBadges(DictionaryStore.PINYIN_BADGE | DictionaryStore.LOAN_BADGE);
            tile.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            assertEquals(width, tile.getMeasuredWidth());
            assertEquals(height, tile.getMeasuredHeight());
            Bitmap after = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            tile.draw(new Canvas(after));
            int changed = 0;
            for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                if (before.getPixel(x, y) != after.getPixel(x, y)) {
                    assertTrue(x >= width - Ui.dp(context, 12));
                    changed++;
                }
            }
            assertTrue(changed > 0);
            before.recycle();
            after.recycle();
        });
    }

    @Test public void expandedCandidatesWrapAndKeepOrderAndActions() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            List<String> actions = new ArrayList<>();
            List<Candidate> clicks = new ArrayList<>();
            List<Candidate> holds = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(context, actions::add, offset -> {});
            List<Candidate> items = Arrays.asList(candidate("일본", "日本"), candidate("일본어", "日本語"),
                    candidate("일본식", "日本式"), candidate("경제", "經濟"), candidate("컴퓨터", "computer"));
            keyboard.setCandidates(items, clicks::add, holds::add);
            int width = Ui.dp(context, 225);
            keyboard.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.UNSPECIFIED);
            keyboard.layout(0, 0, width, keyboard.getMeasuredHeight());
            LinearLayout bar = (LinearLayout) ((FrameLayout) keyboard.getChildAt(0)).getChildAt(0);
            View expand = bar.getChildAt(1);
            assertEquals("展开候选", expand.getContentDescription());
            assertTrue(expand.performClick());
            assertEquals(Collections.singletonList("candidate-panel"), actions);
            keyboard.toggleCandidatePanel();
            assertEquals("收起候选", expand.getContentDescription());

            FrameLayout keys = (FrameLayout) keyboard.getChildAt(1);
            LinearLayout panel = (LinearLayout) keys.getChildAt(1);
            LinearLayout stack = (LinearLayout) ((ScrollView) panel.getChildAt(1)).getChildAt(0);
            assertTrue(stack.getChildCount() > 1);
            List<View> tiles = new ArrayList<>();
            for (int i = 0; i < stack.getChildCount(); i++) {
                LinearLayout line = (LinearLayout) stack.getChildAt(i);
                for (int j = 0; j < line.getChildCount(); j++) tiles.add(line.getChildAt(j));
            }
            assertEquals(items.size(), tiles.size());
            for (int i = 0; i < items.size(); i++)
                assertTrue(tiles.get(i).getContentDescription().toString().startsWith(items.get(i).word()));
            View last = tiles.get(tiles.size() - 1);
            assertTrue(last.performClick());
            assertTrue(last.performLongClick());
            assertEquals(Collections.singletonList(items.get(items.size() - 1)), clicks);
            assertEquals(clicks, holds);
            keyboard.toggleCandidatePanel();
            assertEquals(1, keys.getChildCount());
            assertEquals("展开候选", expand.getContentDescription());
        });
    }

    private static void layoutStrip(HorizontalScrollView strip, Context context) {
        int width = Ui.dp(context, 132);
        int height = RubyView.rowHeight(context);
        strip.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
        strip.layout(0, 0, width, height);
    }

    private static Bitmap stripBitmap(HorizontalScrollView strip) {
        Bitmap bitmap = Bitmap.createBitmap(strip.getWidth(), strip.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.translate(-strip.getScrollX(), 0);
        strip.draw(canvas);
        return bitmap;
    }

    private static void assertDashes(HorizontalScrollView strip, int x) {
        Bitmap bitmap = stripBitmap(strip);
        int runs = 0;
        boolean previous = false;
        for (int y = 0; y < bitmap.getHeight(); y++) {
            boolean ink = bitmap.getPixel(x, y) == 0xFFB6C4D6;
            if (ink && !previous) runs++;
            previous = ink;
        }
        bitmap.recycle();
        assertTrue("several separated dashes should be visible", runs >= 3);
    }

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

    @Test public void conjugationControlsKeepLocalStyleAndHonorificIndependent() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            Prefs prefs = new Prefs(context);
            Conjugator.Style saved = prefs.style();
            KeyboardView keyboard = new KeyboardView(context, action -> {}, offset -> {});
            LinearLayout body = new LinearLayout(context);
            List<String> updates = new ArrayList<>();
            keyboard.conjugationControls(body, saved, (style, honorific) -> updates.add(style.name() + ":" + honorific));
            LinearLayout styles = (LinearLayout) ((HorizontalScrollView) body.getChildAt(0)).getChildAt(0);
            Switch honorific = (Switch) body.getChildAt(1);
            assertEquals(7, styles.getChildCount());
            assertEquals("하소서体", ((TextView) styles.getChildAt(styles.getChildCount() - 1)).getText().toString());
            assertTrue(styles.getChildAt(saved.ordinal()).isSelected());
            assertTrue(!honorific.isChecked());
            honorific.setChecked(true);
            Conjugator.Style changed = saved == Conjugator.Style.HASOSEO ? Conjugator.Style.HAO : Conjugator.Style.HASOSEO;
            styles.getChildAt(changed.ordinal()).performClick();
            assertTrue(styles.getChildAt(changed.ordinal()).isSelected());
            assertTrue(honorific.isChecked());
            honorific.setChecked(false);
            assertEquals(Arrays.asList(saved.name() + ":true", changed.name() + ":true", changed.name() + ":false"), updates);
            assertEquals(saved, prefs.style());
        });
    }

    @Test public void capsCyclesThroughLowercaseOnceAndLocked() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), actions::add, offset -> {});
            keyboard.setMode(true, true, false, false);
            View caps = key(keyboard, "大写");
            caps.performClick();
            assertTrue(caps.isSelected());
            assertEquals("单次大写", caps.getContentDescription());
            key(keyboard, "A").performClick();
            assertTrue(!caps.isSelected());
            key(keyboard, "b").performClick();
            caps.performClick();
            caps.performClick();
            assertEquals("持续大写", caps.getContentDescription());
            key(keyboard, "B").performClick();
            assertTrue(key(keyboard, "Q").performLongClick());
            key(keyboard, "切换数字和标点").performClick();
            key(keyboard, "返回字母键盘").performClick();
            key(keyboard, "C").performClick();
            caps = key(keyboard, "持续大写");
            assertTrue(caps.isSelected());
            caps.performClick();
            assertTrue(!caps.isSelected());
            key(keyboard, "d").performClick();
            assertEquals(Arrays.asList("text:A", "text:b", "caps-lock-on", "text:B", "text:1", "text:C",
                    "caps-lock-off", "text:d"), actions);
        });
    }

    @Test public void languageAndCapsStatesRemainIndependent() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), actions::add, offset -> {});
            keyboard.setMode(true, true, false, false);
            View shift = key(keyboard, "大写");
            shift.performClick();
            shift.performClick();
            key(keyboard, "A").performClick();
            keyboard.setMode(true, false, false, false);
            View jamo = key(keyboard, "切换独立字母模式");
            assertTrue(!jamo.isSelected());
            key(keyboard, "a").performClick();
            jamo.performClick();
            keyboard.setMode(true, false, true, false);
            assertTrue(jamo.isSelected());
            assertTrue(jamo.performLongClick());
            key(keyboard, "B").performClick();
            keyboard.setMode(true, true, true, false);
            assertEquals("持续大写", shift.getContentDescription());
            key(keyboard, "C").performClick();
            assertEquals("한/A", ((TextView) key(keyboard, "切换韩语或英文")).getText().toString());
            keyboard.setMode(true, false, true, false);
            assertTrue(jamo.isSelected());
            key(keyboard, "d").performClick();
            assertEquals(Arrays.asList("caps-lock-on", "text:A", "text:a", "jamo", "text:B", "text:C", "text:d"), actions);
        });
    }

    @Test public void compactCandidateKeepsAllThreeLinesVisible() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Candidate mixed = candidate("개인택시다", "個人taxi다");
        RubyView tile = new RubyView(context, mixed.ruby(mixed.word(), Romanizer.Scheme.RR2000), true);
        tile.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int width = tile.getMeasuredWidth(), height = tile.getMeasuredHeight();
        assertTrue(height < RubyView.rowHeight(context));
        tile.layout(0, 0, width, height);
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        tile.draw(new Canvas(bitmap));
        int[] reading = bounds(bitmap, 0xFF345887);
        int[] base = bounds(bitmap, 0xFF162237);
        int[] lower = bounds(bitmap, 0xFF4B617C);
        assertTrue(reading[0] >= 0 && reading[1] < base[0]);
        assertTrue(base[0] >= 0 && base[1] < lower[0]);
        assertTrue(lower[0] >= 0 && lower[1] < height);
        bitmap.recycle();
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

    @Test public void backspaceDeletesOnTouchDownAndStopsRepeatingOnRelease() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        android.app.Activity activity = instrumentation.startActivitySync(
                new Intent(context, io.github.aetherionnox.koreanroman.SettingsActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        java.util.concurrent.atomic.AtomicInteger deletes = new java.util.concurrent.atomic.AtomicInteger();
        View[] target = new View[1];
        long[] down = new long[1];
        try {
            instrumentation.runOnMainSync(() -> {
                KeyboardView keyboard = new KeyboardView(activity, action -> {
                    if (action.equals("backspace")) deletes.incrementAndGet();
                }, offset -> {});
                activity.setContentView(keyboard);
                target[0] = key(keyboard, "退格");
            });
            instrumentation.waitForIdleSync();
            instrumentation.runOnMainSync(() -> {
                down[0] = SystemClock.uptimeMillis();
                touch(target[0], down[0], MotionEvent.ACTION_DOWN);
                assertEquals(1, deletes.get());
            });
            long deadline = SystemClock.elapsedRealtime() + 5000;
            while (deletes.get() < 3 && SystemClock.elapsedRealtime() < deadline) SystemClock.sleep(20);
            assertTrue("Holding backspace should repeat", deletes.get() >= 3);
            instrumentation.runOnMainSync(() -> touch(target[0], down[0], MotionEvent.ACTION_UP));
            int released = deletes.get();
            SystemClock.sleep(180);
            assertEquals(released, deletes.get());
            instrumentation.runOnMainSync(() -> {
                down[0] = SystemClock.uptimeMillis();
                touch(target[0], down[0], MotionEvent.ACTION_DOWN);
                touch(target[0], down[0], MotionEvent.ACTION_CANCEL);
                assertEquals(released + 1, deletes.get());
            });
            SystemClock.sleep(350);
            assertEquals(released + 1, deletes.get());
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static void touch(View view, long down, int action) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                view.getWidth() / 2f, view.getHeight() / 2f, 0);
        try {
            assertTrue(view.dispatchTouchEvent(event));
        } finally {
            event.recycle();
        }
    }

    @Test public void symbolPagesAndMainKeyLongPressSendLiteralSymbols() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), actions::add, offset -> {});
            keyboard.setNumberRowEnabled(false);
            assertTrue(key(keyboard, "q").performLongClick());
            assertTrue(key(keyboard, "z").performLongClick());
            key(keyboard, "切换数字和标点").performClick();
            assertTrue(key(keyboard, "1").performLongClick());
            key(keyboard, "'").performClick();
            assertTrue(key(keyboard, "'").performLongClick());
            key(keyboard, "更多符号").performClick();
            key(keyboard, "「").performClick();
            key(keyboard, "常用符号").performClick();
            key(keyboard, "?").performLongClick();
            key(keyboard, "返回字母键盘").performClick();
            key(keyboard, "q").performClick();
            assertEquals(Arrays.asList("text:1", "text:@", "text:!", "text:'", "boundary:'",
                    "text:「", "text:？", "text:q"), actions);
        });
    }

    @Test public void koreanShiftBecomesSeparatorOnlyWhileComposing() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), actions::add, offset -> {});
            keyboard.setMode(true, false, false, false);
            key(keyboard, "切换独立字母模式").performClick();
            keyboard.setRawInput("han");
            key(keyboard, "插入分隔符").performClick();
            key(keyboard, "插入分隔符").performLongClick();
            keyboard.setRawInput("");
            keyboard.setMode(true, false, true, false);
            key(keyboard, "切换独立字母模式").performClick();
            keyboard.setRawInput("r");
            key(keyboard, "插入分隔符").performClick();
            keyboard.setRawInput("");
            key(keyboard, "a").performLongClick();
            key(keyboard, "逗号").performLongClick();
            key(keyboard, "句号").performClick();
            keyboard.setMode(true, true, false, false);
            key(keyboard, "大写").performClick();
            assertEquals(Arrays.asList("jamo", "boundary:'", "split", "jamo", "boundary:'",
                    "text:-", "text:。", "text:."), actions);
        });
    }

    @Test public void numberRowCanBeToggledWithoutChangingLetterOrSymbolPageHeight() {
        android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            Context context = instrumentation.getTargetContext();
            List<String> actions = new ArrayList<>();
            KeyboardView keyboard = new KeyboardView(context, actions::add, offset -> {});
            keyboard.setNumberRowEnabled(false);
            FrameLayout keys = (FrameLayout) keyboard.getChildAt(1);
            LinearLayout letters = (LinearLayout) keys.getChildAt(0);
            int compact = keys.getLayoutParams().height;
            assertEquals(4, letters.getChildCount());
            key(keyboard, "q").performLongClick();
            key(keyboard, "p").performLongClick();
            key(keyboard, "切换数字和标点").performClick();
            assertEquals(compact, keys.getLayoutParams().height);
            assertEquals(4, letters.getChildCount());
            key(keyboard, "1").performClick();
            key(keyboard, "更多符号").performClick();
            assertEquals(4, letters.getChildCount());
            key(keyboard, "·").performLongClick();
            key(keyboard, "「").performLongClick();
            key(keyboard, "返回字母键盘").performClick();
            keyboard.setNumberRowEnabled(true);
            assertEquals(5, letters.getChildCount());
            key(keyboard, "切换数字和标点").performClick();
            assertEquals(4, letters.getChildCount());
            key(keyboard, "?").performClick();
            key(keyboard, "?").performLongClick();
            key(keyboard, "逗号").performLongClick();
            key(keyboard, "句号").performLongClick();
            key(keyboard, "更多符号").performClick();
            assertEquals(4, letters.getChildCount());
            key(keyboard, "₩").performClick();
            key(keyboard, "返回字母键盘").performClick();
            assertTrue(keys.getLayoutParams().height > compact);
            key(keyboard, "1").performClick();
            key(keyboard, "q").performLongClick();
            keyboard.setNumberRowEnabled(false);
            assertEquals(compact, keys.getLayoutParams().height);
            assertEquals(4, letters.getChildCount());
            assertEquals(Arrays.asList("text:1", "text:0", "text:1", "text:、", "text:『", "text:?", "text:？", "text:。", "text:，", "text:₩", "text:1", "text:1"), actions);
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
