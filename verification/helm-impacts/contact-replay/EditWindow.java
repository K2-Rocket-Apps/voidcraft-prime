package dev.voidcraft.verification.contact;

/** Server thread only. Share one tick's edit budget across separate drain opportunities. */
public final class EditWindow {
    private final long budget;
    private long remaining;
    private long start;
    private boolean entered;

    public EditWindow(long budgetNanos) {
        if (budgetNanos <= 0) throw new IllegalArgumentException("invalid budget");
        budget = budgetNanos;
    }

    public void beginTick() {
        if (entered) throw new IllegalStateException("drain still running");
        remaining = budget;
    }

    public void enter(long now) {
        if (entered) throw new IllegalStateException("recursive drain");
        start = now;
        entered = true;
    }

    public boolean permits(long now) {
        return entered && now - start >= 0 && now - start < remaining;
    }

    public void leave(long now) {
        if (!entered) throw new IllegalStateException("no drain");
        remaining = permits(now) ? remaining - (now - start) : 0;
        entered = false;
    }
}
