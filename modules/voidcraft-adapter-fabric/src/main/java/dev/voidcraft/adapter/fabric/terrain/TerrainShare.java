package dev.voidcraft.adapter.fabric.terrain;

/**
 * Issue #1002: one player's share of the distant-ground service: how many saved-chunk reads they may have in flight,
 * how many pages they may have being built, and how many new builds they may start a second (a bucket that refills
 * evenly and holds at most a second's worth). Pages already cached cost nothing from it. The server thread's.
 */
final class TerrainShare {
    private final int readsInFlight;
    private final int pagesPerSecond;
    private final int maxJobs;
    private double tokens;
    private long refilledAt;
    private int reads;
    private int jobs;

    /**
     * @param readsInFlight the most reads at once
     * @param pagesPerSecond the most new page builds a second
     * @param maxJobs the most pages being built at once
     */
    TerrainShare(int readsInFlight, int pagesPerSecond, int maxJobs) {
        this.readsInFlight = readsInFlight;
        this.pagesPerSecond = pagesPerSecond;
        this.maxJobs = maxJobs;
        this.tokens = pagesPerSecond;
    }

    boolean mayRead() {
        return reads < readsInFlight;
    }

    void reading() {
        reads++;
    }

    void read() {
        reads = Math.max(0, reads - 1);
    }

    /** @return whether a new page build may start in this tick */
    boolean mayStart(long tick) {
        refill(tick);
        return jobs < maxJobs && tokens >= 1;
    }

    void started(long tick) {
        refill(tick);
        tokens = Math.max(0, tokens - 1);
        jobs++;
    }

    void finished() {
        jobs = Math.max(0, jobs - 1);
    }

    int reads() {
        return reads;
    }

    int jobs() {
        return jobs;
    }

    private void refill(long tick) {
        if (tick > refilledAt) {
            tokens = Math.min(pagesPerSecond, tokens + (tick - refilledAt) * pagesPerSecond / 20.0);
        }
        refilledAt = Math.max(refilledAt, tick);
    }
}
