package dev.voidcraft.client.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.collision.CollisionScrapeLoops.StopCause;
import dev.voidcraft.client.collision.CollisionScrapeLoops.Touch;
import dev.voidcraft.client.collision.CollisionVoiceGate.Key;
import org.junit.jupiter.api.Test;

/** Issue #684: every scrape loop has a stop it cannot miss. */
final class CollisionScrapeLoopsTest {

    private static final Key A = new Key(1, 1, 1);
    private static final Key B = new Key(1, 1, 2);
    private static final Key C = new Key(2, 1, 3);

    @Test
    void aLoopStopsWhenTheScrapeEventsStop() {
        CollisionScrapeLoops loops = new CollisionScrapeLoops();
        assertEquals(Touch.STARTED, loops.touch(A, 0, 1f, 0.5f));
        assertEquals(Touch.KEPT, loops.touch(A, 10, 1f, 0.5f));
        assertTrue(loops.advance(10 + CollisionScrapeLoops.IDLE_TICKS - 1).isEmpty());
        var stops = loops.advance(10 + CollisionScrapeLoops.IDLE_TICKS);
        assertEquals(1, stops.size());
        assertEquals(StopCause.IDLE, stops.get(0).cause());
        assertTrue(loops.playing().isEmpty());
    }

    @Test
    void aQuieterScrapeReplacesThePreviousLevel() {
        CollisionScrapeLoops loops = new CollisionScrapeLoops();
        loops.touch(A, 1, 1f, 0.7f);
        loops.touch(A, 2, 1f, 0.2f);
        assertEquals(0.2f, loops.playing().get(A).volume());
    }

    @Test
    void aLoopKeptAliveForeverStillEnds() {
        CollisionScrapeLoops loops = new CollisionScrapeLoops();
        loops.touch(A, 0, 1f, 0.5f);
        StopCause cause = null;
        for (long tick = 1; tick <= CollisionScrapeLoops.MAX_TICKS && cause == null; tick++) {
            loops.touch(A, tick, 1f, 0.5f);
            for (var stop : loops.advance(tick)) {
                cause = stop.cause();
            }
        }
        assertEquals(StopCause.LIFETIME, cause);
    }

    @Test
    void loopsAreCappedAndStopWithTheirShipOrTheConnection() {
        CollisionScrapeLoops loops = new CollisionScrapeLoops();
        assertEquals(Touch.STARTED, loops.touch(A, 0, 1f, 0.5f));
        assertEquals(Touch.STARTED, loops.touch(C, 0, 1f, 0.5f));
        assertEquals(Touch.FULL, loops.touch(B, 0, 1f, 0.5f));
        var gone = loops.shipGone(2, 3);
        assertEquals(1, gone.size());
        assertEquals(StopCause.SHIP_GONE, gone.get(0).cause());
        assertEquals(Touch.STARTED, loops.touch(B, 4, 1f, 0.5f));
        assertEquals(2, loops.reset().size());
        assertTrue(loops.playing().isEmpty());
        assertTrue(loops.describe().contains("refused=1"), loops.describe());
    }
}
