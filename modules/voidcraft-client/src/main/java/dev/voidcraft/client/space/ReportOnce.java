package dev.voidcraft.client.space;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Says whether a problem has been reported yet, so something that goes wrong on every packet is logged
 * once per connection and not twenty times a second. Safe from any thread: packets arrive on the network
 * thread and a connection starts on the client's.
 */
public final class ReportOnce {

    private final AtomicBoolean reported = new AtomicBoolean();

    /** @return true the first time it is asked since the last {@link #reset}, false after */
    public boolean first() {
        return reported.compareAndSet(false, true);
    }

    /** Forget that anything was reported, for a new connection. */
    public void reset() {
        reported.set(false);
    }
}
