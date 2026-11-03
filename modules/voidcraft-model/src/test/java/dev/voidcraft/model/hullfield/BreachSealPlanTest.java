package dev.voidcraft.model.hullfield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0148 D3 as amended 2026-11-03: a breach field fills the fewest cells that hold the air in first. */
class BreachSealPlanTest {

    /**
     * A hull whose outer face is x = 0 (space at x &lt; 0) and whose room starts at x = {@code roomAt}: everything in
     * between that is not part of the hole is hull.
     */
    private static Function<BlockCell, BreachSealPlan.Neighbour> hull(int roomAt) {
        return cell -> cell.x() < 0 ? BreachSealPlan.Neighbour.SPACE
                : cell.x() >= roomAt ? BreachSealPlan.Neighbour.ROOM : BreachSealPlan.Neighbour.CLOSED;
    }

    private static void assertSeparates(List<BlockCell> hole, BreachSealPlan plan,
            Function<BlockCell, BreachSealPlan.Neighbour> around) {
        // No face path through the hole's unsealed cells from a cell touching space to one touching a room.
        Set<BlockCell> open = new HashSet<>(hole);
        open.removeAll(plan.seal());
        Set<BlockCell> reached = new HashSet<>();
        List<BlockCell> frontier = new ArrayList<>();
        for (BlockCell cell : open) {
            if (touches(cell, hole, around, BreachSealPlan.Neighbour.SPACE)) {
                reached.add(cell);
                frontier.add(cell);
            }
        }
        while (!frontier.isEmpty()) {
            BlockCell cell = frontier.remove(frontier.size() - 1);
            assertTrue(!touches(cell, hole, around, BreachSealPlan.Neighbour.ROOM), "space reaches the room at "
                    + cell + " past the seal " + plan.seal());
            for (int[] f : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
                BlockCell next = cell.offset(f[0], f[1], f[2]);
                if (open.contains(next) && reached.add(next)) {
                    frontier.add(next);
                }
            }
        }
    }

    private static boolean touches(BlockCell cell, List<BlockCell> hole,
            Function<BlockCell, BreachSealPlan.Neighbour> around, BreachSealPlan.Neighbour kind) {
        for (int[] f : new int[][] {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}) {
            BlockCell next = cell.offset(f[0], f[1], f[2]);
            if (!hole.contains(next) && around.apply(next) == kind) {
                return true;
            }
        }
        return false;
    }

    @Test
    @DisplayName("a hole through a one-block wall: every cell is the seal")
    void throughOneWall() {
        List<BlockCell> hole = List.of(new BlockCell(0, 0, 0), new BlockCell(0, 1, 0), new BlockCell(0, 0, 1));
        BreachSealPlan plan = BreachSealPlan.of(hole, hull(1));
        assertEquals(Set.copyOf(hole), Set.copyOf(plan.seal()));
        assertTrue(plan.fill().isEmpty());
    }

    @Test
    @DisplayName("a crater wide at the surface and narrow at the room: only the throat is the seal")
    void craterWithANarrowThroat() {
        // A 3x3 bowl at x = 0..1 over a one-cell throat at x = 2, into a room from x = 3.
        List<BlockCell> hole = new ArrayList<>();
        for (int x = 0; x <= 1; x++) {
            for (int y = -1; y <= 1; y++) {
                for (int z = -1; z <= 1; z++) {
                    hole.add(new BlockCell(x, y, z));
                }
            }
        }
        BlockCell throat = new BlockCell(2, 0, 0);
        hole.add(throat);
        BreachSealPlan plan = BreachSealPlan.of(hole, hull(3));
        // The throat and the bowl cell feeding it are both one-cell cuts; the one nearer space is taken.
        assertEquals(List.of(new BlockCell(1, 0, 0)), plan.seal(), "the fewest cells that hold the air in");
        assertEquals(hole.size() - 1, plan.fill().size(), "the rest is patched after");
        assertEquals(throat, plan.fill().get(0), "nearest the seal first");
        assertSeparates(hole, plan, hull(3));
    }

    @Test
    @DisplayName("a straight tunnel through a thick hull: one layer, the one nearest space")
    void tunnelThroughAThickHull() {
        // A 2x2 tunnel four plates deep: every layer is a cut of four; the outer one is taken.
        List<BlockCell> hole = new ArrayList<>();
        for (int x = 0; x < 4; x++) {
            for (int y = 0; y < 2; y++) {
                for (int z = 0; z < 2; z++) {
                    hole.add(new BlockCell(x, y, z));
                }
            }
        }
        BreachSealPlan plan = BreachSealPlan.of(hole, hull(4));
        assertEquals(4, plan.seal().size());
        assertTrue(plan.seal().stream().allMatch(cell -> cell.x() == 0), "at her outer face: " + plan.seal());
        assertEquals(12, plan.fill().size());
        assertSeparates(hole, plan, hull(4));
        assertEquals(8, plan.cells(8).size(), "a field limit takes the seal and the nearest fill");
        assertTrue(plan.cells(8).containsAll(plan.seal()));
        assertTrue(plan.cells(8).subList(4, 8).stream().allMatch(cell -> cell.x() == 1));
    }

    @Test
    @DisplayName("a crater that reached no room has nothing to hold in: all of it is fill")
    void aCraterIsAllFill() {
        List<BlockCell> hole = List.of(new BlockCell(0, 0, 0), new BlockCell(1, 0, 0));
        BreachSealPlan plan = BreachSealPlan.of(hole, hull(5));
        assertTrue(plan.seal().isEmpty());
        assertEquals(Set.copyOf(hole), Set.copyOf(plan.fill()));
    }

    @Test
    @DisplayName("an L-shaped wound: the seal still parts space from the room, and seal and fill are the hole")
    void anIrregularWound() {
        List<BlockCell> hole = new ArrayList<>();
        for (int x = 0; x < 3; x++) {
            hole.add(new BlockCell(x, 0, 0));
        }
        for (int y = 1; y < 4; y++) {
            hole.add(new BlockCell(0, y, 0));
            hole.add(new BlockCell(1, y, 0));
        }
        BreachSealPlan plan = BreachSealPlan.of(hole, hull(3));
        assertSeparates(hole, plan, hull(3));
        Set<BlockCell> all = new HashSet<>(plan.seal());
        all.addAll(plan.fill());
        assertEquals(Set.copyOf(hole), all);
        assertEquals(hole.size(), plan.seal().size() + plan.fill().size(), "each cell once");
        assertEquals(1, plan.seal().size(), "only (2,0,0) touches the room: " + plan.seal());
    }
}
