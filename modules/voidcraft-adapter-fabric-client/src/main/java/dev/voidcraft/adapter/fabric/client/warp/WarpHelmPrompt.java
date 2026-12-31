package dev.voidcraft.adapter.fabric.client.warp;

import java.util.OptionalLong;

/**
 * When the Warp camera tells a crew that has broken into another ship's bubble that their Helm answers again
 * (ADR-0187 D13 and D19: the server leads a guest in after her tear and says when it lets her go). The view only
 * watches and holds every flight key, so without a word a pilot would sit in it and think her still held.
 */
final class WarpHelmPrompt {

    /** How long it stays up once it is news, nanoseconds. */
    static final long READ = 10_000_000_000L;
    /** How long it stays up for a pilot who opens the view later, as its other keys do, nanoseconds. */
    static final long OPENED = 8_000_000_000L;

    private WarpHelmPrompt() {
    }

    /**
     * @param free when the server let her go ({@link WarpHelmFree#since}), empty while she is led or never broke in
     * @param opened when the view was opened
     * @param now the clock both are read by, nanoseconds
     * @return whether it is said now
     */
    static boolean shown(OptionalLong free, long opened, long now) {
        return free.isPresent() && (now - free.getAsLong() < READ || now - opened <= OPENED);
    }
}
