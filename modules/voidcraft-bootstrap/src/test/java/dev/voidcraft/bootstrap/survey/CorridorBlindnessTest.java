package dev.voidcraft.bootstrap.survey;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.warp.BubbleFlight;
import dev.voidcraft.bootstrap.warp.WarpRuntime;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The master plan's rule (part 3): the warp corridor stays blind to every sensor, except between ships in one
 * bubble. ADR-0184 D7 made the corridor blind; ADR-0187 lets bubble mates sense and fight each other. A bubble is
 * one corridor slot: its host, his guests out to {@link BubbleFlight#EDGE_METRES} and his formation.
 */
class CorridorBlindnessTest {

    private static WorldPoint slot(int column, int row, double dx, double dz) {
        return new WorldPoint(WarpRuntime.CORRIDOR_X + column * WarpRuntime.SLOT_SPACING + dx, WarpRuntime.CORRIDOR_Y,
                WarpRuntime.CORRIDOR_Z + row * WarpRuntime.SLOT_SPACING + dz);
    }

    @Test
    @DisplayName("bubble mates in one slot see each other, out to the bubble's edge and past it on both sides")
    void bubbleMatesSeeEachOther() {
        WorldPoint host = slot(3, 2, 0, 0);
        assertFalse(CorridorBlindness.separates(host, slot(3, 2, 120, -40)));
        assertFalse(CorridorBlindness.separates(slot(3, 2, -BubbleFlight.EDGE_METRES, 0),
                slot(3, 2, BubbleFlight.EDGE_METRES, 0)), "a guest at either edge");
        assertFalse(CorridorBlindness.separates(slot(0, 0, 0, 0), slot(0, 0, 900, 900)), "the first slot");
        int last = WarpRuntime.SLOTS_PER_ROW - 1;
        assertFalse(CorridorBlindness.separates(slot(last, last, 0, 0), slot(last, last, -700, 300)), "the last");
    }

    @Test
    @DisplayName("two bubbles are blind to each other, and the corridor and normal space are blind both ways")
    void everythingElseIsBlind() {
        assertTrue(CorridorBlindness.separates(slot(3, 2, 0, 0), slot(4, 2, 0, 0)), "the next slot along");
        assertTrue(CorridorBlindness.separates(slot(3, 2, 0, 0), slot(3, 3, 0, 0)), "the next row");
        WorldPoint outside = new WorldPoint(WarpRuntime.CORRIDOR_X - 20_000, WarpRuntime.CORRIDOR_Y,
                WarpRuntime.CORRIDOR_Z);
        assertTrue(CorridorBlindness.separates(slot(0, 0, 0, 0), outside), "out of the corridor");
        assertTrue(CorridorBlindness.separates(outside, slot(0, 0, 0, 0)), "into it");
        WorldPoint home = new WorldPoint(0, 128, 0);
        assertFalse(CorridorBlindness.separates(home, new WorldPoint(400, 128, 0)), "normal space is not touched");
    }
}
