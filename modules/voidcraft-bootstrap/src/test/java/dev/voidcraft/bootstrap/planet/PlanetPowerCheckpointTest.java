package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerGraphPersistState;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerNode;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.power.FilePowerAllocationStore;
import dev.voidcraft.persistence.power.FilePowerStore;
import dev.voidcraft.persistence.power.PowerAllocationFrameCodec;
import dev.voidcraft.persistence.power.PowerAllocationPersister;
import dev.voidcraft.persistence.power.PowerAllocationStore;
import dev.voidcraft.persistence.power.PowerCheckpointCodec;
import dev.voidcraft.persistence.power.PowerCodec;
import dev.voidcraft.persistence.power.PowerPersister;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetPowerCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(3));
    private static final Id ID = new Id(new UUID(39, 3), 1);
    private static final PowerCheckpointCodec CODEC = new PowerCheckpointCodec();

    @Test
    void graphAndAllocationShare128ValuesAcrossAllCallsInATick(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 300)) {
            assertEquals(0, f.capture(0, 0).examined());
            for (int tick = 1; tick <= 7; tick++) {
                assertEquals(128, f.awaitPage(tick).examined());
                assertEquals(0, f.capture(128, tick).examined());
            }
            assertEquals(3, f.awaitPage(8).examined()); // 300 nodes + 299 edges + 300 stored values.
            var result = f.await(8);
            assertEquals(Progress.READY, result.progress());
            assertEquals(List.of("power", "power-alloc"),
                    result.checkpoints().stream().map(Checkpoint::participant).toList());
            assertEquals(PowerGraphPersistState.of(f.power.graph(SHIP).orElseThrow()),
                    CODEC.graph(result.checkpoints().get(0), SHIP));
            assertEquals(f.allocation.snapshotForPersist(SHIP).orElseThrow(),
                    CODEC.allocation(result.checkpoints().get(1), SHIP));
            assertEquals(result.checkpoints(), f.capture(128, 9).checkpoints());
        }
    }

    @Test
    void smallerCallsCannotResetTheTickAllowance(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 200)) {
            assertEquals(16, f.awaitPage(16, 1).examined());
            assertEquals(32, f.capture(32, 1).examined());
            assertEquals(80, f.capture(128, 1).examined());
            assertEquals(0, f.capture(128, 1).examined());
            assertEquals(128, f.capture(128, 2).examined());
            assertEquals(Fault.CONFLICT, f.capture(128, 1).fault(), "a backwards tick cannot renew the allowance");
        }
    }

    @Test
    void actualCombinedEncodedSizeIsRefusedBeforeEitherWrite(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 15_500)) {
            // The cheap lower-bound admission fits. Actual edge/energy widths push the combined bytes over 1 MiB.
            PlanetPowerCheckpoint.Capture result = null;
            for (long tick = 1; tick <= 1_200; tick++) {
                result = f.awaitPage(tick);
                assertTrue(result.examined() <= 128);
                if (result.progress() == Progress.REFUSED) { break; }
            }
            assertEquals(Fault.CAPACITY, result.fault());
            assertTrue(result.checkpoints().isEmpty());
            assertTrue(f.graphStore.load(SHIP).isEmpty());
            assertTrue(f.allocationStore.load(SHIP).isEmpty());
        }
    }

    @Test
    void mutationDuringPagedCaptureRefusesBothPayloadsAndHoldsWriters(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 200)) {
            assertEquals(128, f.awaitPage(1).examined());
            f.power.graph(SHIP).orElseThrow().apply(new PowerGraphMutation.SetNodeDamaged(new PowerNodeId(1), true));
            var result = f.capture(128, 2);
            assertEquals(Progress.REFUSED, result.progress());
            assertEquals(Fault.CONFLICT, result.fault());
            assertTrue(result.checkpoints().isEmpty());
            f.powerPersister.saveDirty(f.power);
            f.allocationPersister.saveDirty(f.allocation);
            assertTrue(f.graphStore.load(SHIP).isEmpty());
            assertTrue(f.allocationStore.load(SHIP).isEmpty());
        }
    }

    @Test
    void recoveryUsesOriginalPayloadsInsteadOfFreshLiveEnergy(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 2)) {
            f.retained = List.of(CODEC.graph(PowerGraphPersistState.of(f.power.graph(SHIP).orElseThrow()), 2),
                    CODEC.allocation(new PowerAllocationPersistState(SHIP,
                            Map.of(new PowerNodeId(1), 901), Map.of()), 2));
            var result = f.await(1);
            assertEquals(Progress.READY, result.progress());
            assertEquals(f.retained, result.checkpoints());
            assertEquals(Map.of(new PowerNodeId(1), 901), f.allocationStore.load(SHIP).orElseThrow().storedEnergy());
        }
    }

    @Test
    void partialOrWrongProvenanceRecoveryNeverStartsWrites(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 2)) {
            var graph = CODEC.graph(PowerGraphPersistState.of(f.power.graph(SHIP).orElseThrow()), 2);
            f.retained = List.of(graph);
            assertEquals(Fault.CONFLICT, f.capture(128, 1).fault());
            f.retained = List.of(new Checkpoint("power", 2, "power/40", graph.payload()),
                    CODEC.allocation(new PowerAllocationPersistState(SHIP, Map.of(), Map.of()), 2));
            assertEquals(Fault.CONFLICT, f.capture(128, 2).fault());
            assertTrue(f.graphStore.load(SHIP).isEmpty());
            assertTrue(f.allocationStore.load(SHIP).isEmpty());
        }
    }

    @Test
    void lateStorageCompletionCannotReviveTimedOutCheckpoint(@TempDir Path directory) throws Exception {
        try (var f = new Fixture(directory, 1)) {
            f.allocationStore.block = true;
            f.awaitPage(1);
            assertTrue(f.allocationStore.entered.await(2, TimeUnit.SECONDS));
            f.clock.set(TimeUnit.SECONDS.toNanos(11));
            assertEquals(Fault.TIMEOUT, f.capture(0, 2).fault());
            assertThrows(IllegalStateException.class, () -> f.checkpoint.release(ID, HANDLE));
            f.allocationStore.proceed.countDown();
            assertTrue(f.allocationStore.finished.await(2, TimeUnit.SECONDS));
            assertEquals(Fault.TIMEOUT, f.capture(0, 3).fault());
            assertTrue(f.capture(0, 4).checkpoints().isEmpty());
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ComponentRegistry components = new ComponentRegistry(new ComponentTypeCatalog());
        final PowerNetworkSystem power = new PowerNetworkSystem(components,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        final PowerAllocationSystem allocation = new PowerAllocationSystem(components, power);
        final FilePowerStore graphStore;
        final BlockingAllocationStore allocationStore;
        final PowerPersister powerPersister;
        final java.util.concurrent.ExecutorService writer = Executors.newSingleThreadExecutor();
        final PowerAllocationPersister allocationPersister;
        final AtomicLong clock = new AtomicLong();
        final PlanetPowerCheckpoint checkpoint;
        List<Checkpoint> retained = List.of();

        Fixture(Path directory, int nodes) {
            graphStore = new FilePowerStore(directory.resolve("power"), new PowerCodec());
            allocationStore = new BlockingAllocationStore(directory.resolve("power-alloc"));
            powerPersister = PowerPersister.offThread(graphStore, 20);
            allocationPersister = new PowerAllocationPersister(allocationStore, writer);
            var transition = new ShipLifecycleTransition(new ShipHandle(SHIP, ShipEpoch.INITIAL), HANDLE,
                    ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(0));
            power.onLifecycleTransition(transition);
            allocation.onLifecycleTransition(transition);
            var graph = power.graph(SHIP).orElseThrow();
            var stored = new LinkedHashMap<PowerNodeId, Integer>();
            for (int n = 1; n <= nodes; n++) {
                var id = new PowerNodeId(n);
                graph.apply(new PowerGraphMutation.AddNode(new PowerNode(id, SHIP,
                        new BlockCell(n, 0, 0), PowerNodeRole.STORAGE, 100, false)));
                stored.put(id, 39);
                if (n > 1) {
                    graph.apply(new PowerGraphMutation.AddEdge(new PowerEdge(new PowerEdgeId(n - 1),
                            new PowerNodeId(n - 1), id, 10, true, false)));
                }
            }
            allocation.install(new PowerAllocationPersistState(SHIP, stored, Map.of()));
            checkpoint = new PlanetPowerCheckpoint(power, allocation, powerPersister, allocationPersister, clock::get);
        }

        PlanetPowerCheckpoint.Capture capture(int budget, long tick) {
            return checkpoint.capture(ID, HANDLE, retained, budget, new TickStamp(tick));
        }

        PlanetPowerCheckpoint.Capture awaitPage(long tick) throws Exception {
            return awaitPage(128, tick);
        }

        PlanetPowerCheckpoint.Capture awaitPage(int budget, long tick) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < deadline) {
                var result = capture(budget, tick);
                if (result.examined() > 0 || result.progress() != Progress.PENDING) { return result; }
                Thread.sleep(1);
            }
            throw new AssertionError("power checkpoint did not capture a page");
        }

        PlanetPowerCheckpoint.Capture await(long tick) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            while (System.nanoTime() < deadline) {
                var result = capture(0, tick);
                if (result.progress() != Progress.PENDING) { return result; }
                Thread.sleep(1);
            }
            throw new AssertionError("power checkpoint storage did not finish");
        }

        @Override public void close() throws Exception {
            allocationStore.proceed.countDown();
            writer.shutdown();
            assertTrue(writer.awaitTermination(3, TimeUnit.SECONDS));
            powerPersister.flush(power);
            checkpoint.release(ID, HANDLE);
        }
    }

    private static final class BlockingAllocationStore implements PowerAllocationStore {
        final FilePowerAllocationStore delegate;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch proceed = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        volatile boolean block;
        BlockingAllocationStore(Path path) {
            delegate = new FilePowerAllocationStore(path, new PowerAllocationFrameCodec());
        }
        @Override public Optional<PowerAllocationPersistState> load(ShipKey ship) { return delegate.load(ship); }
        @Override public Optional<PowerAllocationPersistState> loadForTransfer(ShipKey ship) {
            return delegate.loadForTransfer(ship);
        }
        @Override public void save(PowerAllocationPersistState state) {
            entered.countDown();
            try {
                if (block && !proceed.await(3, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("test release missing");
                }
                delegate.save(state);
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt(); throw new IllegalStateException(failure);
            } finally { finished.countDown(); }
        }
        @Override public void delete(ShipKey ship) { delegate.delete(ship); }
        @Override public List<PowerAllocationPersistState> loadAll() { return delegate.loadAll(); }
    }
}
