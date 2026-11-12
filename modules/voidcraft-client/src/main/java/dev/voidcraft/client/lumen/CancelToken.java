package dev.voidcraft.client.lumen;

import java.util.ArrayList;
import java.util.List;

/**
 * A request to stop work the ship computer started on the player's machine: an agent turn, a model request, a
 * download, a transcription or a spoken reply (ADR-0136 D10, D11). Cancelling is one-way and thread-safe; work checks
 * {@link #cancelled()} between steps, and anything that holds a process, a socket or a sound line registers a hook to
 * release it at once.
 */
public final class CancelToken {

    /** A token nothing cancels, for work that must run to its end. */
    public static final CancelToken NONE = new CancelToken();

    private final List<Runnable> hooks = new ArrayList<>();
    private boolean cancelled;

    /** @return whether cancel was asked for */
    public synchronized boolean cancelled() {
        return cancelled;
    }

    /** Asks every holder to stop, and runs their hooks once. Cancelling {@link #NONE} does nothing. */
    public void cancel() {
        if (this == NONE) {
            return;
        }
        List<Runnable> run;
        synchronized (this) {
            if (cancelled) {
                return;
            }
            cancelled = true;
            run = List.copyOf(hooks);
            hooks.clear();
        }
        for (Runnable hook : run) {
            try {
                hook.run();
            } catch (RuntimeException ignored) {
                // A hook that fails to release its resource must not stop the others releasing theirs.
            }
        }
    }

    /**
     * Runs a hook when cancel is asked for, or at once if it already was.
     *
     * @param hook what releases the holder's resource
     */
    public void onCancel(Runnable hook) {
        if (this == NONE) {
            return;
        }
        boolean now;
        synchronized (this) {
            now = cancelled;
            if (!now) {
                hooks.add(hook);
            }
        }
        if (now) {
            hook.run();
        }
    }

    /**
     * Throws when cancel was asked for: the one call long work makes between its steps.
     *
     * @throws CancelledException when cancelled
     */
    public void check() {
        if (cancelled()) {
            throw new CancelledException();
        }
    }

    /** Thrown by {@link #check} once cancelled. */
    public static final class CancelledException extends RuntimeException {

        private static final long serialVersionUID = 1L;

        public CancelledException() {
            super("cancelled");
        }
    }
}
