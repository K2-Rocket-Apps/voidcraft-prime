package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #16 persistence: stored energy and priorities round-trip; corrupt or newer bytes are
 * refused without deleting the file.
 */
class PowerAllocationPersistenceTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final TickStamp TICK = new TickStamp(1L);

    @Test
    void transferRetainsEnergyAndPriorityWhileOrdinarySavesAndRetirementStayFenced(@TempDir Path directory) {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(39);
        ShipHandle active = admitReturning(fixture, ship);
        register(fixture.registry(), ship, PowerTypes.GENERATOR, 0, 64);
        register(fixture.registry(), ship, PowerTypes.STORAGE, 1, 32);
        var consumer = register(fixture.registry(), ship, PowerTypes.CONSUMER, 2, 8);
        drain(fixture.topology(), ship);
        fixture.allocation().setPriority(active, consumer.key(), PowerPriority.CRITICAL).orElseThrow();
        fixture.allocation().solve(active, TICK).orElseThrow();
        var captured = fixture.allocation().snapshotForPersist(ship).orElseThrow();
        assertEquals(List.of(32), List.copyOf(captured.storedEnergy().values()));
        var jobs = new ArrayDeque<Runnable>();
        var store = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        var persister = new PowerAllocationPersister(store, jobs::add);
        var id = new Id(new UUID(39, 1), 1);
        var barrier = persister.fenceForTransfer(id, ship).toCompletableFuture();
        assertThrows(IllegalStateException.class, () -> persister.writeTransferCheckpoint(id, captured));
        assertEquals(1, jobs.size());
        jobs.remove().run();
        assertTrue(barrier.isDone());
        var write = persister.writeTransferCheckpoint(id, captured).toCompletableFuture();
        assertThrows(IllegalStateException.class, () -> persister.releaseTransferFence(id, ship));
        jobs.remove().run();
        assertTrue(write.isDone());
        fixture.allocation().setPriority(active, consumer.key(), PowerPriority.LOW).orElseThrow();
        persister.saveDirty(fixture.allocation());
        assertEquals(captured, store.load(ship).orElseThrow());
        assertEquals(1, fixture.allocation().snapshotDirty().size(), "a skipped capture is never acknowledged");

        ShipHandle retired = new ShipHandle(ship, active.epoch().next());
        fixture.allocation().onLifecycleTransition(new ShipLifecycleTransition(active, retired,
                ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED, TICK));
        persister.saveDirty(fixture.allocation());
        assertEquals(captured, store.load(ship).orElseThrow());
        assertTrue(fixture.allocation().retired().contains(ship));
        assertThrows(IllegalStateException.class,
                () -> persister.releaseTransferFence(new Id(id.journal(), 2), ship));
        persister.releaseTransferFence(id, ship);
        persister.saveDirty(fixture.allocation());
        assertTrue(store.load(ship).isEmpty());
    }

    @Test
    void failedAllocationCheckpointRemainsFencedAndOtherShipsStillSave(@TempDir Path directory) {
        Fixture fixture = Fixture.create();
        ShipKey held = new ShipKey(39);
        ShipKey other = new ShipKey(40);
        for (ShipKey ship : List.of(held, other)) {
            var handle = admitReturning(fixture, ship);
            register(fixture.registry(), ship, PowerTypes.GENERATOR, 0, 64);
            register(fixture.registry(), ship, PowerTypes.STORAGE, 1, 32);
            drain(fixture.topology(), ship);
            fixture.allocation().solve(handle, TICK).orElseThrow();
        }
        var fileStore = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        int[] attempts = {0};
        var store = new PowerAllocationStore() {
            public Optional<PowerAllocationPersistState> load(ShipKey ship) { return fileStore.load(ship); }
            public List<PowerAllocationPersistState> loadAll() { return fileStore.loadAll(); }
            public void delete(ShipKey ship) { fileStore.delete(ship); }
            public void save(PowerAllocationPersistState state) {
                if (state.ship().equals(held)) { attempts[0]++; throw new IllegalStateException("disk failed"); }
                fileStore.save(state);
            }
        };
        var persister = new PowerAllocationPersister(store);
        var id = new Id(new UUID(39, 1), 1);
        persister.fenceForTransfer(id, held);
        var captured = fixture.allocation().snapshotForPersist(held).orElseThrow();
        assertTrue(persister.writeTransferCheckpoint(id, captured).toCompletableFuture().isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> persister.writeTransferCheckpoint(id, captured));
        persister.saveDirty(fixture.allocation());
        assertEquals(1, attempts[0], "an ordinary save must not retry an unresolved checkpoint");
        assertEquals(List.of(held), fixture.allocation().snapshotDirty().stream()
                .map(PowerAllocationPersistState::ship).toList());
        assertTrue(fileStore.load(other).isPresent());
    }

    @Test
    void roundTripPreservesStoredEnergyAndPriority(@TempDir Path directory) {
        Fixture original = Fixture.create();
        ShipKey ship = new ShipKey(16L);
        admit(original, ship);
        register(original.registry(), ship, PowerTypes.GENERATOR, 0, 64);
        register(original.registry(), ship, PowerTypes.STORAGE, 1, 32);
        register(original.registry(), ship, PowerTypes.CONSUMER, 2, 8);
        drain(original.topology(), ship);
        original.allocation().solve(handle(original.topology(), ship), TICK).orElseThrow();
        PowerAllocationPersister persister = new PowerAllocationPersister(
                new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec()));
        persister.saveDirty(original.allocation());
        assertTrue(original.allocation().snapshotDirty().isEmpty());

        Fixture restored = Fixture.create();
        assertEquals(1, persister.loadAll(restored.allocation()));
        register(restored.registry(), ship, PowerTypes.GENERATOR, 0, 64);
        register(restored.registry(), ship, PowerTypes.STORAGE, 1, 32);
        register(restored.registry(), ship, PowerTypes.CONSUMER, 2, 8);
        admit(restored, ship);
        drain(restored.topology(), ship);
        var restoredView = restored.allocation()
                .solve(handle(restored.topology(), ship), new TickStamp(2L))
                .orElseThrow();
        assertEquals(32, restoredView.storedEnergy().values().iterator().next());
        var restoredFlow = restoredView.flows().values().iterator().next();
        assertEquals(0, restoredFlow.storageCharge(),
                "restored stored energy must skip the first-charge, not replay it");
        assertEquals(56, restoredFlow.unused());
    }

    @Test
    void roundTripPreservesPriorityShedding(@TempDir Path directory) {
        Fixture original = Fixture.create();
        ShipKey ship = new ShipKey(17L);
        admit(original, ship);
        register(original.registry(), ship, PowerTypes.GENERATOR, 0, 10);
        var first = register(original.registry(), ship, PowerTypes.CONSUMER, 1, 8);
        var second = register(original.registry(), ship, PowerTypes.CONSUMER, 2, 8);
        drain(original.topology(), ship);
        original.allocation().setPriority(
                handle(original.topology(), ship), first.key(), PowerPriority.LOW);
        original.allocation().setPriority(
                handle(original.topology(), ship), second.key(), PowerPriority.HIGH);
        original.allocation().solve(handle(original.topology(), ship), TICK).orElseThrow();
        PowerAllocationPersister persister = new PowerAllocationPersister(
                new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec()));
        persister.saveDirty(original.allocation());

        Fixture restored = Fixture.create();
        assertEquals(1, persister.loadAll(restored.allocation()));
        register(restored.registry(), ship, PowerTypes.GENERATOR, 0, 10);
        var restoredFirst = register(restored.registry(), ship, PowerTypes.CONSUMER, 1, 8);
        var restoredSecond = register(restored.registry(), ship, PowerTypes.CONSUMER, 2, 8);
        admit(restored, ship);
        drain(restored.topology(), ship);
        var view = restored.allocation()
                .solve(handle(restored.topology(), ship), new TickStamp(2L))
                .orElseThrow();
        assertEquals(2, view.consumers().get(PowerNodeId.ofComponent(restoredFirst.key())).served());
        assertEquals(8, view.consumers().get(PowerNodeId.ofComponent(restoredSecond.key())).served());
    }

    @Test
    void corruptBytesAreRefusedWithoutDeletingTheFile(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("ship-1.dat");
        Files.createDirectories(directory);
        Files.write(file, new byte[] {1, 2, 3, 4});
        FilePowerAllocationStore store =
                new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        assertThrows(CorruptPowerDataException.class, () -> store.load(new ShipKey(1L)));
        assertTrue(Files.exists(file));
    }

    @Test
    void codecRoundTripPreservesMaps() {
        PowerAllocationPersistState state = new PowerAllocationPersistState(
                new ShipKey(3L),
                Map.of(new PowerNodeId(9L), 12),
                Map.of(new PowerNodeId(4L), PowerPriority.CRITICAL));
        PowerAllocationFrameCodec codec = new PowerAllocationFrameCodec();
        PowerAllocationPersistState decoded = codec.decode(codec.encode(state));
        assertEquals(state, decoded);
    }

    @Test
    void newerSchemaVersionIsRefusedAndTheFileIsLeftInPlace(@TempDir Path directory)
            throws Exception {
        Path file = directory.resolve("ship-11.dat");
        Files.createDirectories(directory);
        Files.write(file, PowerCodec.frame(99, new byte[] {1, 2, 3, 4}));
        FilePowerAllocationStore store =
                new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        assertThrows(UnsupportedPowerSchemaException.class, () -> store.load(new ShipKey(11L)));
        assertTrue(Files.exists(file));
        byte[] newerInner = PowerCodec.frame(1, new byte[] {
            'V', 'C', 'P', 'A', 0, 0, 0, 2, 9, 9, 9, 9});
        Files.write(file, newerInner);
        assertThrows(UnsupportedPowerSchemaException.class, () -> store.load(new ShipKey(11L)));
        assertTrue(Files.exists(file));
    }

    @Test
    void flippedBodyByteFailsTheChecksum() {
        PowerAllocationPersistState state = new PowerAllocationPersistState(
                new ShipKey(12L), Map.of(new PowerNodeId(1L), 4), Map.of());
        PowerAllocationFrameCodec codec = new PowerAllocationFrameCodec();
        byte[] bytes = codec.encode(state);
        bytes[bytes.length - 1] ^= 0x01;
        assertThrows(CorruptPowerDataException.class, () -> codec.decode(bytes));
    }

    @Test
    void retirementDeletesTheShipFile(@TempDir Path directory) throws Exception {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(6L);
        ShipHandle active = admitReturning(fixture, ship);
        register(fixture.registry(), ship, PowerTypes.STORAGE, 0, 32);
        drain(fixture.topology(), ship);
        fixture.allocation().solve(active, TICK).orElseThrow();
        FilePowerAllocationStore store =
                new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        PowerAllocationPersister persister = new PowerAllocationPersister(store);
        persister.saveDirty(fixture.allocation());
        assertTrue(store.load(ship).isPresent());

        ShipHandle retired = new ShipHandle(ship, active.epoch().next());
        fixture.allocation().onLifecycleTransition(new ShipLifecycleTransition(
                active, retired, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED, TICK));
        persister.saveDirty(fixture.allocation());
        assertTrue(store.load(ship).isEmpty());
        assertTrue(fixture.allocation().retired().isEmpty());
        try (var files = Files.list(directory)) {
            assertEquals(0L, files.count());
        }
    }

    private static void admit(Fixture fixture, ShipKey ship) {
        admitReturning(fixture, ship);
    }

    private static ShipHandle admitReturning(Fixture fixture, ShipKey ship) {
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        ShipLifecycleTransition appear = new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, TICK);
        ShipLifecycleTransition activate = new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, TICK);
        fixture.topology().onLifecycleTransition(appear);
        fixture.topology().onLifecycleTransition(activate);
        fixture.allocation().onLifecycleTransition(appear);
        fixture.allocation().onLifecycleTransition(activate);
        return active;
    }

    private static ComponentRecord register(
            ComponentRegistry registry,
            ShipKey ship,
            dev.voidcraft.model.component.ComponentTypeId type,
            int x,
            int declared) {
        return registry.register(
                ship,
                type,
                new ComponentPlacement(new BlockCell(x, 0, 0), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(type, declared, 16, true)),
                ComponentCause.FIXTURE,
                TICK).orElseThrow();
    }

    private static void drain(PowerNetworkSystem topology, ShipKey ship) {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = topology.published(ship).orElse(null);
            if (view != null && !view.dirty() && !topology.dirty(ship)) {
                return;
            }
            topology.pumpTopology();
        }
        throw new AssertionError("published view did not converge");
    }

    private static ShipHandle handle(PowerNetworkSystem topology, ShipKey ship) {
        return new ShipHandle(ship, topology.scheduler().epoch(ship));
    }

    private record Fixture(
            ComponentRegistry registry,
            PowerNetworkSystem topology,
            PowerAllocationSystem allocation) {

        static Fixture create() {
            ComponentTypeCatalog catalog = new ComponentTypeCatalog();
            PowerTypes.registerInto(catalog);
            ComponentRegistry registry = new ComponentRegistry(catalog);
            PowerNetworkSystem topology = new PowerNetworkSystem(
                    registry, new PowerTopologyScheduler(
                            PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
            PowerAllocationSystem allocation = new PowerAllocationSystem(registry, topology);
            registry.addListener(topology);
            registry.addListener(allocation);
            return new Fixture(registry, topology, allocation);
        }
    }
}
