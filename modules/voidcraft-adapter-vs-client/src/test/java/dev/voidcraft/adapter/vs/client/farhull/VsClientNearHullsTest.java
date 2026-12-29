package dev.voidcraft.adapter.vs.client.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: how much of a ship the client has, which decides when the engine takes her over from the far hull.
 *
 * <p>Red without {@link VsClientNearHulls#share}: the handover would happen at the first chunk, and a capital hull
 * would be drawn with holes; red without the stride a Cosco's box would be walked column by column every tick.
 */
class VsClientNearHullsTest {

    @Test
    void theShareCountsHeldColumns() {
        assertEquals(1.0, VsClientNearHulls.share(0, 3, 0, 3, (x, z) -> true));
        assertEquals(0.0, VsClientNearHulls.share(0, 3, 0, 3, (x, z) -> false));
        assertEquals(0.5, VsClientNearHulls.share(0, 3, 0, 3, (x, z) -> x < 2));
    }

    @Test
    void aLargeBoxIsSampledWithinItsBound() {
        AtomicInteger looks = new AtomicInteger();
        double share = VsClientNearHulls.share(-200, 200, -200, 200, (x, z) -> {
            looks.incrementAndGet();
            return z < 0;
        });
        assertTrue(looks.get() <= VsClientNearHulls.MAX_COLUMNS * 1.1, "bounded: " + looks.get());
        assertEquals(0.5, share, 0.02);
    }
}
