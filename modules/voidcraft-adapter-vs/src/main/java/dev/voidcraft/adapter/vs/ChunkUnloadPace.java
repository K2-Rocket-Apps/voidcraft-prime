package dev.voidcraft.adapter.vs;

/**
 * How many chunks nobody holds any more the engine takes up, and saves, in one server tick (ADR-0030, Issue #473).
 *
 * <p><b>What the engine does by itself.</b> It takes up at least 200 such chunks a tick into a queue, and saves them in
 * what time the tick has left over. A tick that starts late has none, so on a slow server the queue fills. From
 * {@value #MOST_WAITING} on, it saves everything above that in the same tick, however long that takes: a reset that
 * gave back 1,350 chunks at once stalled a server for 1,573 ms.
 *
 * <p><b>What it does with this.</b> It takes up no more than there is room for, so there is never anything above. The
 * rest waits where it is, still loaded, and costs nothing if somebody wants it back. And every tick saves a small share
 * of all that waits, late or not, so that it goes on shrinking on a server that never catches up.
 */
public final class ChunkUnloadPace {

    /** The most chunks the engine leaves waiting to be saved. */
    public static final int MOST_WAITING = 2_000;

    /** A late tick saves one in this many of the chunks that wait. A chunk takes 0.4 ms, on a slow machine 1 ms. */
    private static final int LATE_TICKS_TO_SAVE_ALL = 200;

    private ChunkUnloadPace() {
    }

    /**
     * How many of the queued saves are for chunks that somebody wanted back before their turn came. Such a save does
     * nothing, but it stays in the queue till then, and the engine counts it against its limit like any other.
     *
     * @param saves how many saves are queued
     * @param chunks how many chunks wait for one
     * @return how many
     */
    public static int forChunksTakenBack(int saves, int chunks) {
        return Math.max(0, saves - chunks);
    }

    /**
     * How many more chunks may be queued to be saved this tick.
     *
     * @param waiting how many are queued already
     * @return how many more
     */
    public static int room(int waiting) {
        return Math.max(0, MOST_WAITING - waiting);
    }

    /**
     * How many queued chunks are saved this tick even if it has no time left.
     *
     * @param waiting how many are queued to be saved
     * @param held how many more nobody holds, which are not queued yet
     * @return how many
     */
    public static int savedWhateverTheTime(int waiting, int held) {
        int share = (waiting + held + LATE_TICKS_TO_SAVE_ALL - 1) / LATE_TICKS_TO_SAVE_ALL;
        return Math.min(waiting, share);
    }
}
