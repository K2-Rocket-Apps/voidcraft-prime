package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR-0187 (the master plan's B10): where a chaser comes out in the bubble she breaks into. BEHIND, ABOVE or BELOW,
 * 400 m off the bubble's hulls, in the group's own frame (metres to the leader's right, up and back from her anchor),
 * side by side with the guests already on that side, never moving one of them.
 */
class BubbleSlotsTest {

    private static final double EPSILON = 1e-9;

    @Test
    void fourHundredMetresOffTheHull() {
        BubbleSlots.Box host = BubbleSlots.Box.of(30);
        BubbleSlots.Slot behind = BubbleSlots.place(BubbleSlots.Side.BEHIND, host, List.of(), 25);
        assertEquals(30 + 400 + 25, behind.back(), EPSILON, "hull to hull, 400 m");
        assertEquals(0, behind.right(), EPSILON);
        assertEquals(0, behind.up(), EPSILON);
        assertEquals(0, behind.rank());
        assertEquals(BubbleSlots.Side.BEHIND, behind.side());
    }

    @Test
    void aboveAndBelowAreOnTheHostsUpAxis() {
        BubbleSlots.Box host = BubbleSlots.Box.of(30);
        BubbleSlots.Slot above = BubbleSlots.place(BubbleSlots.Side.ABOVE, host, List.of(), 25);
        assertEquals(455, above.up(), EPSILON);
        assertEquals(0, above.right(), EPSILON);
        assertEquals(0, above.back(), EPSILON);
        BubbleSlots.Slot below = BubbleSlots.place(BubbleSlots.Side.BELOW, host, List.of(), 25);
        assertEquals(-455, below.up(), EPSILON);
        assertEquals(0, below.right(), EPSILON);
        assertEquals(0, below.back(), EPSILON);
    }

    /** The bubble's ships are all its hulls: a guest comes out 400 m off the formation, never on a mate. */
    @Test
    void aFormationPushesTheRowOut() {
        BubbleSlots.Box formation = BubbleSlots.Box.of(30).with(40, 5, 100, 20);
        BubbleSlots.Slot behind = BubbleSlots.place(BubbleSlots.Side.BEHIND, formation, List.of(), 25);
        assertEquals(120 + 400 + 25, behind.back(), EPSILON);
        assertEquals((-30 + 60) / 2.0, behind.right(), EPSILON, "on the bubble's middle, not the leader's");
        assertEquals((-30 + 30) / 2.0, behind.up(), EPSILON);
    }

    /**
     * Two break-in groups, three then two, on one side: every guest keeps her place as the others come, and no two
     * hulls, nor a guest and the bubble's own, come nearer than their sizes and 50 m.
     */
    @Test
    void twoGroupsOnOneSideNeverOverlap() {
        BubbleSlots.Box host = BubbleSlots.Box.of(30);
        double[] radii = {25, 60, 18, 40, 33};
        List<BubbleSlots.Placed> placed = new ArrayList<>();
        List<BubbleSlots.Slot> slots = new ArrayList<>();
        for (int i = 0; i < radii.length; i++) {
            BubbleSlots.Slot slot = BubbleSlots.place(BubbleSlots.Side.BEHIND, host, placed, radii[i]);
            assertEquals(i, slot.rank(), "her rank on that side");
            slots.add(slot);
            placed.add(slot.placed(radii[i]));
        }
        for (int i = 0; i < slots.size(); i++) {
            BubbleSlots.Slot a = slots.get(i);
            assertTrue(a.back() - radii[i] >= 30 + 400 - EPSILON, "400 m off the host's hull");
            for (int j = i + 1; j < slots.size(); j++) {
                BubbleSlots.Slot b = slots.get(j);
                double d = Math.sqrt(Math.pow(a.right() - b.right(), 2) + Math.pow(a.up() - b.up(), 2)
                        + Math.pow(a.back() - b.back(), 2));
                assertTrue(d >= radii[i] + radii[j] + BubbleSlots.ROW_GAP_METRES - EPSILON, i + " and " + j + ": " + d);
            }
        }
        // Each one beside the row so far, the nearest free place to the middle: right before left on a tie.
        assertEquals(0, slots.get(0).right(), EPSILON);
        assertEquals(25 + 50 + 60, slots.get(1).right(), EPSILON);
        assertEquals(-(25 + 50 + 18), slots.get(2).right(), EPSILON);
    }

    /** A guest that left leaves her place free; the next one takes the middle again, and nobody else moves. */
    @Test
    void aPlaceLeftFreeIsTakenAgain() {
        BubbleSlots.Box host = BubbleSlots.Box.of(30);
        List<BubbleSlots.Placed> others = List.of(new BubbleSlots.Placed(BubbleSlots.Side.BEHIND, 200, 40),
                new BubbleSlots.Placed(BubbleSlots.Side.ABOVE, 0, 40));
        BubbleSlots.Slot slot = BubbleSlots.place(BubbleSlots.Side.BEHIND, host, others, 25);
        assertEquals(0, slot.right(), EPSILON, "the middle is free on her side");
        assertEquals(1, slot.rank(), "one other on her side");
    }

    @Test
    void sizesAreReal() {
        assertThrows(IllegalArgumentException.class, () -> BubbleSlots.Box.of(0));
        assertThrows(IllegalArgumentException.class, () -> BubbleSlots.Box.of(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> BubbleSlots.place(BubbleSlots.Side.BEHIND,
                BubbleSlots.Box.of(30), List.of(), -1));
    }
}
