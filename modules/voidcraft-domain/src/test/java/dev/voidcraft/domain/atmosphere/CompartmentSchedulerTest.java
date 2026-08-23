package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.atmosphere.CompartmentTopologyFault;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CompartmentSchedulerTest {

    private static final ShipKey SHIP = new ShipKey(27L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);

    /** Holds submitted jobs until the test runs them, so staleness windows are controllable. */
    private static final class ManualExecutor implements CompartmentJobExecutor {
        private final List<CompartmentTopologyJob> pending = new ArrayList<>();
        private final List<CompartmentTopologyJob> finished = new ArrayList<>();
        private final int capacity;

        private ManualExecutor(int capacity) {
            this.capacity = capacity;
        }

        @Override
        public boolean submit(CompartmentTopologyJob job) {
            if (pending.size() >= capacity) {
                return false;
            }
            pending.add(job);
            return true;
        }

        void runAll() {
            for (CompartmentTopologyJob job : pending) {
                job.run();
                finished.add(job);
            }
            pending.clear();
        }

        void inject(CompartmentTopologyJob job) {
            finished.add(job);
        }

        @Override
        public List<CompartmentTopologyJob> drainCompleted() {
            List<CompartmentTopologyJob> drained = List.copyOf(finished);
            finished.clear();
            return drained;
        }
    }

    private static CompartmentTopologyScheduler scheduler() {
        return new CompartmentTopologyScheduler(
                CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
    }

    @Test
    @DisplayName("apply, pump, and read a published sealed room")
    void applyPumpPublish() {
        CompartmentTopologyScheduler scheduler = scheduler();
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.hollowBox(
                new BlockCell(0, 0, 0), 5, 4, 4, CellState.SOLID)) {
            assertEquals(Optional.empty(), scheduler.apply(HANDLE, write));
        }
        assertTrue(scheduler.dirty(SHIP));
        CompartmentTickResult result = scheduler.pumpP4(null);
        assertEquals(1, result.published());
        assertEquals(0, result.remaining());
        CompartmentPublishedView view = scheduler.published(SHIP).orElseThrow();
        assertFalse(view.dirty());
        assertTrue(view.ownershipValid());
        assertEquals(1, view.compartments().size());
        assertEquals(
                3 * 2 * 2, view.compartments().values().iterator().next().volumeCells());
    }

    @Test
    @DisplayName("ships beyond the admission bound are refused")
    void admissionBound() {
        CompartmentTopologyBudgets tiny = new CompartmentTopologyBudgets(
                "test-tiny", 1, TimeUnit.MILLISECONDS.toNanos(4), 8_192, 4_096, 1, 8_192);
        CompartmentTopologyScheduler scheduler =
                new CompartmentTopologyScheduler(tiny, RegionGraphEngine::new);
        assertTrue(scheduler.register(new ShipHandle(new ShipKey(1L), ShipEpoch.INITIAL)));
        assertTrue(scheduler.register(new ShipHandle(new ShipKey(2L), ShipEpoch.INITIAL)));
        assertFalse(scheduler.register(new ShipHandle(new ShipKey(3L), ShipEpoch.INITIAL)));
        scheduler.unregister(new ShipKey(1L));
        assertTrue(scheduler.register(new ShipHandle(new ShipKey(3L), ShipEpoch.INITIAL)));
    }

    @Test
    @DisplayName("a stale handle or an unknown ship is refused with a fault")
    void staleHandleRefused() {
        CompartmentTopologyScheduler scheduler = scheduler();
        assertTrue(scheduler.register(HANDLE));
        CellWrite write = new CellWrite(new BlockCell(0, 0, 0), CellState.SOLID);
        assertEquals(
                Optional.of(CompartmentTopologyFault.SHIP_UNLOADED),
                scheduler.apply(new ShipHandle(new ShipKey(9L), ShipEpoch.INITIAL), write));
        scheduler.bumpEpoch(SHIP);
        assertEquals(
                Optional.of(CompartmentTopologyFault.EPOCH_MISMATCH),
                scheduler.apply(HANDLE, write));
        assertEquals(
                Optional.empty(),
                scheduler.apply(new ShipHandle(SHIP, scheduler.epoch(SHIP)), write));
    }

    @Test
    @DisplayName("a superseding edit cancels the in-flight job and the ship stays dirty")
    void supersedingEditCancelsInFlight() {
        CompartmentTopologyBudgets tiny = new CompartmentTopologyBudgets(
                "test-sync-starved", 2, TimeUnit.SECONDS.toNanos(2), 8_192, 4_096, 32, 1);
        CompartmentTopologyScheduler scheduler =
                new CompartmentTopologyScheduler(tiny, RegionGraphEngine::new);
        ManualExecutor executor = new ManualExecutor(4);
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2)) {
            scheduler.apply(HANDLE, write);
        }
        CompartmentTickResult first = scheduler.pumpP4(executor);
        assertEquals(1, first.submitted());
        assertTrue(scheduler.hasInFlight(SHIP));

        scheduler.apply(HANDLE, new CellWrite(new BlockCell(2, 2, 2), CellState.SOLID));
        assertFalse(scheduler.hasInFlight(SHIP));
        executor.runAll();
        CompartmentTickResult drained = scheduler.pumpP4(executor);
        assertTrue(drained.cancelled() >= 1);
        assertTrue(scheduler.published(SHIP).orElseThrow().dirty());
    }

    @Test
    @DisplayName("a completed result whose staleness key no longer matches is rejected")
    void staleResultRejected() {
        // Every superseding edit cancels its in-flight job, so the staleness key is defence in
        // depth: this test injects a completed job carrying an outdated key and proves the drain
        // refuses it rather than publishing an old topology.
        CompartmentTopologyScheduler scheduler = scheduler();
        ManualExecutor executor = new ManualExecutor(4);
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.hollowBox(
                new BlockCell(0, 0, 0), 5, 4, 4, CellState.SOLID)) {
            scheduler.apply(HANDLE, write);
        }
        CompartmentGrid live = scheduler.grid(SHIP).orElseThrow();
        CompartmentTopologyJob outdated = new CompartmentTopologyJob(
                new dev.voidcraft.model.atmosphere.CompartmentJobStalenessKey(
                        SHIP, scheduler.epoch(SHIP), live.version()),
                live.snapshot(),
                RegionGraphEngine.NAME,
                8_192,
                4_096,
                TimeUnit.SECONDS.toNanos(2));
        outdated.run();
        assertTrue(outdated.result().isPresent());
        scheduler.apply(HANDLE, new CellWrite(new BlockCell(2, 1, 1), CellState.SOLID));
        executor.inject(outdated);
        CompartmentTickResult drained = scheduler.pumpP4(executor);
        assertEquals(1, drained.stale());
        // The live topology still publishes from current state, never from the stale result.
        CompartmentPublishedView view = scheduler.published(SHIP).orElseThrow();
        assertEquals(
                3 * 2 * 2 - 1, view.compartments().values().iterator().next().volumeCells());
    }

    @Test
    @DisplayName("ownership-invalid ships publish an unsolvable view and skip topology work")
    void ownershipInvalidBlocksPublication() {
        CompartmentTopologyScheduler scheduler = scheduler();
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.hollowBox(
                new BlockCell(0, 0, 0), 5, 4, 4, CellState.SOLID)) {
            scheduler.apply(HANDLE, write);
        }
        scheduler.pumpP4(null);
        scheduler.markOwnershipInvalid(HANDLE);
        assertFalse(scheduler.published(SHIP).orElseThrow().ownershipValid());

        scheduler.apply(HANDLE, new CellWrite(new BlockCell(2, 1, 1), CellState.SOLID));
        CompartmentTickResult result = scheduler.pumpP4(null);
        assertEquals(0, result.published());
        assertFalse(scheduler.published(SHIP).orElseThrow().ownershipValid());

        scheduler.markOwnershipValid(HANDLE);
        CompartmentTickResult recovered = scheduler.pumpP4(null);
        assertEquals(1, recovered.published());
        assertTrue(scheduler.published(SHIP).orElseThrow().ownershipValid());
        assertFalse(scheduler.published(SHIP).orElseThrow().dirty());
    }

    @Test
    @DisplayName("a bounded executor refusal leaves the ship dirty for a later tick")
    void queueOverloadStaysDirty() {
        CompartmentTopologyBudgets tiny = new CompartmentTopologyBudgets(
                "test-sync-starved", 2, TimeUnit.SECONDS.toNanos(2), 8_192, 4_096, 32, 1);
        CompartmentTopologyScheduler scheduler =
                new CompartmentTopologyScheduler(tiny, RegionGraphEngine::new);
        ManualExecutor executor = new ManualExecutor(0);
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2)) {
            scheduler.apply(HANDLE, write);
        }
        CompartmentTickResult result = scheduler.pumpP4(executor);
        assertEquals(1, result.rejected());
        assertEquals(0, result.submitted());
        assertTrue(scheduler.dirty(SHIP));
    }

    @Test
    @DisplayName("a grid over the input bound defers instead of snapshotting")
    void oversizedGridDefers() {
        CompartmentTopologyBudgets tiny = new CompartmentTopologyBudgets(
                "test-tiny-input", 1, TimeUnit.MILLISECONDS.toNanos(4), 2, 4_096, 32, 8_192);
        CompartmentTopologyScheduler scheduler =
                new CompartmentTopologyScheduler(tiny, RegionGraphEngine::new);
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 2, 2)) {
            scheduler.apply(HANDLE, write);
        }
        CompartmentTickResult result = scheduler.pumpP4(null);
        assertEquals(0, result.published());
        assertEquals(0, result.submitted());
        assertEquals(1, result.remaining());
        assertTrue(scheduler.dirty(SHIP));
    }

    @Test
    @DisplayName("compartment ids survive an asynchronous publication and the next live one")
    void asyncPublicationKeepsIds() {
        // A one-visit sync budget starves the live engine so the async path must publish.
        CompartmentTopologyBudgets tiny = new CompartmentTopologyBudgets(
                "test-sync-starved", 2, TimeUnit.SECONDS.toNanos(2), 8_192, 4_096, 32, 1);
        CompartmentTopologyScheduler scheduler =
                new CompartmentTopologyScheduler(tiny, RegionGraphEngine::new);
        ManualExecutor executor = new ManualExecutor(4);
        assertTrue(scheduler.register(HANDLE));
        for (CellWrite write : CompartmentFixtures.roomGrid(new BlockCell(0, 0, 0), 3, 1, 1)) {
            scheduler.apply(HANDLE, write);
        }
        // Split the middle room so a minted id lands out of anchor order: a remint-from-one
        // worker would renumber the rooms after it, which is exactly what must not happen.
        for (int y = 1; y <= 3; y++) {
            for (int z = 1; z <= 3; z++) {
                scheduler.apply(HANDLE, new CellWrite(new BlockCell(6, y, z), CellState.SOLID));
            }
        }
        for (int tick = 0; tick < 400 && scheduler.dirty(SHIP); tick++) {
            scheduler.pumpP4(executor);
            executor.runAll();
        }
        java.util.Map<dev.voidcraft.model.atmosphere.CompartmentId, Integer> before =
                volumesById(scheduler);
        assertEquals(4, before.size());

        // A small edit lands; the async worker computes and publishes the repair.
        scheduler.apply(HANDLE, new CellWrite(new BlockCell(2, 2, 2), CellState.SOLID));
        int asyncPublished = 0;
        for (int tick = 0; tick < 400 && scheduler.dirty(SHIP); tick++) {
            CompartmentTickResult result = scheduler.pumpP4(executor);
            asyncPublished += result.published();
            executor.runAll();
        }
        assertTrue(asyncPublished >= 1);
        java.util.Map<dev.voidcraft.model.atmosphere.CompartmentId, Integer> afterAsync =
                volumesById(scheduler);
        for (var entry : before.entrySet()) {
            Integer volume = afterAsync.get(entry.getKey());
            assertTrue(volume != null,
                    entry.getKey() + " vanished across the async publication");
            assertTrue(Math.abs(volume - entry.getValue()) <= 1,
                    entry.getKey() + " volume moved " + entry.getValue() + " -> " + volume);
        }

        // The live engine then converges and republishes; ids must not flip again.
        for (int tick = 0; tick < 4_000 && scheduler.dirty(SHIP); tick++) {
            scheduler.pumpP4(executor);
            executor.runAll();
        }
        assertEquals(afterAsync, volumesById(scheduler),
                "live republication changed the id mapping the async publish used");
    }

    private static java.util.Map<dev.voidcraft.model.atmosphere.CompartmentId, Integer>
            volumesById(CompartmentTopologyScheduler scheduler) {
        java.util.Map<dev.voidcraft.model.atmosphere.CompartmentId, Integer> volumes =
                new java.util.TreeMap<>(
                        java.util.Comparator.comparingLong(
                                dev.voidcraft.model.atmosphere.CompartmentId::value));
        scheduler.published(SHIP).orElseThrow().compartments().forEach(
                (id, aggregates) -> volumes.put(id, aggregates.volumeCells()));
        return volumes;
    }

    @Test
    @DisplayName("a damage batch that shrinks the box does not publish a vacuum compartment")
    void batchBoundsShrinkPublishesNoPhantom() {
        ShipKey ship = new ShipKey(101L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        CompartmentTopologyScheduler scheduler = new CompartmentTopologyScheduler(
                CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
        assertTrue(scheduler.register(handle));
        List<RegionKey> shell = List.of(
                new RegionKey(0, 1, 1), new RegionKey(2, 1, 1),
                new RegionKey(1, 0, 1), new RegionKey(1, 2, 1),
                new RegionKey(1, 1, 0), new RegionKey(1, 1, 2));
        for (CellWrite write : CompartmentOracleEquivalenceTest.fillRegions(
                shell, CellState.SOLID)) {
            scheduler.apply(handle, write);
        }
        for (int tick = 0; tick < 200 && scheduler.dirty(ship); tick++) {
            scheduler.pumpP4(null);
        }
        assertEquals(1, scheduler.published(ship).orElseThrow().compartments().size());

        for (CellWrite write : CompartmentOracleEquivalenceTest.fillRegions(
                shell.subList(1, shell.size()), CellState.AIR)) {
            scheduler.apply(handle, write);
        }
        for (int tick = 0; tick < 200 && scheduler.dirty(ship); tick++) {
            scheduler.pumpP4(null);
        }
        CompartmentPublishedView view = scheduler.published(ship).orElseThrow();
        FullFloodOracle oracle = new FullFloodOracle();
        oracle.attach(scheduler.grid(ship).orElseThrow());
        oracle.drain(1 << 20);
        assertFalse(view.dirty());
        assertEquals(oracle.view().compartments().size(), view.compartments().size(),
                "the scheduler published a compartment the oracle does not see");
        assertEquals(Optional.empty(),
                view.lookup().compartmentAt(new BlockCell(12, 12, 12)));
    }

    @Test
    @DisplayName("migrating regions to a successor re-derives both ships")
    void migrateSplitsAShip() {
        CompartmentTopologyScheduler scheduler = scheduler();
        ShipHandle successor = new ShipHandle(new ShipKey(28L), ShipEpoch.INITIAL);
        assertTrue(scheduler.register(HANDLE));
        assertTrue(scheduler.register(successor));

        // Two sealed boxes far apart on one ship; the second box's regions migrate.
        for (CellWrite write : CompartmentFixtures.hollowBox(
                new BlockCell(0, 0, 0), 6, 6, 6, CellState.SOLID)) {
            scheduler.apply(HANDLE, write);
        }
        for (CellWrite write : CompartmentFixtures.hollowBox(
                new BlockCell(32, 0, 0), 6, 6, 6, CellState.SOLID)) {
            scheduler.apply(HANDLE, write);
        }
        scheduler.pumpP4(null);
        assertEquals(2, scheduler.published(SHIP).orElseThrow().compartments().size());

        List<RegionKey> moved = new ArrayList<>();
        for (RegionKey region : scheduler.grid(SHIP).orElseThrow().regions().keySet()) {
            if (region.x() >= 4) {
                moved.add(region);
            }
        }
        scheduler.migrate(HANDLE, successor, moved);
        scheduler.pumpP4(null);
        scheduler.pumpP4(null);
        CompartmentPublishedView remnant = scheduler.published(SHIP).orElseThrow();
        CompartmentPublishedView offspring =
                scheduler.published(successor.ship()).orElseThrow();
        assertEquals(1, remnant.compartments().size());
        assertEquals(1, offspring.compartments().size());
        assertEquals(64, remnant.compartments().values().iterator().next().volumeCells());
        assertEquals(64, offspring.compartments().values().iterator().next().volumeCells());
        assertFalse(remnant.dirty());
        assertFalse(offspring.dirty());
    }
}
