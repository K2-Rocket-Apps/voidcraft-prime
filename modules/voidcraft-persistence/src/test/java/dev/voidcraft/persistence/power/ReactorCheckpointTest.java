package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorCapture;
import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentEvent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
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
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReactorCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final Id ID = new Id(new UUID(39, 5), 1);
    private static final ReactorCheckpointCodec CODEC = new ReactorCheckpointCodec();

    @Test
    void workerRetainsEveryStockAndCounterFromOwnedPagesOnlyAfterAcknowledgement(@TempDir Path path) {
        var jobs = new ArrayDeque<Runnable>();
        var store = new FileReactorStore(path, new ReactorFrameCodec());
        var persister = new ReactorPersister(store, jobs::add);
        var original = hot(SHIP);
        var captured = captured(original);
        var barrier = persister.fenceForTransfer(ID, SHIP).toCompletableFuture();
        assertFalse(barrier.isDone());
        jobs.remove().run();
        var checkpoint = persister.retainTransferCheckpoint(ID, captured, 3, CODEC).toCompletableFuture();
        assertFalse(checkpoint.isDone());
        assertTrue(store.loadForTransfer(SHIP).isEmpty());
        CompletableFuture.runAsync(jobs.remove()).join();
        assertEquals(original, CODEC.decode(checkpoint.join(), SHIP));
        assertEquals(3, checkpoint.join().generation());
        assertEquals("reactor/39", checkpoint.join().provenance());
        assertEquals(original, store.loadForTransfer(SHIP).orElseThrow());
        assertThrows(IllegalStateException.class,
                () -> persister.retainTransferCheckpoint(ID, captured, 3, CODEC));
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void heldStateCannotBeSavedAcknowledgedReinstalledOrRetired(@TempDir Path path) {
        var jobs = new ArrayDeque<Runnable>();
        var store = new FileReactorStore(path, new ReactorFrameCodec());
        var persister = new ReactorPersister(store, jobs::add);
        var registry = new ComponentRegistry(new ComponentTypeCatalog());
        PowerTypes.registerInto(registry.catalog());
        var graph = new PowerNetworkSystem(registry,
                new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        var system = new ReactorThermalSystem(registry, graph, new PowerAllocationSystem(registry, graph),
                ReactorTuning.defaults(), Optional.empty());
        var original = hot(SHIP);
        system.install(original);
        var initial = new ShipHandle(SHIP, ShipEpoch.INITIAL);
        var discovered = new ShipHandle(SHIP, initial.epoch().next());
        var active = new ShipHandle(SHIP, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(initial, discovered, ShipLifecycleState.UNTRACKED,
                ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1)));
        system.onLifecycleTransition(new ShipLifecycleTransition(discovered, active, ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, new TickStamp(2)));
        store.save(original);
        persister.fenceForTransfer(ID, SHIP);
        var component = registry.register(SHIP, PowerTypes.GENERATOR,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)), new ComponentHealth(1, 1),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.GENERATOR, 64, 16, true)), ComponentCause.FIXTURE,
                new TickStamp(2)).orElseThrow();
        system.onComponentEvent(new ComponentEvent.Removed(component, new TickStamp(3), ComponentCause.DAMAGE));
        assertEquals(1, system.snapshotDirty().size());
        persister.saveDirty(system);
        assertEquals(1, system.snapshotDirty().size(), "held state must not be acknowledged");
        assertEquals(original, store.loadForTransfer(SHIP).orElseThrow());
        assertEquals(0, persister.loadAll(system), "ordinary boot installation cannot replace held live state");
        assertTrue(system.snapshotDirty().get(0).reactors().isEmpty());
        system.onLifecycleTransition(new ShipLifecycleTransition(active,
                new ShipHandle(SHIP, active.epoch().next()), ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(4)));
        persister.saveDirty(system);
        assertTrue(system.retired().contains(SHIP));
        assertTrue(store.loadForTransfer(SHIP).isPresent());
        assertThrows(IllegalStateException.class, () -> persister.releaseTransferFence(ID, SHIP));
        jobs.remove().run();
        persister.releaseTransferFence(ID, SHIP);
        persister.saveDirty(system);
        assertTrue(store.loadForTransfer(SHIP).isEmpty());
    }

    @Test
    void recoveryRetainsOriginalGenerationAndChecksInnerAndOuterOwner(@TempDir Path path) {
        var store = new FileReactorStore(path, new ReactorFrameCodec());
        var persister = new ReactorPersister(store);
        var original = CODEC.encode(hot(SHIP), 2);
        store.save(new ReactorPersistState(SHIP, Map.of(), Map.of(), Map.of()));
        persister.fenceForTransfer(ID, SHIP).toCompletableFuture().join();
        assertEquals(original, persister.restoreTransferCheckpoint(ID, SHIP, original, CODEC)
                .toCompletableFuture().join());
        assertEquals(hot(SHIP), store.loadForTransfer(SHIP).orElseThrow());
        var foreign = CODEC.encode(hot(new ShipKey(40)), 2);
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(foreign, SHIP));
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(
                new Checkpoint("reactor", 2, "reactor/39", foreign.payload()), SHIP));
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void corruptExistingFileCannotBeOverwrittenOrAutomaticallyRetried(@TempDir Path path) throws Exception {
        Path file = path.resolve("ship-39.dat");
        byte[] corrupt = {3, 9};
        Files.write(file, corrupt);
        var persister = new ReactorPersister(new FileReactorStore(path, new ReactorFrameCodec()));
        persister.fenceForTransfer(ID, SHIP).toCompletableFuture().join();
        assertThrows(CompletionException.class, () -> persister.retainTransferCheckpoint(
                ID, captured(hot(SHIP)), 3, CODEC).toCompletableFuture().join());
        assertThrows(IllegalStateException.class,
                () -> persister.retainTransferCheckpoint(ID, captured(hot(SHIP)), 3, CODEC));
        assertArrayEquals(corrupt, Files.readAllBytes(file));
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void selectedReadRefusesOversizeImpossibleCountsDuplicatesNegativeStocksAndForeignFiles(@TempDir Path path)
            throws Exception {
        var store = new FileReactorStore(path, new ReactorFrameCodec());
        store.save(hot(SHIP));
        Files.write(path.resolve("ship-40.dat"), new byte[] {1});
        assertEquals(hot(SHIP), store.loadForTransfer(SHIP).orElseThrow(), "no whole-directory scan");
        byte[] impossible = new ReactorFrameCodec().encode(hot(SHIP));
        ByteBuffer.wrap(impossible).putInt(28, Integer.MAX_VALUE);
        checksum(impossible);
        var states = new LinkedHashMap<>(hot(SHIP).reactors());
        states.put(new PowerNodeId(2), states.get(new PowerNodeId(1)));
        byte[] duplicate = new ReactorFrameCodec().encode(new ReactorPersistState(SHIP, states, Map.of(), Map.of()));
        ByteBuffer.wrap(duplicate).putLong(32 + 37, 1);
        checksum(duplicate);
        byte[] negative = new ReactorFrameCodec().encode(
                new ReactorPersistState(SHIP, Map.of(), Map.of(new PowerNodeId(1), -1), Map.of()));
        byte[] newer = new ReactorFrameCodec().encode(hot(SHIP));
        ByteBuffer.wrap(newer).putInt(8, 2);
        checksum(newer);
        Path file = path.resolve("ship-39.dat");
        for (byte[] bytes : List.of(new byte[ReactorCheckpointCodec.MAX_BYTES + 1], impossible, duplicate, negative,
                newer, new ReactorFrameCodec().encode(hot(new ShipKey(40))))) {
            Files.write(file, bytes);
            assertThrows(RuntimeException.class, () -> store.loadForTransfer(SHIP));
            assertArrayEquals(bytes, Files.readAllBytes(file));
        }
    }

    @Test
    void flattenedPagesRefuseDuplicateKeysAndOversizeBeforeAllocatingCombinedMaps() {
        var original = captured(hot(SHIP));
        var page = original.pages().get(0);
        assertThrows(IllegalArgumentException.class, () -> new ReactorCheckpointCodec.Captured(
                SHIP, List.of(page, page)).flatten());
        assertThrows(IllegalArgumentException.class, () -> new ReactorCheckpointCodec.Captured(
                SHIP, java.util.Collections.nCopies(100_000, page)).flatten());
        assertThrows(IllegalArgumentException.class, () -> CODEC.encode(hot(SHIP), 0));
        assertEquals(hot(SHIP), original.flatten());
    }

    private static ReactorCheckpointCodec.Captured captured(ReactorPersistState state) {
        return new ReactorCheckpointCodec.Captured(state.ship(), List.of(
                new ReactorCapture.Page(state.reactors(), state.breakerStress(), Map.of()),
                new ReactorCapture.Page(Map.of(), Map.of(), state.unprotectedTicks())));
    }

    private static ReactorPersistState hot(ShipKey ship) {
        return new ReactorPersistState(ship, Map.of(new PowerNodeId(1),
                new ReactorState(ReactorMode.SCRAMMED, 0, -1, 870, 340, 700, 6, 0)),
                Map.of(new PowerNodeId(9), 833), Map.of(4L, 2));
    }

    private static void checksum(byte[] bytes) {
        var crc = new CRC32();
        crc.update(bytes, 8, bytes.length - 8);
        ByteBuffer.wrap(bytes).putLong(crc.getValue());
    }
}
