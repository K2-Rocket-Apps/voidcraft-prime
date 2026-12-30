package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** What holds them all is her own at first, the Movie's in the end, and never smaller than those in it. */
class ChaseWallTest {

    private static final double[] SHIP = {26, 14, 64};

    @Test
    void itGrowsFromHersToTheirs() {
        double[] own = {20, 15, 45};
        double[] shared = {60, 50, 90};
        assertArrayEquals(own, ChaseWall.bubble(own, shared, 0, new double[] {1, 1, 1}, List.of()), 1e-9);
        assertArrayEquals(shared, ChaseWall.bubble(own, shared, 1, new double[] {1, 1, 1}, List.of()), 1e-9);
        assertEquals(30, ChaseWall.round(30, 50, 0, List.of()), 1e-9);
        assertEquals(50, ChaseWall.round(30, 50, 1, List.of()), 1e-9);
    }

    @Test
    void itIsNeverSmallerThanHerOwn() {
        assertArrayEquals(new double[] {20, 15, 45}, ChaseWall.bubble(new double[] {20, 15, 45},
                new double[] {5, 5, 5}, 1, new double[] {1, 1, 1}, List.of()), 1e-9);
    }

    @Test
    void nobodySticksOutOfIt() {
        ChaseWall.Held far = new ChaseWall.Held(new double[] {70, -20, -90}, SHIP, 1);
        double[] r = ChaseWall.bubble(new double[] {20, 15, 45}, new double[] {40, 30, 60}, 1, SHIP, List.of(far));
        double x = (70 + 13) / r[0];
        double y = (20 + 7) / r[1];
        double z = (90 + 32) / r[2];
        assertTrue(x * x + y * y + z * z < 1, "her farthest corner is inside");
        assertTrue(ChaseWall.round(20, 30, 1, List.of(far)) > Math.hypot(83, 27));
    }

    @Test
    void oneNotYetHeldDoesNotStretchIt() {
        ChaseWall.Held coming = new ChaseWall.Held(new double[] {500, 0, -900}, SHIP, 0);
        double[] r = {60, 50, 90};
        assertArrayEquals(r, ChaseWall.bubble(r, r, 1, SHIP, List.of(coming)), 1e-9);
        assertEquals(50, ChaseWall.round(50, 50, 1, List.of(coming)), 1e-9);
    }
}
