package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.model.warp.ChaseBerths;

/**
 * When the Warp camera tells a crew that has broken into another ship's bubble that their Helm answers again
 * (ADR-0187 D13: a guest is led for {@link ChaseBerths#LED_TICKS} after her tear, and flies from then on). The view
 * only watches and holds every flight key, so without a word a pilot would sit in it and think her still held.
 *
 * <p>Pure; the render thread's.
 */
final class WarpHelmPrompt {

    /** Her join settles on the server a moment after the tear is seen here, nanoseconds. */
    static final long SETTLES = 500_000_000L;
    /** How long it stays up, nanoseconds. */
    static final long READ = 10_000_000_000L;

    private boolean torn;
    private long freeAt;

    /** @param tearAt when she tore through the wall, by the client's clock, nanoseconds */
    void torn(long tearAt) {
        torn = true;
        freeAt = tearAt + ChaseBerths.LED_TICKS * 50_000_000L + SETTLES;
    }

    /** The trip is over, or she never broke in. */
    void over() {
        torn = false;
    }

    /** @return whether she is through and flies herself */
    boolean free(long now) {
        return torn && now >= freeAt;
    }

    /** @return whether that is still news */
    boolean news(long now) {
        return free(now) && now - freeAt < READ;
    }
}
