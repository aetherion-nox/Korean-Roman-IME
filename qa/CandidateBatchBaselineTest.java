package io.github.aetherionnox.koreanroman.ime;

import static org.junit.Assert.assertNotSame;

import android.view.View;
import android.widget.FrameLayout;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import io.github.aetherionnox.koreanroman.core.Candidate;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public final class CandidateBatchBaselineTest {
    @Test public void oldGridIsReplacedForEachResultDeliveryWithoutAnotherKey() {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        instrumentation.runOnMainSync(() -> {
            KeyboardView keyboard = new KeyboardView(instrumentation.getTargetContext(), action -> {}, offset -> {});
            FrameLayout keys = (FrameLayout) keyboard.getChildAt(1);
            keyboard.setRawInput("a");
            Candidate first = Candidate.plain("아"), raw = Candidate.plain("a");
            Candidate normal = Candidate.plain("암"), fuzzy = Candidate.plain("아틀라스");
            keyboard.setCandidates(List.of(first, raw), c -> {}, c -> {});
            keyboard.toggleCandidatePanel();
            View initial = keys.getChildAt(1);
            keyboard.setCandidates(List.of(first, raw, normal), c -> {}, c -> {});
            View normalPanel = keys.getChildAt(1);
            assertNotSame(initial, normalPanel);
            keyboard.setCandidates(List.of(first, raw, normal, fuzzy), c -> {}, c -> {});
            assertNotSame(normalPanel, keys.getChildAt(1));
        });
    }
}
