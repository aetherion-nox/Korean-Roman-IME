package io.github.aetherionnox.koreanroman.ime;

import org.junit.Test;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import static org.junit.Assert.*;

public class LatestTaskTest {
    @Test public void queuedStagesCollapseButNeverDelayTheFirstAvailableResult() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        LatestTask display = new LatestTask(queue::add);
        List<Integer> shown = new ArrayList<>();
        display.submit(() -> shown.add(1));
        queue.remove().run();
        display.submit(() -> shown.add(2));
        display.submit(() -> shown.add(3));
        assertEquals(1, queue.size());
        queue.remove().run();
        assertEquals(List.of(1, 3), shown);
    }

    @Test public void resetAndReentryDoNotReviveStaleResultsOrDropCommit() {
        ArrayDeque<Runnable> queue = new ArrayDeque<>();
        LatestTask reader = new LatestTask(queue::add);
        List<String> ran = new ArrayList<>();
        for (int i=0; i<100; i++) reader.submit(() -> fail("outdated query"));
        assertEquals(1, queue.size());
        reader.clear();
        queue.remove().run();
        reader.submit(() -> {
            ran.add("active");
            reader.submit(() -> fail("replaced query"));
            reader.submit(() -> ran.add("last"));
        });
        queue.add(() -> ran.add("commit"));
        while (!queue.isEmpty()) queue.remove().run();
        assertEquals(List.of("active", "commit", "last"), ran);
    }
}
