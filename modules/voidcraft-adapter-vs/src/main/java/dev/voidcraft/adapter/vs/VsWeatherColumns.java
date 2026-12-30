package dev.voidcraft.adapter.vs;

import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * A ship's chunk ticking never waits for a chunk of the world (the Cosco crash, 2026-12-30).
 *
 * <p>Valkyrien Skies' snow and ice check ({@code feature/world_weather/MixinServerLevel.occlude}) runs whenever a
 * ticking chunk of a ship picks its weather block, one chunk in sixteen each tick (about 35 a tick for the Cosco's 561
 * ticking chunks). It reads the height of the world column under that block. Vanilla's {@code Level.getHeight} asks
 * {@code hasChunk} first, and on a server that is {@code ServerChunkCache.hasChunk}: a chunk with a ticket to be whole,
 * whether it has loaded or not. So when the column falls in a chunk that has a ticket and is still loading, which is
 * every chunk new under her (her physics residency tickets them the tick she reaches them,
 * {@code VsShipAdapter.keepPhysicsResident}), {@code getChunk} waits for it on the server thread. On a busy machine
 * that took seconds a time, one after another, until the watchdog ended the server.
 *
 * <p>While the weather check of a {@code tickChunk} runs, a column whose chunk is not loaded <em>now</em> answers as if
 * the world covered the ship there: Valkyrien Skies then returns its own "nothing happens here" position, so no snow
 * falls and no ice forms on that block this time. A loaded column is read as before, and the ticked chunk's own column
 * is always loaded. Nothing is skipped that would have happened: the only other answer would have been made by waiting.
 *
 * <p>Server thread only: {@link #enter()} records the thread, and the height guard acts only on that thread.
 */
public final class VsWeatherColumns {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/weather");

    /** At most one line a minute says how many reads were answered without waiting. */
    private static final long REPORT_NANOS = 60_000_000_000L;

    /** The thread inside a {@code tickChunk}'s weather read, or null. */
    private static Thread reading;
    private static long covered;
    private static long reported;
    private static long lastReport = Long.MIN_VALUE;

    private VsWeatherColumns() {
    }

    /**
     * Marks this thread as inside a weather read.
     *
     * @return the thread marked before, for {@link #exit}
     */
    public static Thread enter() {
        Thread before = reading;
        reading = Thread.currentThread();
        return before;
    }

    /**
     * Ends a weather read.
     *
     * @param before what {@link #enter()} returned
     */
    public static void exit(Thread before) {
        reading = before;
    }

    /** @return whether this thread is inside a weather read */
    public static boolean reading() {
        return reading == Thread.currentThread();
    }

    /**
     * The height a weather read is answered with for a column whose chunk is not loaded: the top of the world, so the
     * column counts as covered. Counted, and told at most once a minute.
     *
     * @param maxBuildHeight the world's build limit
     * @param x the column, block x
     * @param z the column, block z
     * @return {@code maxBuildHeight}
     */
    public static int covered(int maxBuildHeight, int x, int z) {
        covered++;
        long now = System.nanoTime();
        if (lastReport == Long.MIN_VALUE || now - lastReport >= REPORT_NANOS) {
            LOGGER.info(String.format(Locale.ROOT, "WEATHER-COLUMNS %d read(s) of a world column under a ship whose"
                    + " chunk was still loading answered covered instead of waiting for it (last at %d, %d); %d in all",
                    covered - reported, x, z, covered));
            reported = covered;
            lastReport = now;
        }
        return maxBuildHeight;
    }

    /** @return how many reads have been answered without waiting since the server started */
    public static long coveredReads() {
        return covered;
    }

    /** The world border vanilla's {@code getHeight} answers without a chunk beyond. */
    public static boolean insideTheWorld(int x, int z) {
        return x >= -30_000_000 && z >= -30_000_000 && x < 30_000_000 && z < 30_000_000;
    }
}
