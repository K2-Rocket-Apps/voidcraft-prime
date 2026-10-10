package dev.voidcraft.domain.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.ActivationPolicy;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KeepOutTest {

    @Test
    @DisplayName("a hundred players far from a job's box cost it nothing: it is handed no occupancy at all, and one "
            + "near it is handed only the cubes that overlap it (review m8)")
    void onlyTheCubesNearTheJobMatter() {
        List<WorldPoint> players = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            players.add(new WorldPoint(10_000.5 + i * 100, 100.5, 0.5));
        }
        KeepOut keepOut = KeepOut.of(players, List.of());
        assertSame(BudgetedPlacer.Occupancy.NONE, keepOut.within(-20, 80, -20, 20, 120, 20));

        players.add(new WorldPoint(5.5, 100.5, 5.5));
        BudgetedPlacer.Occupancy near = KeepOut.of(players, List.of()).within(-20, 80, -20, 20, 120, 20);
        int reach = ActivationPolicy.PLAYER_KEEP_OUT_METRES;
        assertTrue(near.occupied(5, 100, 5));
        assertTrue(near.occupied(5 + reach, 100 - reach, 5 + reach));
        assertFalse(near.occupied(5 + reach + 1, 100, 5));
        assertFalse(near.occupied(10_000, 100, 0), "a far player's cube is not this job's business");
        assertTrue(near.anyWithin(0, 90, 0, 8, 110, 8));
        assertFalse(near.anyWithin(-20, 90, -20, -10, 110, -10));
    }

    @Test
    @DisplayName("the keep-out is a player's 3 blocks and a hull's 64, in blocks and not by the name of a constant: "
            + "40 for the largest ship the server cannot measure and 24 for a second at 24 m/s (review m-i)")
    void theValuesArePinned() {
        BudgetedPlacer.Occupancy player = KeepOut.of(List.of(new WorldPoint(0.5, 100.5, 0.5)), List.of())
                .within(-100, 0, -100, 100, 200, 100);
        assertTrue(player.occupied(3, 100, 0));
        assertFalse(player.occupied(4, 100, 0));
        assertTrue(player.occupied(-3, 100, 0));
        assertFalse(player.occupied(-4, 100, 0));

        // The ship pass reads a hull's anchor once a second (20 ticks), and a hull moves up to 24 m/s: the anchor the
        // keep-out has is up to 24 m behind the hull, whose extent from its anchor is assumed to be 40 m. A cell 64 m
        // from the stale anchor in the direction of travel can be inside the hull; 65 is beyond anything assumed.
        int halfExtent = 40;
        int metresPerSecond = 24;
        int staleTicks = 20;
        int ticksPerSecond = 20;
        int reach = halfExtent + metresPerSecond * staleTicks / ticksPerSecond;
        assertEquals(64, reach);
        BudgetedPlacer.Occupancy hull = KeepOut.of(List.of(), List.of(new WorldPoint(0.5, 100.5, 0.5)))
                .within(-100, 0, -100, 100, 200, 100);
        assertTrue(hull.occupied(reach, 100, 0), "the far end of a hull that has moved a second since it was read");
        assertTrue(hull.occupied(-reach, 100, 0));
        assertTrue(hull.occupied(0, 100 + reach, 0));
        assertTrue(hull.occupied(0, 100, reach));
        assertFalse(hull.occupied(reach + 1, 100, 0), "and no further, or a docked ship holds more than it must");
    }

    @Test
    @DisplayName("a hull's cube is larger than a player's, and is found the same way")
    void aHullIsBigger() {
        KeepOut keepOut = KeepOut.of(List.of(), List.of(new WorldPoint(0.5, 100.5, 0.5)));
        BudgetedPlacer.Occupancy hull = keepOut.within(-100, 0, -100, 100, 200, 100);
        assertTrue(hull.occupied(ActivationPolicy.HULL_KEEP_OUT_METRES, 100, 0));
        assertFalse(hull.occupied(ActivationPolicy.HULL_KEEP_OUT_METRES + 1, 100, 0));
    }
}
