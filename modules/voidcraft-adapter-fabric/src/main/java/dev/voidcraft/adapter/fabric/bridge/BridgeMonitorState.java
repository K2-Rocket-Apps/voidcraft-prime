package dev.voidcraft.adapter.fabric.bridge;

import java.util.Arrays;

/** A bounded, public instrument snapshot for one physical console face. */
final class BridgeMonitorState {

    static final int MIN_SEND_INTERVAL_TICKS = 20;
    static final int HEARTBEAT_TICKS = 100;

    private final int[] words = new int[BridgeMonitorWords.SIZE];
    private long lastSentTick = Long.MIN_VALUE;
    private long lastUpdateTick;
    private boolean dirty;

    int[] copy() {
        return words.clone();
    }

    long lastUpdateTick() {
        return lastUpdateTick;
    }

    /** The source is a server-owned, role-whitelisted snapshot. */
    void observe(int[] source, long tick) {
        if (source.length != words.length) {
            throw new IllegalArgumentException("station monitor requires exactly 13 words");
        }
        if (!Arrays.equals(words, source)) {
            System.arraycopy(source, 0, words, 0, words.length);
            dirty = true;
        }
        lastUpdateTick = tick;
    }

    /** True for the first value, a changed value after twenty ticks, or a hundred-tick heartbeat. */
    boolean shouldSend(long tick) {
        if (lastSentTick == Long.MIN_VALUE) {
            return true;
        }
        long elapsed = tick - lastSentTick;
        return elapsed >= MIN_SEND_INTERVAL_TICKS && (dirty || elapsed >= HEARTBEAT_TICKS);
    }

    void sent(long tick) {
        lastSentTick = tick;
        dirty = false;
    }

    /** On the client a malformed or missing packet clears every prior value. */
    void accept(int[] incoming, long tick) {
        Arrays.fill(words, 0);
        if (incoming != null && incoming.length == words.length) {
            System.arraycopy(incoming, 0, words, 0, words.length);
        }
        lastUpdateTick = tick;
        dirty = false;
    }
}
