package android.os;

import java.util.concurrent.CancellationException;

public final class CancellationSignal {
    private volatile boolean cancelled;
    public void cancel() { cancelled = true; }
    public void throwIfCanceled() { if (cancelled) throw new CancellationException(); }
}
