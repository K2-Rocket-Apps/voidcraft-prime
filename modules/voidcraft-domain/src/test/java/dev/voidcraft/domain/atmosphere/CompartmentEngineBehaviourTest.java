package dev.voidcraft.domain.atmosphere;

import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.BIG_BUDGET;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.grid;
import static dev.voidcraft.domain.atmosphere.CompartmentTestSupport.write;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Behaviour both incremental engines must share: cheap door cycles, staged commits, identity
 * continuity across split and merge, and fresh identities after a reload.
 */
class CompartmentEngineBehaviourTest {

    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static List<Supplier<CompartmentEngine>> engines() {
        return List.of(RegionGraphEngine::new, FrontierFloodEngine::new);
    }

    @Test
    @DisplayName("cycling a door never does partition work")
    void doorCycleCostsNoPartitionWork() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = grid();
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(ORIGIN, 2, 1, 1), engine);
            engine.drain(BIG_BUDGET);
            CompartmentPublishedView before = engine.view();
            engine.resetVisitCount();
            write(grid, new BlockCell(4, 2, 2), CellState.DOOR_OPEN, engine);
            engine.drain(BIG_BUDGET);
            assertTrue(engine.visitCount() < 32,
                    engine.name() + " door toggle cost " + engine.visitCount() + " visits");
            CompartmentPublishedView after = engine.view();
            assertEquals(before.compartments().keySet(), after.compartments().keySet());
            assertTrue(after.connections().values().iterator().next().open());
        }
    }

    @Test
    @DisplayName("bulkhead regrading of a wall is free")
    void bulkheadRegradingIsFree() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = grid();
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.hollowBox(ORIGIN, 5, 4, 4, CellState.SOLID),
                    engine);
            engine.drain(BIG_BUDGET);
            var fingerprint = engine.checksum();
            engine.resetVisitCount();
            write(grid, new BlockCell(0, 1, 1), CellState.BULKHEAD, engine);
            assertFalse(engine.hasPendingWork(),
                    engine.name() + " scheduled work for a bulkhead regrade");
            assertEquals(0, engine.visitCount());
            assertEquals(fingerprint, engine.checksum());
        }
    }

    @Test
    @DisplayName("a split keeps the old id on the larger remnant")
    void splitKeepsTheLargerRemnant() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = grid();
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.longCorridor(ORIGIN, 42), engine);
            engine.drain(BIG_BUDGET);
            CompartmentId original =
                    engine.view().compartments().keySet().iterator().next();

            // Seal the corridor a quarter of the way along: the long side must keep the id.
            for (int y = 1; y <= 2; y++) {
                for (int z = 1; z <= 2; z++) {
                    write(grid, new BlockCell(10, y, z), CellState.SOLID, engine);
                }
            }
            engine.drain(BIG_BUDGET);
            Map<CompartmentId, dev.voidcraft.model.atmosphere.CompartmentAggregates> rooms =
                    engine.view().compartments();
            assertEquals(2, rooms.size());
            assertTrue(rooms.containsKey(original), engine.name() + " lost the original id");
            CompartmentId minted = rooms.keySet().stream()
                    .filter(id -> !id.equals(original))
                    .findFirst().orElseThrow();
            assertTrue(rooms.get(original).volumeCells() > rooms.get(minted).volumeCells(),
                    engine.name() + " gave the old id to the smaller remnant");

            // Reopening merges; the larger constituent's id survives.
            for (int y = 1; y <= 2; y++) {
                for (int z = 1; z <= 2; z++) {
                    write(grid, new BlockCell(10, y, z), CellState.AIR, engine);
                }
            }
            engine.drain(BIG_BUDGET);
            assertEquals(1, engine.view().compartments().size());
            assertTrue(engine.view().compartments().containsKey(original),
                    engine.name() + " merge did not keep the larger constituent's id");
        }
    }

    @Test
    @DisplayName("a budget-bounded pump never publishes a half-finished topology")
    void boundedPumpNeverPublishesHalfState() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = grid();
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(ORIGIN, 3, 2, 2), engine);
            engine.drain(BIG_BUDGET);
            var before = engine.checksum();
            int compartments = engine.view().compartments().size();

            // A batch of edits across several rooms, pumped one visit at a time. The committed
            // view must stay on the pre-batch topology until repair converges.
            CompartmentTestSupport.apply(grid, List.of(
                    new dev.voidcraft.model.atmosphere.CellWrite(
                            new BlockCell(2, 2, 2), CellState.SOLID),
                    new dev.voidcraft.model.atmosphere.CellWrite(
                            new BlockCell(6, 2, 2), CellState.SOLID),
                    new dev.voidcraft.model.atmosphere.CellWrite(
                            new BlockCell(2, 6, 2), CellState.SOLID),
                    new dev.voidcraft.model.atmosphere.CellWrite(
                            new BlockCell(6, 6, 2), CellState.SOLID)), engine);
            boolean observedStaged = false;
            int guard = 0;
            while (engine.hasPendingWork()) {
                engine.pump(1);
                if (engine.hasPendingWork()) {
                    observedStaged = true;
                    assertEquals(before, engine.checksum(),
                            engine.name() + " published mid-repair");
                    assertEquals(compartments, engine.view().compartments().size());
                }
                if (++guard > 100_000) {
                    throw new IllegalStateException(engine.name() + " did not converge");
                }
            }
            assertTrue(observedStaged, engine.name() + " never staged");
            assertNotEquals(before, engine.checksum());
        }
    }

    @Test
    @DisplayName("a pump honours its budget to within one atomic unit, even at attach")
    void pumpHonoursBudgetAtAttach() {
        CompartmentGrid grid = grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(ORIGIN, 12, 10, 10));
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            int used = engine.pump(1);
            assertTrue(used <= 512, engine.name() + " pump(1) consumed " + used);
            assertTrue(engine.hasPendingWork(), engine.name() + " finished implausibly fast");
            int second = engine.pump(600);
            assertTrue(second <= 600 + 512,
                    engine.name() + " pump(600) consumed " + second);
        }
    }

    @Test
    @DisplayName("a reload re-derives the same topology under fresh ids")
    void reloadRemintsIdsOverTheSameTopology() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = grid();
            CompartmentEngine engine = factory.get();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(ORIGIN, 2, 2, 1), engine);
            engine.drain(BIG_BUDGET);
            // Splits and merges move the id sequence past its initial values.
            write(grid, new BlockCell(2, 2, 2), CellState.SOLID, engine);
            engine.drain(BIG_BUDGET);
            write(grid, new BlockCell(2, 2, 2), CellState.AIR, engine);
            engine.drain(BIG_BUDGET);

            // Reload means replaying authored blocks through the ordinary write path, not
            // restoring the derived mirror.
            CompartmentGrid reloaded = new CompartmentGrid(CompartmentTestSupport.SHIP);
            CompartmentEngine fresh = factory.get();
            fresh.attach(reloaded);
            for (var entry : grid.regions().entrySet()) {
                for (int index = 0; index < dev.voidcraft.model.atmosphere.RegionKey.CELLS;
                        index++) {
                    CellState state = entry.getValue().stateAt(index);
                    if (!state.equals(CellState.AIR)) {
                        CompartmentTestSupport.write(
                                reloaded, entry.getKey().cellAt(index), state, fresh);
                    }
                }
            }
            fresh.drain(BIG_BUDGET);
            assertEquals(engine.checksum(), fresh.checksum());
            long lowest = fresh.view().compartments().keySet().stream()
                    .mapToLong(CompartmentId::value).min().orElseThrow();
            assertEquals(1L, lowest, engine.name() + " reload did not remint from one");
        }
    }
}
