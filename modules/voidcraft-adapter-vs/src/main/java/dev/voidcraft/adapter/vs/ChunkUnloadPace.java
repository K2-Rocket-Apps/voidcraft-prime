package dev.voidcraft.adapter.vs;

/**
 * How many chunks nobody holds any more the engine takes up, and saves, in one server tick (ADR-0030, Issue #473).
 */
public final class ChunkUnloadPace {

    /** The most chunks the engine leaves waiting to be saved. It saves any more at once, however long it takes. */
    public static final int MOST_WAITING = 2_000;

    private ChunkUnloadPace() {
    }

    /**
     * How many more chunks may be queued to be saved this tick.
     *
     * @param waiting how many are queued already
     * @return how many more
     */
    public static int room(int waiting) {
        return Integer.MAX_VALUE;
    }

    /**
     * How many queued chunks are saved this tick even if it has no time left.
     *
     * @param waiting how many are queued to be saved
     * @param held how many more nobody holds, which are not queued yet
     * @return how many
     */
    public static int savedWhateverTheTime(int waiting, int held) {
        return Math.max(0, waiting - MOST_WAITING);
    }
}
