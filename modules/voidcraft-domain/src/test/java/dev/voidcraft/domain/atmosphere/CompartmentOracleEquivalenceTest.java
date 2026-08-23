package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.Supplier;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Every incremental engine must match the offline full-recompute oracle, fingerprint for
 * fingerprint, on the canonical fixtures and across randomized edit storms.
 */
class CompartmentOracleEquivalenceTest {

    private static final CellState[] PALETTE = {
        CellState.SOLID, CellState.SOLID, CellState.AIR, CellState.AIR, CellState.AIR,
        CellState.BULKHEAD, CellState.DOOR_OPEN, CellState.DOOR_CLOSED, CellState.VENT,
        CellState.BREACH,
    };

    private static List<Supplier<CompartmentEngine>> engines() {
        return List.of(RegionGraphEngine::new, FrontierFloodEngine::new);
    }

    @Test
    @DisplayName("every fixture matches the oracle on every engine")
    void fixturesMatchTheOracle() {
        BlockCell origin = new BlockCell(0, 0, 0);
        List<List<CellWrite>> fixtures = List.of(
                CompartmentFixtures.hollowBox(origin, 6, 5, 4, CellState.SOLID),
                CompartmentFixtures.hollowBox(origin, 24, 24, 24, CellState.SOLID),
                CompartmentFixtures.longCorridor(origin, 40),
                CompartmentFixtures.roomGrid(origin, 3, 2, 2),
                CompartmentFixtures.nestedShells(origin, 3),
                CompartmentFixtures.checkerboard(origin, 9));
        for (Supplier<CompartmentEngine> factory : engines()) {
            for (List<CellWrite> fixture : fixtures) {
                CompartmentGrid grid = CompartmentTestSupport.grid();
                CompartmentEngine engine = factory.get();
                FullFloodOracle oracle = new FullFloodOracle();
                engine.attach(grid);
                oracle.attach(grid);
                CompartmentTestSupport.apply(grid, fixture, engine, oracle);
                engine.drain(CompartmentTestSupport.BIG_BUDGET);
                oracle.drain(CompartmentTestSupport.BIG_BUDGET);
                assertEquals(oracle.checksum(), engine.checksum(),
                        engine.name() + " diverged on a fixture of "
                                + fixture.size() + " writes");
            }
        }
    }

