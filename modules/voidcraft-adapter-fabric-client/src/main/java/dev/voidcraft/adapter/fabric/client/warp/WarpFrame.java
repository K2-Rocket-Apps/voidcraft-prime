package dev.voidcraft.adapter.fabric.client.warp;

import dev.voidcraft.client.warp.FrameClock;

/**
 * The time each picture is drawn for ({@link FrameClock}): begun once a frame, before Valkyrien Skies places the ships,
 * and read by the hulls, the light round them and the camera alike. Render thread only.
 */
public final class WarpFrame {

    private static final FrameClock CLOCK = new FrameClock(System::nanoTime);

    private WarpFrame() {
    }

    /** The next picture begins. */
    public static void begin() {
        CLOCK.begin();
    }

    /** @return the time it is drawn for, on {@link System#nanoTime()}'s clock */
    public static long now() {
        return CLOCK.now();
    }
}
