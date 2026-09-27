package dev.voidcraft.replication.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CompartmentAggregates;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0061: a compartment's box is measured from published members only, inside a budget, once per version. */
class CompartmentBoundsTest {

    private static final ShipKey SHIP = new ShipKey(1L);
    private static final CompartmentId CORRIDOR = new CompartmentId(1L);
    private static final CompartmentId CABIN = new CompartmentId(2L);

    /** An L-shaped corridor (x 0..9 at z 0, then z 1..5 at x 9) and a 2x2x2 cabin elsewhere. */
    private final Map<BlockCell, CompartmentId> members = new HashMap<>();
    private int probes;

    CompartmentBoundsTest() {
        for (int x = 0; x <= 9; x++) {
            members.put(new BlockCell(x, 1, 0), CORRIDOR);
        }
        for (int z = 1; z <= 5; z++) {
            members.put(new BlockCell(9, 1, z), CORRIDOR);
        }
        for (int x = 20; x <= 21; x++) {
            for (int y = 1; y <= 2; y++) {
                for (int z = 20; z <= 21; z++) {
                    members.put(new BlockCell(x, y, z), CABIN);
                }
            }
        }
    }

    @Test
    @DisplayName("an L-shaped room's box spans both legs; a box room's is itself")
    void boxesSpanEveryMember() {
        Map<CompartmentId, BlockRegion> boxes = CompartmentBounds.measure(view(1L, new BlockCell(0, 1, 0)), 1_000);
        assertEquals(BlockRegion.between(new BlockCell(0, 1, 0), new BlockCell(9, 1, 5)), boxes.get(CORRIDOR));
        assertEquals(BlockRegion.between(new BlockCell(20, 1, 20), new BlockCell(21, 2, 21)), boxes.get(CABIN));
    }

    @Test
    @DisplayName("the walk visits members only: probes grow with the rooms' cells and faces, not the hull around them")
    void probesAreBoundedByMembers() {
        CompartmentBounds.measure(view(1L, new BlockCell(0, 1, 0)), 1_000);
        int cells = members.size();
        assertTrue(probes <= cells * 7, "a walk probes each member and its six faces at most; took " + probes);
    }

    @Test
    @DisplayName("the budget measures the largest rooms first and leaves the rest without a box, never a wrong one")
    void budgetLeavesSmallerRoomsUnmeasured() {
        Map<CompartmentId, BlockRegion> boxes = CompartmentBounds.measure(view(1L, new BlockCell(0, 1, 0)), 15);
        assertTrue(boxes.containsKey(CORRIDOR), "the 15-cell corridor fits the budget");
        assertFalse(boxes.containsKey(CABIN), "the cabin does not, so it has no box");
    }

    @Test
    @DisplayName("an anchor that is not a member of its own compartment yields no box")
    void foreignAnchorYieldsNoBox() {
        Map<CompartmentId, BlockRegion> boxes = CompartmentBounds.measure(view(1L, new BlockCell(50, 50, 50)), 1_000);
        assertFalse(boxes.containsKey(CORRIDOR));
        assertTrue(boxes.containsKey(CABIN));
    }

    @Test
    @DisplayName("a hull is measured once per topology, at most every few seconds, and forgotten when unpublished")
    void measuredOncePerVersionAndRateLimited() {
        CompartmentBounds bounds = new CompartmentBounds();
        CompartmentPublishedView first = view(4L, new BlockCell(0, 1, 0));
        bounds.of(SHIP, first, 100L);
        int measured = probes;
        assertTrue(measured > 0);
        bounds.of(SHIP, first, 101L);
        assertEquals(measured, probes, "an unchanged topology costs no probe at all");
        Map<CompartmentId, BlockRegion> held = bounds.of(SHIP, view(5L, new BlockCell(0, 1, 0)), 110L);
        assertEquals(measured, probes, "a hull under fire is not walked on every projection");
        assertEquals(BlockRegion.between(new BlockCell(0, 1, 0), new BlockCell(9, 1, 5)), held.get(CORRIDOR),
                "between measurements a room keeps the box it was last measured with");
        bounds.of(SHIP, view(5L, new BlockCell(0, 1, 0)), 100L + CompartmentBounds.REMEASURE_TICKS);
        assertTrue(probes > measured, "a changed topology is measured once the interval has passed");
        assertEquals(1, bounds.retained());
        bounds.retain(Set.of());
        assertEquals(0, bounds.retained());
    }

    @Test
    @DisplayName("the same version over a different lookup is a different topology, measured afresh once due")
    void aNewLookupIsANewTopology() {
        CompartmentBounds bounds = new CompartmentBounds();
        bounds.of(SHIP, view(4L, new BlockCell(0, 1, 0)), 0L);
        int measured = probes;
        bounds.of(SHIP, view(4L, new BlockCell(0, 1, 0)), CompartmentBounds.REMEASURE_TICKS);
        assertTrue(probes > measured, "a re-registered hull whose version restarted is not handed the old boxes");
    }

    @Test
    @DisplayName("a hull re-registered inside the throttle is measured at once, not handed the old hull's boxes")
    void aNewLookupIsMeasuredAtOnce() {
        CompartmentBounds bounds = new CompartmentBounds();
        bounds.of(SHIP, view(4L, new BlockCell(0, 1, 0)), 0L);
        int measured = probes;
        bounds.of(SHIP, view(4L, new BlockCell(0, 1, 0)), 1L);
        assertTrue(probes > measured, "one tick later, the same version over a new lookup is walked again");
        bounds.of(SHIP, view(9L, new BlockCell(0, 1, 0)), 2L);
        int climbed = probes;
        bounds.of(SHIP, view(2L, new BlockCell(0, 1, 0)), 3L);
        assertTrue(probes > climbed, "a version that went back is a restart, walked at once");
    }

    private CompartmentPublishedView view(long version, BlockCell corridorAnchor) {
        CompartmentLookup lookup = cell -> {
            probes++;
            return Optional.ofNullable(members.get(cell));
        };
        return new CompartmentPublishedView(SHIP, version, true, false, Map.of(
                CORRIDOR, new CompartmentAggregates(15, 0, false, corridorAnchor),
                CABIN, new CompartmentAggregates(8, 0, false, new BlockCell(21, 2, 21))), Map.of(), lookup);
    }
}