    @Test
    @DisplayName("randomized edit storms over a room lattice match the oracle after every round")
    void randomizedEditsMatchTheOracle() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            for (long seed = 1L; seed <= 4L; seed++) {
                runStorm(factory.get(), seed, 120, 6);
            }
        }
    }

    @Test
    @DisplayName("sparse storms across implicit regions and moving bounds match the oracle")
    void sparseStormsMatchTheOracle() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            for (long seed = 11L; seed <= 12L; seed++) {
                CompartmentGrid grid = CompartmentTestSupport.grid();
                CompartmentEngine engine = factory.get();
                FullFloodOracle oracle = new FullFloodOracle();
                engine.attach(grid);
                oracle.attach(grid);
                // 24 cells per axis leaves region (1,1,1) fully interior and unstored, so the
                // storm really crosses implicit space; writes reach past the hull so the
                // stored-region box itself moves during the run.
                CompartmentTestSupport.apply(
                        grid,
                        CompartmentFixtures.hollowBox(
                                new BlockCell(0, 0, 0), 24, 24, 24, CellState.SOLID),
                        engine, oracle);
                converge(engine, oracle);
                assertFalse(grid.stored(new dev.voidcraft.model.atmosphere.RegionKey(1, 1, 1)),
                        "fixture lost its implicit interior region");
                Random random = new Random(seed);
                for (int round = 0; round < 60; round++) {
                    for (int write = 0; write < 4; write++) {
                        CompartmentTestSupport.write(
                                grid, randomCell(random, 27, 26, 26), randomState(random),
                                engine, oracle);
                    }
                    converge(engine, oracle);
                }
            }
        }
    }

    @Test
    @DisplayName("a write that empties a region of air still repairs the pocket behind it")
    void sealingBehindAFullySolidRegionRepairsTheNeighbourPocket() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            CompartmentEngine engine = factory.get();
            FullFloodOracle oracle = new FullFloodOracle();
            engine.attach(grid);
            oracle.attach(grid);
            // Region (0,0,0) is solid except one tunnel cell on its +x face. The pocket beside it
            // lives entirely in region (1,0,0): a hollow box with a hole facing the tunnel.
            List<CellWrite> writes = new ArrayList<>();
            for (int index = 0; index < 512; index++) {
                writes.add(new CellWrite(
                        new dev.voidcraft.model.atmosphere.RegionKey(0, 0, 0).cellAt(index),
                        CellState.SOLID));
            }
            writes.addAll(CompartmentFixtures.hollowBox(
                    new BlockCell(8, 1, 1), 5, 5, 5, CellState.SOLID));
            writes.add(new CellWrite(new BlockCell(7, 3, 3), CellState.AIR));
            writes.add(new CellWrite(new BlockCell(8, 3, 3), CellState.AIR));
            CompartmentTestSupport.apply(grid, writes, engine, oracle);
            converge(engine, oracle);
            assertEquals(1, engine.view().compartments().size());
            assertEquals(
                    27 + 2,
                    engine.view().compartments().values().iterator().next().volumeCells());

            // Sealing the tunnel empties region (0,0,0) of air; the pocket must shrink to 28.
            CompartmentTestSupport.write(
                    grid, new BlockCell(7, 3, 3), CellState.SOLID, engine, oracle);
            converge(engine, oracle);
            assertEquals(1, engine.view().compartments().size());
            assertEquals(
                    27 + 1,
                    engine.view().compartments().values().iterator().next().volumeCells());
        }
    }

    @Test
    @DisplayName("a catastrophic breach and its repair match the oracle")
    void catastrophicBreachMatchesTheOracle() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            CompartmentEngine engine = factory.get();
            FullFloodOracle oracle = new FullFloodOracle();
            engine.attach(grid);
            oracle.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2),
                    engine, oracle);
            converge(engine, oracle);

            // Blow the whole x=0 wall open, then repair it, comparing at both ends.
            List<CellWrite> breach = new ArrayList<>();
            List<CellWrite> repair = new ArrayList<>();
            for (int y = 1; y < 8; y++) {
                for (int z = 1; z < 8; z++) {
                    if (y % 4 == 0 || z % 4 == 0) {
                        continue;
                    }
                    breach.add(new CellWrite(new BlockCell(0, y, z), CellState.BREACH));
                    repair.add(new CellWrite(new BlockCell(0, y, z), CellState.SOLID));
                }
            }
            CompartmentTestSupport.apply(grid, breach, engine, oracle);
            converge(engine, oracle);
            CompartmentTestSupport.apply(grid, repair, engine, oracle);
            converge(engine, oracle);
        }
    }

    @Test
    @DisplayName("edits that land while a bounded rebuild is in flight still converge correctly")
    void editsDuringBoundedRebuildConverge() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            CompartmentEngine engine = factory.get();
            FullFloodOracle oracle = new FullFloodOracle();
            engine.attach(grid);
            oracle.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2),
                    engine, oracle);
            Random random = new Random(97L);
            for (int round = 0; round < 40; round++) {
                CompartmentTestSupport.write(
                        grid, randomCell(random, 13, 9, 9), randomState(random), engine, oracle);
                // A deliberately tiny budget so later edits land mid-walk.
                engine.pump(48);
            }
            converge(engine, oracle);
        }
    }

    @Test
    @DisplayName("a batch that shrinks the box past an implicit region leaves no phantom")
    void batchBoundsShrinkPastImplicitRegion() {
        for (Supplier<CompartmentEngine> factory : engines()) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            CompartmentEngine engine = factory.get();
            FullFloodOracle oracle = new FullFloodOracle();
            engine.attach(grid);
            oracle.attach(grid);

            // Six solid regions seal the unstored region (1,1,1): an interior compartment made
            // entirely of implicit all-air space, inside a box spanning [0,2] on every axis.
            List<dev.voidcraft.model.atmosphere.RegionKey> shell = List.of(
                    new dev.voidcraft.model.atmosphere.RegionKey(0, 1, 1),
                    new dev.voidcraft.model.atmosphere.RegionKey(2, 1, 1),
                    new dev.voidcraft.model.atmosphere.RegionKey(1, 0, 1),
                    new dev.voidcraft.model.atmosphere.RegionKey(1, 2, 1),
                    new dev.voidcraft.model.atmosphere.RegionKey(1, 1, 0),
                    new dev.voidcraft.model.atmosphere.RegionKey(1, 1, 2));
            CompartmentTestSupport.apply(grid, fillRegions(shell, CellState.SOLID),
                    engine, oracle);
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            oracle.drain(CompartmentTestSupport.BIG_BUDGET);
            assertEquals(oracle.checksum(), engine.checksum(),
                    engine.name() + " setup diverged");
            assertEquals(1, engine.view().compartments().size());

            // One batch clears five of the six shells, collapsing the box so region (1,1,1)
            // is outside it: its air is open vacuum now, not a compartment.
            CompartmentTestSupport.apply(
                    grid, fillRegions(shell.subList(1, shell.size()), CellState.AIR),
                    engine, oracle);
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            oracle.drain(CompartmentTestSupport.BIG_BUDGET);
            assertEquals(oracle.checksum(), engine.checksum(),
                    engine.name() + " diverged after the box shrank");
            assertEquals(java.util.Optional.empty(),
                    engine.view().lookup().compartmentAt(new BlockCell(12, 12, 12)),
                    engine.name() + " maps a vacuum cell to a compartment");
            assertEquals(oracle.view().compartments().size(),
                    engine.view().compartments().size());
        }
    }

    static List<CellWrite> fillRegions(
            List<dev.voidcraft.model.atmosphere.RegionKey> regions, CellState state) {
        List<CellWrite> writes = new ArrayList<>();
        for (dev.voidcraft.model.atmosphere.RegionKey region : regions) {
            for (int index = 0; index < dev.voidcraft.model.atmosphere.RegionKey.CELLS; index++) {
                writes.add(new CellWrite(region.cellAt(index), state));
            }
        }
        return writes;
    }

    private void runStorm(CompartmentEngine engine, long seed, int rounds, int writesPerRound) {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        FullFloodOracle oracle = new FullFloodOracle();
        engine.attach(grid);
        oracle.attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 2, 2, 2),
                engine, oracle);
        converge(engine, oracle);
        Random random = new Random(seed);
        for (int round = 0; round < rounds; round++) {
            for (int write = 0; write < writesPerRound; write++) {
                CompartmentTestSupport.write(
                        grid, randomCell(random, 9, 9, 9), randomState(random), engine, oracle);
            }
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            oracle.drain(CompartmentTestSupport.BIG_BUDGET);
            assertEquals(oracle.checksum(), engine.checksum(),
                    engine.name() + " diverged at seed " + seed + " round " + round);
        }
    }

    private static void converge(CompartmentEngine engine, FullFloodOracle oracle) {
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        oracle.drain(CompartmentTestSupport.BIG_BUDGET);
        assertEquals(oracle.checksum(), engine.checksum(), engine.name() + " diverged");
    }

    private static BlockCell randomCell(Random random, int maxX, int maxY, int maxZ) {
        return new BlockCell(
                random.nextInt(maxX), random.nextInt(maxY), random.nextInt(maxZ));
    }

    private static CellState randomState(Random random) {
        return PALETTE[random.nextInt(PALETTE.length)];
    }
}
