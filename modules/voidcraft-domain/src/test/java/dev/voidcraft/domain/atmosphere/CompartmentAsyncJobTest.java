package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentChecksum;
import dev.voidcraft.model.atmosphere.CompartmentJobStalenessKey;
import dev.voidcraft.model.atmosphere.CompartmentLookup;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.CompartmentSnapshot;
import dev.voidcraft.model.atmosphere.CompartmentTopologyFault;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompartmentAsyncJobTest {

    private static final ShipKey SHIP = new ShipKey(27L);

    @Test
    @DisplayName("a worker recomputes from a snapshot and matches the live engine")
    void workerMatchesLiveEngine() {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        RegionGraphEngine live = new RegionGraphEngine();
        live.attach(grid);
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 2, 2, 1), live);
        live.drain(CompartmentTestSupport.BIG_BUDGET);

        CompartmentTopologyJob job = job(grid.snapshot(), RegionGraphEngine.NAME,
                8_192, 4_096, TimeUnit.SECONDS.toNanos(2));
        job.run();
        CompartmentPublishedView result = job.result().orElseThrow();
        assertEquals(live.view().compartments().size(), result.compartments().size());
        assertEquals(live.view().connections().size(), result.connections().size());
        assertTrue(job.elapsedNanos() > 0L);
    }

    @Test
    @DisplayName("a snapshot is immune to later live edits")
    void snapshotImmutability() {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(
                        new BlockCell(0, 0, 0), 5, 4, 4, CellState.SOLID));
        CompartmentSnapshot snapshot = grid.snapshot();
        long version = snapshot.topologyVersion();
        grid.apply(new CellWrite(new BlockCell(0, 0, 0), CellState.AIR));
        grid.apply(new CellWrite(new BlockCell(2, 1, 1), CellState.SOLID));
        assertEquals(version, snapshot.topologyVersion());
        CompartmentGrid rebuilt = CompartmentGrid.fromSnapshot(snapshot);
        assertEquals(CellState.SOLID, rebuilt.stateAt(new BlockCell(0, 0, 0)));
        assertEquals(CellState.AIR, rebuilt.stateAt(new BlockCell(2, 1, 1)));
    }

    @Test
    @DisplayName("input and output bounds fault instead of publishing")
    void inputAndOutputBounds() {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2));

        CompartmentTopologyJob tooLarge = job(grid.snapshot(), RegionGraphEngine.NAME,
                2, 4_096, TimeUnit.SECONDS.toNanos(2));
        tooLarge.run();
        assertEquals(
                Optional.of(CompartmentTopologyFault.INPUT_TOO_LARGE), tooLarge.fault());
        assertTrue(tooLarge.result().isEmpty());

        CompartmentTopologyJob tooMany = job(grid.snapshot(), RegionGraphEngine.NAME,
                8_192, 3, TimeUnit.SECONDS.toNanos(2));
        tooMany.run();
        assertEquals(
                Optional.of(CompartmentTopologyFault.OUTPUT_TOO_LARGE), tooMany.fault());
        assertTrue(tooMany.result().isEmpty());
    }

    @Test
    @DisplayName("the wall bound exhausts a job that cannot finish in time")
    void wallBoundExhausts() {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2));
        CompartmentTopologyJob job = job(grid.snapshot(), RegionGraphEngine.NAME,
                8_192, 4_096, 1L);
        job.run();
        assertEquals(Optional.of(CompartmentTopologyFault.BUDGET_EXHAUSTED), job.fault());
        assertTrue(job.result().isEmpty());
    }

    @Test
    @DisplayName("cancellation before and during the run prevents publication")
    void cancellationPreventsPublication() throws Exception {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(
                        new BlockCell(0, 0, 0), 5, 4, 4, CellState.SOLID));

        CompartmentTopologyJob early = job(grid.snapshot(), RegionGraphEngine.NAME,
                8_192, 4_096, TimeUnit.SECONDS.toNanos(2));
        early.cancel();
        early.run();
        assertEquals(Optional.of(CompartmentTopologyFault.CANCELLED), early.fault());

        // A blocking engine holds the worker mid-pump so the cooperative check is provable.
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CompartmentTopologyJob blocked = new CompartmentTopologyJob(
                new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 1L),
                grid.snapshot(),
                "blocking-test-engine",
                8_192,
                4_096,
                TimeUnit.SECONDS.toNanos(10),
                () -> new BlockingEngine(entered, release));
        try (ThreadPoolCompartmentJobExecutor pool = new ThreadPoolCompartmentJobExecutor(1)) {
            assertTrue(pool.submit(blocked));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            blocked.cancel();
            release.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (pool.drainCompleted().isEmpty()) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("job never completed");
                }
                Thread.onSpinWait();
            }
        }
        assertEquals(Optional.of(CompartmentTopologyFault.CANCELLED), blocked.fault());
        assertTrue(blocked.result().isEmpty());
    }

    @Test
    @DisplayName("the real bounded pool refuses work past its queue instead of growing")
    void realPoolRefusesPastItsQueue() throws Exception {
        CompartmentGrid grid = CompartmentTestSupport.grid();
        CompartmentTestSupport.apply(
                grid, CompartmentFixtures.hollowBox(
                        new BlockCell(0, 0, 0), 5, 4, 4, CellState.SOLID));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (ThreadPoolCompartmentJobExecutor pool =
                new ThreadPoolCompartmentJobExecutor(1, 1)) {
            CompartmentTopologyJob blocker = new CompartmentTopologyJob(
                    new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 1L),
                    grid.snapshot(),
                    "blocking-test-engine",
                    8_192,
                    4_096,
                    TimeUnit.SECONDS.toNanos(10),
                    () -> new BlockingEngine(entered, release));
            assertTrue(pool.submit(blocker));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            // The single worker is held inside the blocker; one job fits the queue, no more.
            assertTrue(pool.submit(job(grid.snapshot(), RegionGraphEngine.NAME,
                    8_192, 4_096, TimeUnit.SECONDS.toNanos(2))));
            assertFalse(pool.submit(job(grid.snapshot(), RegionGraphEngine.NAME,
                    8_192, 4_096, TimeUnit.SECONDS.toNanos(2))));
            release.countDown();
        }
    }

    @Test
    @DisplayName("racing edits against a real worker pool still converges to the oracle")
    void racingEditsConverge() {
        CompartmentTopologyBudgets tiny = new CompartmentTopologyBudgets(
                "test-sync-starved", 2, TimeUnit.SECONDS.toNanos(2), 8_192, 16_384, 32, 1);
        CompartmentTopologyScheduler scheduler =
                new CompartmentTopologyScheduler(tiny, RegionGraphEngine::new);
        ShipHandle handle = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        assertTrue(scheduler.register(handle));
        try (ThreadPoolCompartmentJobExecutor pool = new ThreadPoolCompartmentJobExecutor(2)) {
            scheduler.setExecutor(pool);
            for (CellWrite write : CompartmentFixtures.roomGrid(
                    new BlockCell(0, 0, 0), 3, 2, 2)) {
                scheduler.apply(handle, write);
            }
            java.util.Random random = new java.util.Random(5L);
            for (int round = 0; round < 200; round++) {
                scheduler.pumpP4(null);
                if (round % 3 == 0) {
                    scheduler.apply(handle, new CellWrite(
                            new BlockCell(
                                    random.nextInt(13), random.nextInt(9), random.nextInt(9)),
                            random.nextBoolean() ? CellState.SOLID : CellState.AIR));
                }
            }
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
            while (scheduler.pumpP4(null).remaining() > 0) {
                if (System.nanoTime() > deadline) {
                    throw new AssertionError("scheduler never converged");
                }
            }
        }
        FullFloodOracle oracle = new FullFloodOracle();
        oracle.attach(scheduler.grid(SHIP).orElseThrow());
        oracle.drain(CompartmentTestSupport.BIG_BUDGET);
        CompartmentPublishedView view = scheduler.published(SHIP).orElseThrow();
        assertFalse(view.dirty());
        assertEquals(oracle.view().compartments().size(), view.compartments().size());
        assertEquals(oracle.view().connections().size(), view.connections().size());
    }

    private static CompartmentTopologyJob job(
            CompartmentSnapshot snapshot,
            String algorithm,
            int maxInput,
            int maxOutput,
            long wallNanos) {
        return new CompartmentTopologyJob(
                new CompartmentJobStalenessKey(SHIP, ShipEpoch.INITIAL, 1L),
                snapshot, algorithm, maxInput, maxOutput, wallNanos);
    }

    /** Blocks inside {@code pump} until released, so cancellation mid-run is deterministic. */
    private static final class BlockingEngine implements CompartmentEngine {

        private final CountDownLatch entered;
        private final CountDownLatch release;
        private boolean pending = true;
        private CompartmentGrid grid;

        private BlockingEngine(CountDownLatch entered, CountDownLatch release) {
            this.entered = entered;
            this.release = release;
        }

        @Override
        public String name() {
            return "blocking-test-engine";
        }

        @Override
        public void attach(CompartmentGrid grid) {
            this.grid = grid;
        }

        @Override
        public void onWrite(BlockCell cell, CellState before, CellState after) {
        }

        @Override
        public int pump(int visitBudget) {
            entered.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return 1;
        }

        @Override
        public boolean hasPendingWork() {
            return pending;
        }

        @Override
        public CompartmentPublishedView view() {
            return new CompartmentPublishedView(
                    grid.ship(), grid.version(), true, false,
                    Map.of(), Map.of(), CompartmentLookup.empty());
        }

        @Override
        public CompartmentChecksum checksum() {
            return CompartmentChecksum.builder().build();
        }

        @Override
        public int visitCount() {
            return 0;
        }

        @Override
        public void resetVisitCount() {
        }

        @Override
        public void markOwnershipInvalid() {
        }

        @Override
        public void markOwnershipValid() {
        }

        @Override
        public boolean ownershipValid() {
            return true;
        }
    }
}
