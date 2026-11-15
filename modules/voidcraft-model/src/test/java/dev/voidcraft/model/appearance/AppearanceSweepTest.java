package dev.voidcraft.model.appearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.appearance.AppearanceSelection.Extents;
import dev.voidcraft.model.appearance.AppearanceSelection.Shape;
import dev.voidcraft.model.appearance.AppearanceSelection.Side;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A big restyle must be spread over ticks within a fixed budget, shared fairly, and stop at its limit. */
class AppearanceSweepTest {

    private static final BlockCell ANCHOR = new BlockCell(0, 70, 0);

    private static AppearanceSelection cube(int radius) {
        return new AppearanceSelection(ANCHOR, Extents.radius(radius, EnumSet.allOf(Side.class)), Shape.BOX);
    }

    @Test
    @DisplayName("each step stays within its cell and change budgets, and the walk resumes where it stopped")
    void stepsAreBounded() {
        AppearanceSweep sweep = new AppearanceSweep(cube(10), 0);
        assertEquals(21 * 21 * 21, sweep.size());
        int ticks = 0;
        while (!sweep.done()) {
            int before = sweep.changed();
            int visited = sweep.step(1_000, 300, (x, y, z) -> CellOutcome.CHANGED);
            assertTrue(visited <= 1_000);
            assertTrue(sweep.changed() - before <= 300);
            ticks++;
        }
        assertEquals(sweep.size(), sweep.changed());
        assertEquals((sweep.size() + 299) / 300, ticks, "the change budget sets the pace when every cell changes");
        assertEquals(1.0, sweep.progress());
    }

    @Test
    @DisplayName("cells that do not change cost only the cell budget")
    void unchangedCellsCostOnlyCells() {
        AppearanceSweep sweep = new AppearanceSweep(cube(5), 0);
        sweep.step(100, 1, (x, y, z) -> CellOutcome.UNSUPPORTED);
        assertEquals(100, sweep.visited());
        assertEquals(100, sweep.count(CellOutcome.UNSUPPORTED));
        assertEquals(0, sweep.changed());
    }

    @Test
    @DisplayName("a limit changes exactly that many blocks, the nearest ones")
    void limitTakesTheNearest() {
        AppearanceSweep sweep = new AppearanceSweep(cube(4), 7);
        List<BlockCell> changed = new ArrayList<>();
        while (!sweep.done()) {
            sweep.step(50, 50, (x, y, z) -> {
                changed.add(new BlockCell(x, y, z));
                return CellOutcome.CHANGED;
            });
        }
        assertEquals(7, changed.size());
        assertEquals(ANCHOR, changed.get(0));
        for (BlockCell cell : changed) {
            int distance = Math.abs(cell.x()) + Math.abs(cell.y() - ANCHOR.y()) + Math.abs(cell.z());
            assertTrue(distance <= 1, "the anchor and its six neighbours come first: " + cell);
        }
    }

    @Test
    @DisplayName("a limit counts only blocks that changed, so skipped cells do not use it up")
    void limitCountsChangesOnly() {
        AppearanceSweep sweep = new AppearanceSweep(cube(3), 5);
        int[] calls = {0};
        while (!sweep.done()) {
            sweep.step(10, 10, (x, y, z) -> (calls[0]++ % 2 == 0) ? CellOutcome.FILTERED : CellOutcome.CHANGED);
        }
        assertEquals(5, sweep.changed());
        assertEquals(5, sweep.count(CellOutcome.FILTERED));
    }

    @Test
    @DisplayName("two players' sweeps share one server budget a tick, and both make progress")
    void schedulerSharesTheBudget() {
        var scheduler = new AppearanceSweepScheduler<String>(1_000, 400);
        assertTrue(scheduler.submit("a", new AppearanceSweep(cube(10), 0)));
        assertTrue(scheduler.submit("b", new AppearanceSweep(cube(10), 0)));
        assertFalse(scheduler.submit("a", new AppearanceSweep(cube(1), 0)), "one sweep per player");
        Map<String, Integer> perTick = new HashMap<>();
        Map<String, AppearanceSweep> finished = new HashMap<>();
        int ticks = 0;
        while (scheduler.pending() > 0) {
            perTick.clear();
            scheduler.tick(owner -> (x, y, z) -> {
                perTick.merge(owner, 1, Integer::sum);
                return CellOutcome.CHANGED;
            }, finished::put);
            int total = perTick.values().stream().mapToInt(Integer::intValue).sum();
            assertTrue(total <= 400, "never more changes in a tick than the budget: " + total);
            if (scheduler.pending() == 2) {
                assertTrue(perTick.getOrDefault("a", 0) > 0 && perTick.getOrDefault("b", 0) > 0,
                        "both progress while both are pending");
            }
            ticks++;
            assertTrue(ticks < 10_000);
        }
        assertEquals(2, finished.size());
        assertEquals(21 * 21 * 21, finished.get("a").changed());
        assertEquals(21 * 21 * 21, finished.get("b").changed());
    }

    @Test
    @DisplayName("a sweep whose owner is gone is cancelled without visiting another cell")
    void goneOwnerIsCancelled() {
        var scheduler = new AppearanceSweepScheduler<String>();
        AppearanceSweep sweep = new AppearanceSweep(cube(5), 0);
        scheduler.submit("gone", sweep);
        scheduler.tick(owner -> null, (owner, done) -> {
            throw new AssertionError("a cancelled sweep is not finished");
        });
        assertEquals(0, scheduler.pending());
        assertEquals(0, sweep.visited());
    }
}
