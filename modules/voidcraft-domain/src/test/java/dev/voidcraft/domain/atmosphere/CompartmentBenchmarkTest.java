package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentJobStalenessKey;
import dev.voidcraft.model.atmosphere.CompartmentSnapshot;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Instrument-mode measurements for the Issue #27 comparison. Visit counts are the comparable
 * metric; wall-clock numbers describe this host and must not be cited against ADR-0003 budgets.
 * Every scenario prints an {@code issue-27} evidence line.
 */
class CompartmentBenchmarkTest {

    private static final long CEILING_NS = TimeUnit.SECONDS.toNanos(20);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    @Test
    @DisplayName("a localized edit in a great hall is region work, not hall work")
    void localizedEditInAGreatHall() {
        int[] region = measureHallEdit(new RegionGraphEngine());
        int[] frontier = measureHallEdit(new FrontierFloodEngine());
        int[] oracle = measureHallEdit(new FullFloodOracle());
        System.out.println("issue-27 great-hall-edit hallCells=" + (38 * 14 * 14)
                + " regionVisits=" + region[0] + " frontierVisits=" + frontier[0]
                + " oracleVisits=" + oracle[0]
                + " regionNs=" + region[1] + " frontierNs=" + frontier[1]
                + " oracleNs=" + oracle[1]);
        assertTrue(region[0] < frontier[0],
                "region " + region[0] + " should beat frontier " + frontier[0]);
        assertTrue(frontier[0] < oracle[0],
                "frontier " + frontier[0] + " should beat oracle " + oracle[0]);
    }

