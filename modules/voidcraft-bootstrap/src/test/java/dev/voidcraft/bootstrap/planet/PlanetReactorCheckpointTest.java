package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.power.FileReactorStore;
import dev.voidcraft.persistence.power.ReactorCheckpointCodec;
import dev.voidcraft.persistence.power.ReactorFrameCodec;
import dev.voidcraft.persistence.power.ReactorPersister;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetReactorCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(3));
    private static final Id ID = new Id(new UUID(39, 6), 1);
    private static final ReactorCheckpointCodec CODEC = new ReactorCheckpointCodec();

    @Test
    void allThreeMapsShareTheTickBudgetAndOnlyAcknowledgedBytesBecomeReady(@TempDir Path path) {
        var f = new Fixture(path, stocks(100));
        assertEquals(0, f.capture(0, 1).examined());
        assertTrue(f.jobs.isEmpty());
        assertEquals(Progress.PENDING, f.capture(16, 1).progress());
        f.nextJob();
        assertEquals(16, f.capture(16, 1).examined());
        assertEquals(32, f.capture(32, 1).examined());
        assertEquals(80, f.capture(128, 1).examined());
        assertEquals(0, f.capture(128, 1).examined());
        assertTrue(f.jobs.isEmpty());
        assertEquals(128, f.capture(128, 2).examined());
        var lastPage = f.capture(128, 3);
        assertEquals(44, lastPage.examined());
        assertEquals(Progress.PENDING, lastPage.progress());
        assertTrue(f.store.loadForTransfer(SHIP).isEmpty());
        assertEquals(1, f.jobs.size());
        assertThrows(IllegalStateException.class, () -> f.participant.release(ID, HANDLE));
        f.nextJob();
        var result = f.capture(0, 3);
        assertEquals(Progress.READY, result.progress());
        assertEquals(stocks(100), CODEC.decode(result.checkpoint().orElseThrow(), SHIP));
        assertEquals(stocks(100), f.store.loadForTransfer(SHIP).orElseThrow());
        assertEquals(3, result.checkpoint().orElseThrow().generation());
        assertEquals(result, f.capture(0, 4));
        assertTrue(f.jobs.isEmpty(), "polling a ready checkpoint must not repeat its write");
        f.participant.release(ID, HANDLE);
    }

    @Test
    void replacingEvenEqualStocksInvalidatesCaptureAndKeepsOrdinaryWritersHeld(@TempDir Path path) {
        var f = new Fixture(path, stocks(100));
        f.capture(128, 1); f.nextJob();
        assertEquals(128, f.capture(128, 1).examined());
        f.system.install(stocks(100));
        assertEquals(Fault.CONFLICT, f.capture(128, 2).fault());
        assertTrue(f.jobs.isEmpty());
        f.persister.saveDirty(f.system);
        assertTrue(f.store.loadForTransfer(SHIP).isEmpty());
        f.participant.release(ID, HANDLE);
    }

    @Test
    void acknowledgedCheckpointStillRequiresTheSameLiveGeneration(@TempDir Path path) {
        var f = new Fixture(path, stocks(1));
        f.capture(128, 1); f.nextJob(); f.capture(128, 1); f.nextJob();
        assertEquals(Progress.READY, f.capture(0, 2).progress());
        f.system.onLifecycleTransition(new ShipLifecycleTransition(HANDLE,
                new ShipHandle(SHIP, HANDLE.epoch().next()), ShipLifecycleState.ACTIVE, ShipLifecycleState.RECONCILING,
                LifecycleReason.DIMENSION_CHANGED, new TickStamp(3)));
        assertEquals(Fault.CONFLICT, f.capture(0, 3).fault());
        assertTrue(f.capture(0, 3).checkpoint().isEmpty());
        assertTrue(f.jobs.isEmpty());
        f.participant.release(ID, HANDLE);
    }

    @Test
    void restoreKeepsOriginalGenerationAndDoesNotInstallOverLiveState(@TempDir Path path) {
        var f = new Fixture(path, stocks(100));
        f.retained = Optional.of(CODEC.encode(stocks(1), 2));
        f.capture(1, 1); f.nextJob();
        assertEquals(0, f.capture(0, 2).examined());
        f.nextJob();
        var ready = f.capture(0, 2);
        assertEquals(Progress.READY, ready.progress());
        assertEquals(f.retained, ready.checkpoint());
        assertEquals(stocks(1), f.store.loadForTransfer(SHIP).orElseThrow());
        assertEquals(300, f.system.captureForPersist(SHIP).orElseThrow().size());
        f.participant.release(ID, HANDLE);
    }

    @Test
    void lateAcknowledgementCannotReviveTimeoutOrPermitEarlyRelease(@TempDir Path path) {
        var f = new Fixture(path, stocks(1));
        f.capture(128, 1); f.nextJob(); f.capture(128, 1);
        f.clock.set(TimeUnit.SECONDS.toNanos(11));
        assertEquals(Fault.TIMEOUT, f.capture(0, 2).fault());
        assertThrows(IllegalStateException.class, () -> f.participant.release(ID, HANDLE));
        f.nextJob();
        assertEquals(Fault.TIMEOUT, f.capture(0, 3).fault());
        assertTrue(f.capture(0, 3).checkpoint().isEmpty());
        f.participant.release(ID, HANDLE);
    }

    @Test
    void deadlineIncludesSynchronousSubmissionAndUninitializedStateNeverMeansEmpty(@TempDir Path path) {
        var f = new Fixture(path, stocks(1));
        var slow = new ReactorPersister(f.store, work -> {
            f.clock.addAndGet(TimeUnit.SECONDS.toNanos(11)); work.run();
        });
        var participant = new PlanetReactorCheckpoint(f.system, slow, f.clock::get);
        assertEquals(Fault.TIMEOUT, participant.capture(ID, HANDLE, Optional.empty(), 128, new TickStamp(1)).fault());
        assertTrue(f.store.loadForTransfer(SHIP).isEmpty());
        participant.release(ID, HANDLE);
        f.system.uninstall(SHIP);
        assertEquals(Fault.UNKNOWN, f.capture(128, 1).fault());
        assertTrue(f.jobs.isEmpty());
    }

    @Test
    void exactEncodedSizeRefusesBeforeStorageWrite(@TempDir Path path) {
        var f = new Fixture(path, stocks(18_000));
        f.capture(128, 1); f.nextJob();
        PlanetReactorCheckpoint.Capture result = null;
        for (int tick = 1; tick <= 1_200; tick++) {
            result = f.capture(128, tick);
            assertTrue(result.examined() <= 128);
            if (result.progress() == Progress.REFUSED) { break; }
        }
        assertEquals(Fault.CAPACITY, result.fault());
        assertTrue(f.jobs.isEmpty());
        assertTrue(f.store.loadForTransfer(SHIP).isEmpty());
        f.participant.release(ID, HANDLE);
    }

    @Test
    void newerSchemaIsNamedAndPreservedWithoutRetry(@TempDir Path path) throws Exception {
        var f = new Fixture(path, stocks(1));
        byte[] bytes = new ReactorFrameCodec().encode(stocks(1));
        ByteBuffer.wrap(bytes).putInt(8, 2);
        var crc = new CRC32(); crc.update(bytes, 8, bytes.length - 8);
        ByteBuffer.wrap(bytes).putLong(crc.getValue());
        Path file = path.resolve("ship-39.dat"); Files.write(file, bytes);
        f.capture(128, 1); f.nextJob(); f.capture(128, 1); f.nextJob();
        assertEquals(Fault.UNSUPPORTED_SCHEMA, f.capture(0, 2).fault());
        assertEquals(Fault.UNSUPPORTED_SCHEMA, f.capture(0, 3).fault());
        assertTrue(f.jobs.isEmpty());
        assertArrayEquals(bytes, Files.readAllBytes(file));
        f.participant.release(ID, HANDLE);
    }

    @Test
    void rejectsForeignClaimsBackwardsTicksAndOtherThreads(@TempDir Path path) {
        var f = new Fixture(path, stocks(1));
        f.retained = Optional.of(CODEC.encode(stocks(1), 4));
        assertEquals(Fault.CONFLICT, f.capture(128, 1).fault());
        f.retained = Optional.of(new Checkpoint("reactor", 2, "reactor/40", f.retained.orElseThrow().payload()));
        assertEquals(Fault.CONFLICT, f.capture(128, 1).fault());
        assertTrue(f.jobs.isEmpty());
        f.retained = Optional.empty();
        var failure = assertThrows(CompletionException.class,
                () -> CompletableFuture.runAsync(() -> f.capture(128, 1)).join());
        assertTrue(failure.getCause() instanceof IllegalStateException);
        assertTrue(f.jobs.isEmpty());
        f.capture(128, 5); f.nextJob();
        assertEquals(Fault.CONFLICT, f.participant.capture(new Id(ID.journal(), 2), HANDLE,
                Optional.empty(), 128, new TickStamp(5)).fault());
        assertEquals(Fault.CONFLICT, f.capture(128, 4).fault());
        assertTrue(f.jobs.isEmpty());
        f.participant.release(ID, HANDLE);
    }

    private static ReactorPersistState stocks(int count) {
        var reactors = new LinkedHashMap<PowerNodeId, ReactorState>();
        var stress = new LinkedHashMap<PowerNodeId, Integer>();
        var unprotected = new LinkedHashMap<Long, Integer>();
        for (int i = 1; i <= count; i++) {
            var node = new PowerNodeId(i);
            reactors.put(node, new ReactorState(ReactorMode.SCRAMMED, 0, -1, 870, 340, 700, 6, 0));
            stress.put(node, 833); unprotected.put((long) i, 2);
        }
        return new ReactorPersistState(SHIP, reactors, stress, unprotected);
    }

    private static final class Fixture {
        final ReactorThermalSystem system;
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final AtomicLong clock = new AtomicLong();
        final FileReactorStore store;
        final ReactorPersister persister;
        final PlanetReactorCheckpoint participant;
        Optional<Checkpoint> retained = Optional.empty();
        Fixture(Path path, ReactorPersistState state) {
            var registry = new ComponentRegistry(new ComponentTypeCatalog());
            var graph = new PowerNetworkSystem(registry,
                    new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            system = new ReactorThermalSystem(registry, graph, new PowerAllocationSystem(registry, graph),
                    ReactorTuning.defaults(), Optional.empty());
            system.install(state);
            var initial = new ShipHandle(SHIP, ShipEpoch.INITIAL);
            var discovered = new ShipHandle(SHIP, initial.epoch().next());
            system.onLifecycleTransition(new ShipLifecycleTransition(initial, discovered, ShipLifecycleState.UNTRACKED,
                    ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1)));
            system.onLifecycleTransition(new ShipLifecycleTransition(discovered, HANDLE, ShipLifecycleState.DISCOVERED,
                    ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(2)));
            store = new FileReactorStore(path, new ReactorFrameCodec());
            persister = new ReactorPersister(store, jobs::add);
            participant = new PlanetReactorCheckpoint(system, persister, clock::get);
        }
        PlanetReactorCheckpoint.Capture capture(int budget, long tick) {
            return participant.capture(ID, HANDLE, retained, budget, new TickStamp(tick));
        }
        void nextJob() { CompletableFuture.runAsync(jobs.remove()).join(); }
    }
}
