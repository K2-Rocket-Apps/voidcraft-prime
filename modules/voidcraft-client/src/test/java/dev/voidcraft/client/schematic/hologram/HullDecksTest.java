package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The decks the cutaway can stop at (ADR-0084), found from the blocks alone. */
class HullDecksTest {

    @Test
    @DisplayName("a hull decked every five blocks is cut just under each floor above")
    void deckedHull() {
        // A 40-block box, walled, with a floor every five layers from 0 and rooms' walls between.
        HullVoxels voxels = HullFixtures.voxels(HullFixtures.box(0, 0, 0, 39, 30, 39), (x, y, z) -> {
            boolean wall = x == 0 || z == 0 || x == 39 || z == 39 || x == 20;
            return y % 5 == 0 || wall ? HullFixtures.HULL : 0;
        });
        HullDecks decks = HullDecks.of(voxels.layerCounts());
        assertArrayEquals(new int[] {0, 5, 10, 15, 20, 25, 30}, decks.floors());
        assertEquals(4.99, decks.cutAbove(0, 31), 1.0e-9, "deck 0 shows up to just under deck 1's floor");
        assertEquals(31.0, decks.cutAbove(6, 31), 1.0e-9, "the top deck is cut a room above it, within the hull");
        assertEquals(1, decks.number(6), "the top deck is deck 1, as the crew counts");
        assertEquals(7, decks.number(0));
    }

    @Test
    @DisplayName("a double-thick floor is one deck, at its upper layer; the widest floor is the one opened")
    void doubleFloorsAndTheWidest() {
        long[] layers = {400, 400, 60, 60, 60, 60, 900, 60, 60, 60, 60, 300};
        HullDecks decks = HullDecks.of(layers);
        assertArrayEquals(new int[] {1, 6, 11}, decks.floors());
        assertEquals(1, decks.widest(), "the floor of 900 blocks");
    }

    @Test
    @DisplayName("a solid block, or nothing, offers no decks")
    void noDecks() {
        long[] solid = new long[20];
        java.util.Arrays.fill(solid, 400);
        HullDecks decks = HullDecks.of(solid);
        assertTrue(decks.count() <= 2, "a solid hull has no floors between rooms: " + decks);
        assertEquals(0, HullDecks.of(new long[8]).count());
        assertEquals(-1, HullDecks.NONE.widest());
    }
}