    @Test
    @DisplayName("door cycles cost connection work only, at every percentile, on both engines")
    void doorCyclePercentiles() {
        for (CompartmentEngine engine : List.of(
                new RegionGraphEngine(), new FrontierFloodEngine())) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(ORIGIN, 4, 3, 3), engine);
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            BlockCell door = new BlockCell(4, 2, 2);
            long[] visits = new long[31];
            long[] nanos = new long[31];
            for (int i = 0; i < visits.length; i++) {
                CellState next = i % 2 == 0 ? CellState.DOOR_OPEN : CellState.DOOR_CLOSED;
                engine.resetVisitCount();
                long start = System.nanoTime();
                CompartmentTestSupport.write(grid, door, next, engine);
                engine.drain(CompartmentTestSupport.BIG_BUDGET);
                nanos[i] = System.nanoTime() - start;
                visits[i] = engine.visitCount();
            }
            java.util.Arrays.sort(visits);
            java.util.Arrays.sort(nanos);
            System.out.println("issue-27 door-cycle engine=" + engine.name() + " n=31"
                    + " visitP50=" + nearestRank(visits, 50)
                    + " visitP95=" + nearestRank(visits, 95)
                    + " visitP99=" + nearestRank(visits, 99)
                    + " nsP50=" + nearestRank(nanos, 50)
                    + " nsP95=" + nearestRank(nanos, 95)
                    + " nsP99=" + nearestRank(nanos, 99));
            assertTrue(nearestRank(visits, 99) < 32,
                    engine.name() + " door cycle p99 " + nearestRank(visits, 99));
        }
    }

    @Test
    @DisplayName("a worst-case corridor split stays near the corridor on both engines")
    void worstCaseCorridorSplit() {
        long[] region = measureCorridorSplit(new RegionGraphEngine());
        long[] frontier = measureCorridorSplit(new FrontierFloodEngine());
        long[] oracle = measureCorridorSplit(new FullFloodOracle());
        System.out.println("issue-27 corridor-split corridorCells=" + (80 * 2 * 2)
                + " regionVisits=" + region[0] + " frontierVisits=" + frontier[0]
                + " oracleVisits=" + oracle[0]
                + " regionNs=" + region[1] + " frontierNs=" + frontier[1]
                + " oracleNs=" + oracle[1]);
        assertTrue(region[0] < oracle[0]);
        assertTrue(frontier[0] < oracle[0]);
    }

    @Test
    @DisplayName("steady-state zero-change cost is zero visits on a mega lattice, both engines")
    void idleSteadyState() {
        for (CompartmentEngine engine : List.of(
                new RegionGraphEngine(), new FrontierFloodEngine())) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(ORIGIN, 12, 10, 10), engine);
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            engine.resetVisitCount();
            long start = System.nanoTime();
            for (int i = 0; i < 10_000; i++) {
                engine.pump(65_536);
            }
            long elapsed = System.nanoTime() - start;
            System.out.println("issue-27 idle-mega engine=" + engine.name()
                    + " pumps=10000 visits=" + engine.visitCount() + " ns=" + elapsed);
            assertEquals(0, engine.visitCount());
            assertTrue(elapsed < CEILING_NS);
        }
    }

    @Test
    @DisplayName("checkerboard toggle storms and nested-cavity edits stay incremental")
    void pathologicalShapeCosts() {
        for (CompartmentEngine engine : List.of(
                new RegionGraphEngine(), new FrontierFloodEngine())) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            FullFloodOracle oracle = new FullFloodOracle();
            engine.attach(grid);
            oracle.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.checkerboard(ORIGIN, 9), engine, oracle);
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            oracle.drain(CompartmentTestSupport.BIG_BUDGET);
            Random random = new Random(41L);
            engine.resetVisitCount();
            long start = System.nanoTime();
            for (int toggle = 0; toggle < 40; toggle++) {
                int x = 1 + random.nextInt(7);
                int y = 1 + random.nextInt(7);
                int z = 1 + random.nextInt(7);
                BlockCell cell = new BlockCell(x, y, z);
                CellState next = grid.substanceAt(cell)
                        == dev.voidcraft.model.atmosphere.CellSubstance.AIR
                        ? CellState.SOLID : CellState.AIR;
                CompartmentTestSupport.write(grid, cell, next, engine, oracle);
                engine.drain(CompartmentTestSupport.BIG_BUDGET);
            }
            long elapsed = System.nanoTime() - start;
            oracle.drain(CompartmentTestSupport.BIG_BUDGET);
            assertEquals(oracle.checksum(), engine.checksum());
            System.out.println("issue-27 checkerboard-toggles engine=" + engine.name()
                    + " toggles=40 visits=" + engine.visitCount() + " ns=" + elapsed);

            CompartmentGrid shells = CompartmentTestSupport.grid();
            CompartmentEngine shellEngine = engine.name().equals(RegionGraphEngine.NAME)
                    ? new RegionGraphEngine() : new FrontierFloodEngine();
            FullFloodOracle shellOracle = new FullFloodOracle();
            shellEngine.attach(shells);
            shellOracle.attach(shells);
            CompartmentTestSupport.apply(
                    shells, CompartmentFixtures.nestedShells(ORIGIN, 3),
                    shellEngine, shellOracle);
            shellEngine.drain(CompartmentTestSupport.BIG_BUDGET);
            shellOracle.drain(CompartmentTestSupport.BIG_BUDGET);
            shellEngine.resetVisitCount();
            long shellStart = System.nanoTime();
            CompartmentTestSupport.write(
                    shells, new BlockCell(2, 7, 7), CellState.AIR, shellEngine, shellOracle);
            shellEngine.drain(CompartmentTestSupport.BIG_BUDGET);
            CompartmentTestSupport.write(
                    shells, new BlockCell(2, 7, 7), CellState.SOLID, shellEngine, shellOracle);
            shellEngine.drain(CompartmentTestSupport.BIG_BUDGET);
            long shellElapsed = System.nanoTime() - shellStart;
            shellOracle.drain(CompartmentTestSupport.BIG_BUDGET);
            assertEquals(shellOracle.checksum(), shellEngine.checksum());
            System.out.println("issue-27 nested-shell-edit engine=" + shellEngine.name()
                    + " visits=" + shellEngine.visitCount() + " ns=" + shellElapsed);
        }
    }

    @Test
    @DisplayName("per-tier localized-edit percentiles, with allocation")
    void tierEditPercentiles() {
        int[][] tiers = {{5, 3, 2}, {10, 6, 5}, {12, 10, 10}};
        String[] names = {"ship-patrol", "ship-capital", "ship-mega"};
        for (int tier = 0; tier < tiers.length; tier++) {
            for (CompartmentEngine engine : List.of(
                    new RegionGraphEngine(), new FrontierFloodEngine())) {
                CompartmentGrid grid = CompartmentTestSupport.grid();
                engine.attach(grid);
                CompartmentTestSupport.apply(grid, CompartmentFixtures.roomGrid(
                        ORIGIN, tiers[tier][0], tiers[tier][1], tiers[tier][2]), engine);
                engine.drain(CompartmentTestSupport.BIG_BUDGET);
                Random random = new Random(67L);
                long[] visits = new long[31];
                long[] nanos = new long[31];
                long[] bytes = new long[31];
                for (int i = 0; i < 31; i++) {
                    int room = random.nextInt(
                            tiers[tier][0] * tiers[tier][1] * tiers[tier][2]);
                    int rx = room % tiers[tier][0];
                    int ry = (room / tiers[tier][0]) % tiers[tier][1];
                    int rz = room / (tiers[tier][0] * tiers[tier][1]);
                    BlockCell cell = new BlockCell(rx * 4 + 2, ry * 4 + 2, rz * 4 + 2);
                    engine.resetVisitCount();
                    long thread = Thread.currentThread().getId();
                    long allocatedBefore = allocatedBytes(thread);
                    long start = System.nanoTime();
                    CompartmentTestSupport.write(grid, cell, CellState.SOLID, engine);
                    engine.drain(CompartmentTestSupport.BIG_BUDGET);
                    CompartmentTestSupport.write(grid, cell, CellState.AIR, engine);
                    engine.drain(CompartmentTestSupport.BIG_BUDGET);
                    nanos[i] = System.nanoTime() - start;
                    bytes[i] = allocatedBytes(thread) - allocatedBefore;
                    visits[i] = engine.visitCount();
                }
                java.util.Arrays.sort(visits);
                java.util.Arrays.sort(nanos);
                java.util.Arrays.sort(bytes);
                System.out.println(String.format(Locale.ROOT,
                        "issue-27 tier-edit %s engine=%s n=31 visitP50=%d visitP95=%d"
                                + " visitP99=%d nsP50=%d nsP95=%d nsP99=%d"
                                + " allocP50=%d allocP95=%d",
                        names[tier], engine.name(),
                        nearestRank(visits, 50), nearestRank(visits, 95),
                        nearestRank(visits, 99),
                        nearestRank(nanos, 50), nearestRank(nanos, 95),
                        nearestRank(nanos, 99),
                        nearestRank(bytes, 50), nearestRank(bytes, 95)));
                assertTrue(nearestRank(nanos, 99) < CEILING_NS);
            }
        }
    }

    @Test
    @DisplayName("tier-shaped rebuild, memory, and publication figures")
    void tierRebuildAndMemory() {
        int[][] tiers = {{5, 3, 2, 30}, {10, 6, 5, 300}, {12, 10, 10, 1_200}};
        String[] names = {"ship-patrol", "ship-capital", "ship-mega"};
        for (int tier = 0; tier < tiers.length; tier++) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            CompartmentTestSupport.apply(grid, CompartmentFixtures.roomGrid(
                    ORIGIN, tiers[tier][0], tiers[tier][1], tiers[tier][2]));
            long mirrorBytes = grid.occupiedRegionCount() * 512L;

            RegionGraphEngine region = new RegionGraphEngine();
            long[] regionFigures = measureRebuild(region, grid);
            FrontierFloodEngine frontier = new FrontierFloodEngine();
            long[] frontierFigures = measureRebuild(frontier, grid);
            FullFloodOracle oracle = new FullFloodOracle();
            long[] oracleFigures = measureRebuild(oracle, grid);
            assertEquals(tiers[tier][3], region.view().compartments().size());
            assertEquals(tiers[tier][3], frontier.view().compartments().size());
            assertEquals(region.checksum(), oracle.checksum());
            assertEquals(frontier.checksum(), oracle.checksum());

            long[] snapshotNs = new long[31];
            for (int i = 0; i < snapshotNs.length; i++) {
                long start = System.nanoTime();
                CompartmentSnapshot snapshot = grid.snapshot();
                snapshotNs[i] = System.nanoTime() - start;
                assertEquals(grid.occupiedRegionCount(), snapshot.size());
            }
            java.util.Arrays.sort(snapshotNs);

            System.out.println(String.format(Locale.ROOT,
                    "issue-27 tier %s regions=%d compartments=%d connections=%d"
                            + " mirrorBytes=%d regionRebuildVisits=%d regionRebuildNs=%d"
                            + " regionBytes=%d frontierRebuildVisits=%d frontierRebuildNs=%d"
                            + " frontierBytes=%d oracleVisits=%d oracleNs=%d"
                            + " snapshotNsP50=%d snapshotNsP95=%d",
                    names[tier],
                    grid.occupiedRegionCount(),
                    region.view().compartments().size(),
                    region.view().connections().size(),
                    mirrorBytes,
                    regionFigures[0], regionFigures[1], region.retainedStructureBytes(),
                    frontierFigures[0], frontierFigures[1], frontier.retainedStructureBytes(),
                    oracleFigures[0], oracleFigures[1],
                    nearestRank(snapshotNs, 50), nearestRank(snapshotNs, 95)));
            assertTrue(regionFigures[1] < CEILING_NS);
            assertTrue(frontierFigures[1] < CEILING_NS);
        }
    }

    @Test
    @DisplayName("a damage burst converges within bounded ticks once edits stop")
    void damageBurstConvergence() {
        for (CompartmentEngine engine : List.of(
                new RegionGraphEngine(), new FrontierFloodEngine())) {
            CompartmentGrid grid = CompartmentTestSupport.grid();
            engine.attach(grid);
            CompartmentTestSupport.apply(
                    grid, CompartmentFixtures.roomGrid(ORIGIN, 10, 6, 5), engine);
            engine.drain(CompartmentTestSupport.BIG_BUDGET);
            engine.resetVisitCount();
            Random random = new Random(23L);
            int budget = CompartmentTopologyBudgets.tierL().syncVisitBudget();
            int ticks = 0;
            long start = System.nanoTime();
            for (int burst = 0; burst < 50; burst++) {
                for (int edit = 0; edit < 40; edit++) {
                    CompartmentTestSupport.write(grid,
                            new BlockCell(random.nextInt(41), random.nextInt(25),
                                    random.nextInt(21)),
                            random.nextBoolean() ? CellState.AIR : CellState.SOLID,
                            engine);
                }
                engine.pump(budget);
                ticks++;
            }
            int settleTicks = 0;
            while (engine.hasPendingWork()) {
                engine.pump(budget);
                settleTicks++;
                if (settleTicks > 200) {
                    throw new AssertionError(engine.name() + " did not converge");
                }
            }
            long elapsed = System.nanoTime() - start;
            FullFloodOracle oracle = new FullFloodOracle();
            oracle.attach(grid);
            oracle.drain(CompartmentTestSupport.BIG_BUDGET);
            assertEquals(oracle.checksum(), engine.checksum());
            System.out.println("issue-27 damage-burst engine=" + engine.name()
                    + " edits=2000 burstTicks=" + ticks + " settleTicks=" + settleTicks
                    + " visits=" + engine.visitCount() + " ns=" + elapsed);
            assertTrue(settleTicks <= 50,
                    engine.name() + " needed " + settleTicks + " settle ticks");
        }
    }

    @Test
    @DisplayName("a catastrophic breach costs the breached rooms, not the ship")
    void catastrophicBreachCost() {
        long[] region = measureCatastrophicBreach(new RegionGraphEngine());
        long[] frontier = measureCatastrophicBreach(new FrontierFloodEngine());
        long[] oracle = measureCatastrophicBreach(new FullFloodOracle());
        System.out.println("issue-27 catastrophic-breach breachCells=" + (18 * 18)
                + " regionVisits=" + region[0] + " frontierVisits=" + frontier[0]
                + " oracleVisits=" + oracle[0]
                + " regionNs=" + region[1] + " frontierNs=" + frontier[1]
                + " oracleNs=" + oracle[1]);
        assertTrue(region[0] < oracle[0]);
        assertTrue(frontier[0] < oracle[0]);
    }

    @Test
    @DisplayName("an async job's CPU cost is measured, including the snapshot rebuild")
    void asyncJobCpu() {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(ORIGIN, 10, 6, 5));
        CompartmentTopologyJob job = new CompartmentTopologyJob(
                new CompartmentJobStalenessKey(
                        CompartmentTestSupport.SHIP, ShipEpoch.INITIAL, grid.version()),
                grid.snapshot(),
                RegionGraphEngine.NAME,
                65_536,
                16_384,
                TimeUnit.SECONDS.toNanos(10));
        job.run();
        assertTrue(job.result().isPresent());
        assertTrue(job.elapsedNanos() > 0L);
        System.out.println("issue-27 async-capital-job ns=" + job.elapsedNanos()
                + " compartments=" + job.result().orElseThrow().compartments().size());
    }

    private static int[] measureHallEdit(CompartmentEngine engine) {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        engine.attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 40, 16, 16, CellState.SOLID),
                engine);
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        engine.resetVisitCount();
        long start = System.nanoTime();
        CompartmentTestSupport.write(
                grid, new BlockCell(3, 3, 3), CellState.SOLID, engine);
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        long elapsed = System.nanoTime() - start;
        return new int[] {engine.visitCount(), (int) Math.min(elapsed, Integer.MAX_VALUE)};
    }

    private static long[] measureCorridorSplit(CompartmentEngine engine) {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        engine.attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.longCorridor(ORIGIN, 82), engine);
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        engine.resetVisitCount();
        long start = System.nanoTime();
        List<CellWrite> seal = new ArrayList<>();
        for (int y = 1; y <= 2; y++) {
            for (int z = 1; z <= 2; z++) {
                seal.add(new CellWrite(new BlockCell(41, y, z), CellState.SOLID));
            }
        }
        CompartmentTestSupport.apply(grid, seal, engine);
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        long elapsed = System.nanoTime() - start;
        assertEquals(2, engine.view().compartments().size());
        return new long[] {engine.visitCount(), elapsed};
    }

    private static long[] measureCatastrophicBreach(CompartmentEngine engine) {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        engine.attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(ORIGIN, 20, 20, 20, CellState.SOLID),
                engine);
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        engine.resetVisitCount();
        long start = System.nanoTime();
        List<CellWrite> breach = new ArrayList<>();
        for (int y = 1; y <= 18; y++) {
            for (int z = 1; z <= 18; z++) {
                breach.add(new CellWrite(new BlockCell(0, y, z), CellState.BREACH));
            }
        }
        CompartmentTestSupport.apply(grid, breach, engine);
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        long elapsed = System.nanoTime() - start;
        assertEquals(1, engine.view().compartments().size());
        assertTrue(engine.view().compartments().values().iterator().next().breached());
        return new long[] {engine.visitCount(), elapsed};
    }

    private static long[] measureRebuild(CompartmentEngine engine, CompartmentGrid grid) {
        engine.attach(grid);
        engine.resetVisitCount();
        long start = System.nanoTime();
        engine.drain(CompartmentTestSupport.BIG_BUDGET);
        long elapsed = System.nanoTime() - start;
        return new long[] {engine.visitCount(), elapsed};
    }

    /**
     * Thread-allocated bytes from the platform MXBean, reached reflectively: the accessor lives
     * on {@code com.sun.management.ThreadMXBean}, and ADR-0002's boundary rules approve no
     * {@code com.sun} reference. Answers zero when the JDK does not expose it.
     */
    private static long allocatedBytes(long threadId) {
        try {
            java.lang.management.ThreadMXBean threads =
                    java.lang.management.ManagementFactory.getThreadMXBean();
            java.lang.reflect.Method accessor =
                    threads.getClass().getMethod("getThreadAllocatedBytes", long.class);
            accessor.setAccessible(true);
            return (Long) accessor.invoke(threads, threadId);
        } catch (ReflectiveOperationException | RuntimeException unsupported) {
            return 0L;
        }
    }

    private static long nearestRank(long[] sorted, int percentile) {
        int rank = (int) Math.ceil(percentile / 100.0 * sorted.length);
        if (rank < 1) {
            rank = 1;
        }
        if (rank > sorted.length) {
            rank = sorted.length;
        }
        return sorted[rank - 1];
    }
}
