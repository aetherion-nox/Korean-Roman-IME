package io.github.aetherionnox.koreanroman.ime;

import java.util.concurrent.Executor;

/**
 * A single replaceable pending task. The running task is never interrupted.
 * Each drain takes only one task so input events and menu jobs get their turn.
 * Only for transient lookup work. Never submit an editor action here.
 */
final class LatestTask {
    private final Executor target;
    private Runnable next;
    private boolean queued;

    LatestTask(Executor target) { this.target = target; }

    void submit(Runnable task) {
        synchronized (this) {
            next = task;
            if (queued) return;
            queued = true;
        }
        target.execute(this::drain);
    }

    synchronized void clear() { next = null; }

    private void drain() {
        Runnable current;
        synchronized (this) {
            current = next;
            next = null;
            queued = false;
        }
        if (current != null) current.run();
    }
}
