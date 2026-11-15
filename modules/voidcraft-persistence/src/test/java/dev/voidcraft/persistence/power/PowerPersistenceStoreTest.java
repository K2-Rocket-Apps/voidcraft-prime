package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerGraph;
import dev.voidcraft.domain.power.PowerGraphPersistState;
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
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.power.PowerEdge;
import dev.voidcraft.model.power.PowerEdgeId;
import dev.voidcraft.model.power.PowerGraphMutation;
import dev.voidcraft.model.power.PowerGraphSnapshot;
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
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Issue #15 persistence: dirty power graphs round-trip through framed checksummed bytes, staged
 * graphs are adopted on admission, and corrupt or future bytes are refused without deleting the
 * file they came from.
 */
class PowerPersistenceStoreTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final TickStamp TICK = new TickStamp(1L);

    @Test
    void roundTripPreservesNodeIdsEdgesAndDamageFlags(@TempDir Path directory) {
        Fixture original = Fixture.create();
        ShipKey ship = new ShipKey(42L);
        admit(original.system(), ship);
        conduit(original.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        conduit(original.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);
        conduit(original.registry(), ship, 2, ComponentOperatingState.INOPERATIVE);
        PowerPersister persister =
                new PowerPersister(new FilePowerStore(directory, new PowerCodec()));
        persister.saveDirty(original.system());
        assertTrue(original.system().snapshotDirtyGraphs().isEmpty());

        Fixture restored = Fixture.create();
        assertEquals(1, persister.loadAll(restored.system()));
        // Mirror the bootstrap order: component persistence restores the registry before the
        // ship is admitted; adoption then reconciles the staged graph against those records.
        conduit(restored.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        conduit(restored.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);
        conduit(restored.registry(), ship, 2, ComponentOperatingState.INOPERATIVE);
        admit(restored.system(), ship);
        PowerGraphSnapshot before = original.system().graph(ship).orElseThrow().snapshot();
        PowerGraphSnapshot after = restored.system().graph(ship).orElseThrow().snapshot();
        assertEquals(3, after.nodes().size());
        assertEquals(2, after.edges().size());
        assertEquals(before.nodes(), after.nodes());
        assertEquals(before.edges(), after.edges());
        assertEquals(damageByNode(before), damageByNode(after));
    }

    @Test
    void saveDirtySkipsShipsAlreadyAcknowledged() {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(5L);
        admit(fixture.system(), ship);
        conduit(fixture.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        conduit(fixture.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);
        CountingPowerStore store = new CountingPowerStore();
        PowerPersister persister = new PowerPersister(store);
        persister.saveDirty(fixture.system());
        assertEquals(1, store.saveCalls());
        assertTrue(fixture.system().snapshotDirtyGraphs().isEmpty());
        persister.saveDirty(fixture.system());
        assertEquals(1, store.saveCalls());
    }

    @Test
    void retirementDeletesTheShipFile(@TempDir Path directory) throws IOException {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(6L);
        ShipHandle active = admit(fixture.system(), ship);
        conduit(fixture.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        FilePowerStore store = new FilePowerStore(directory, new PowerCodec());
        PowerPersister persister = new PowerPersister(store);
        persister.saveDirty(fixture.system());
        assertTrue(store.load(ship).isPresent());

        ShipHandle retired = new ShipHandle(ship, active.epoch().next());
        fixture.system().onLifecycleTransition(new ShipLifecycleTransition(
                active, retired, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED, TICK));
        persister.saveDirty(fixture.system());
        assertTrue(store.load(ship).isEmpty());
        assertTrue(fixture.system().retired().isEmpty());
        try (var files = Files.list(directory)) {
            assertEquals(0L, files.count());
        }
    }

    @Test
    void offTheThreadAShipIsWrittenByTheWriterAndAcknowledgedOnALaterCall() {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(11L);
        admit(fixture.system(), ship);
        conduit(fixture.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        conduit(fixture.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);
        ConcurrentPowerStore store = new ConcurrentPowerStore();
        PowerPersister persister = PowerPersister.offThread(store, 5);

        persister.saveDirty(fixture.system());
        persister.awaitWriter();
        assertEquals(1, store.saves());
        // Written, but acknowledged only on the game thread's next call.
        assertEquals(List.of(ship), fixture.system().persistDirtyShips());
        persister.saveDirty(fixture.system());
        assertTrue(fixture.system().persistDirtyShips().isEmpty());

        // A change inside the interval waits for it: one capture per five calls, however busy the grid.
        conduit(fixture.registry(), ship, 2, ComponentOperatingState.OPERATIONAL);
        for (int call = 3; call <= 5; call++) {
            persister.saveDirty(fixture.system());
        }
        assertEquals(1, store.saves());
        persister.saveDirty(fixture.system());
        persister.awaitWriter();
        assertEquals(2, store.saves());
        persister.saveDirty(fixture.system());
        assertTrue(fixture.system().persistDirtyShips().isEmpty());
        assertEquals(fixture.system().graph(ship).orElseThrow().version(),
                store.load(ship).orElseThrow().snapshot().topologyVersion());
    }

    @Test
    void flushWritesWhatIsStillDirtyAndARetiredShipsFileGoesAfterItsLastWrite(@TempDir Path directory) {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(12L);
        ShipHandle active = admit(fixture.system(), ship);
        conduit(fixture.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        FilePowerStore store = new FilePowerStore(directory, new PowerCodec());
        PowerPersister persister = PowerPersister.offThread(store, 20);
        persister.saveDirty(fixture.system());
        conduit(fixture.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);

        // Retired while its first write may still be in flight: the delete is queued behind it.
        ShipHandle retired = new ShipHandle(ship, active.epoch().next());
        fixture.system().onLifecycleTransition(new ShipLifecycleTransition(
                active, retired, ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED, TICK));
        persister.saveDirty(fixture.system());
        persister.flush(fixture.system());
        assertTrue(store.load(ship).isEmpty(), "the retired ship's file is gone, not rewritten");
        assertTrue(fixture.system().retired().isEmpty());

        // A second ship, dirty and never captured in time, is written by the flush itself.
        Fixture other = Fixture.create();
        ShipKey second = new ShipKey(13L);
        admit(other.system(), second);
        conduit(other.registry(), second, 0, ComponentOperatingState.OPERATIONAL);
        PowerPersister closing = PowerPersister.offThread(store, 1_000);
        closing.flush(other.system());
        assertTrue(store.load(second).isPresent());
        assertTrue(other.system().persistDirtyShips().isEmpty());
    }

    @Test
    void transferCheckpointFollowsAnOlderPowerWriteAndExcludesOrdinaryAndShutdownSaves() throws Exception {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(14);
        admit(fixture.system(), ship);
        conduit(fixture.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        ConcurrentPowerStore store = new ConcurrentPowerStore(true);
        PowerPersister persister = PowerPersister.offThread(store, 1);
        Id id = new Id(new UUID(1, 2), 1);
        try {
            persister.saveDirty(fixture.system());
            assertTrue(store.entered.await(5, TimeUnit.SECONDS));
            var barrier = persister.fenceForTransfer(id, ship);
            assertFalse(barrier.toCompletableFuture().isDone());
            conduit(fixture.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);
            var checkpoint = fixture.system().snapshotForPersist(ship).orElseThrow();
            assertThrows(IllegalStateException.class, () -> persister.writeTransferCheckpoint(id, checkpoint));
            store.unblock.countDown();
            barrier.toCompletableFuture().get(5, TimeUnit.SECONDS);
            persister.writeTransferCheckpoint(id, checkpoint).toCompletableFuture().get(5, TimeUnit.SECONDS);
            conduit(fixture.registry(), ship, 2, ComponentOperatingState.OPERATIONAL);
            ShipKey other = new ShipKey(15);
            admit(fixture.system(), other);
            conduit(fixture.registry(), other, 0, ComponentOperatingState.OPERATIONAL);
            persister.saveDirty(fixture.system());
            persister.flush(fixture.system());
            assertEquals(2, store.load(ship).orElseThrow().snapshot().nodes().size());
            assertEquals(1, store.load(other).orElseThrow().snapshot().nodes().size());
            assertTrue(fixture.system().persistDirtyShips().contains(ship));
        } finally {
            store.unblock.countDown();
        }
    }

    @Test
    void retirementCannotDeleteTheUnresolvedCheckpointIncludingDuringShutdown() throws Exception {
        Fixture fixture = Fixture.create();
        ShipKey ship = new ShipKey(16);
        ShipHandle active = admit(fixture.system(), ship);
        conduit(fixture.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        ConcurrentPowerStore store = new ConcurrentPowerStore();
        PowerPersister persister = PowerPersister.offThread(store, 1);
        Id id = new Id(new UUID(1, 2), 1);
        persister.fenceForTransfer(id, ship).toCompletableFuture().get(5, TimeUnit.SECONDS);
        persister.writeTransferCheckpoint(id, fixture.system().snapshotForPersist(ship).orElseThrow())
                .toCompletableFuture().get(5, TimeUnit.SECONDS);
        fixture.system().onLifecycleTransition(new ShipLifecycleTransition(active,
                new ShipHandle(ship, active.epoch().next()), ShipLifecycleState.ACTIVE, ShipLifecycleState.RETIRED,
                LifecycleReason.RETENTION_WINDOW_EXPIRED, TICK));
        persister.saveDirty(fixture.system());
        persister.flush(fixture.system());
        assertTrue(store.load(ship).isPresent());
        assertTrue(fixture.system().retired().contains(ship));
    }

    /** A store the writer thread and the test can share. */
    private static final class ConcurrentPowerStore implements PowerStore {

        private final Map<ShipKey, PowerGraphPersistState> saved = new java.util.concurrent.ConcurrentHashMap<>();
        private final java.util.concurrent.atomic.AtomicInteger saves = new java.util.concurrent.atomic.AtomicInteger();
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch unblock = new CountDownLatch(1);

        ConcurrentPowerStore() { this(false); }
        ConcurrentPowerStore(boolean blocked) { if (!blocked) { unblock.countDown(); } }

        int saves() {
            return saves.get();
        }

        @Override
        public Optional<PowerGraphPersistState> load(ShipKey ship) {
            return Optional.ofNullable(saved.get(ship));
        }

        @Override
        public void save(PowerGraphPersistState state) {
            entered.countDown();
            try { assertTrue(unblock.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new AssertionError(interrupted);
            }
            saved.put(state.ship(), state);
            saves.incrementAndGet();
        }

        @Override
        public void delete(ShipKey ship) {
            saved.remove(ship);
        }

        @Override
        public List<PowerGraphPersistState> loadAll() {
            return List.copyOf(saved.values());
        }
    }

    @Test
    void corruptBytesAreRefusedAndTheFileIsLeftInPlace(@TempDir Path directory)
            throws IOException {
        Path file = directory.resolve("ship-9.dat");
        Files.write(file, new byte[] {1, 2, 3, 4, 5});
        PowerPersister persister =
                new PowerPersister(new FilePowerStore(directory, new PowerCodec()));
        Fixture fixture = Fixture.create();
        assertThrows(CorruptPowerDataException.class, () -> persister.loadAll(fixture.system()));
        assertTrue(Files.exists(file));
    }

    @Test
    void flippedBodyByteFailsTheChecksum() {
        PowerCodec codec = new PowerCodec();
        byte[] bytes = codec.encode(sampleState(new ShipKey(11L)));
        bytes[bytes.length - 1] ^= 0x01;
        assertThrows(CorruptPowerDataException.class, () -> codec.decode(bytes));
    }

    @Test
    void newerSchemaVersionIsRefused() {
        byte[] future = PowerCodec.frame(99, new byte[] {1, 2, 3, 4});
        assertThrows(UnsupportedPowerSchemaException.class,
                () -> new PowerCodec().decode(future));
        // A checksum-valid frame whose inner graph schema is newer is also a version refusal,
        // not corruption: the operator's recovery is an upgrade, not a restore.
        byte[] newerInner = PowerCodec.frame(1, new byte[] {
            'V', 'C', 'P', 'W', 0, 0, 0, 2, 9, 9, 9, 9});
        assertThrows(UnsupportedPowerSchemaException.class,
                () -> new PowerCodec().decode(newerInner));
    }

    @Test
    void failedLoadAllUnstagesGraphsStagedBeforeTheFailure() {
        ShipKey ship = new ShipKey(21L);
        PowerGraphPersistState good = sampleState(ship);
        PowerPersister persister =
                new PowerPersister(new FixedListPowerStore(Arrays.asList(good, null)));
        Fixture fixture = Fixture.create();
        assertThrows(RuntimeException.class, () -> persister.loadAll(fixture.system()));
        admit(fixture.system(), ship);
        assertEquals(0, fixture.system().graph(ship).orElseThrow().nodeCount());
    }

    @Test
    void encodeDecodePreservesShipKeyAndMintCounters() {
        ShipKey ship = new ShipKey(13L);
        PowerGraphPersistState state = sampleState(ship);
        PowerCodec codec = new PowerCodec();
        PowerGraphPersistState decoded = codec.decode(codec.encode(state));
        assertEquals(ship, decoded.ship());
        assertEquals(state.nodeMint(), decoded.nodeMint());
        assertEquals(state.edgeMint(), decoded.edgeMint());
        assertEquals(state.snapshot().nodes(), decoded.snapshot().nodes());
        assertEquals(state.snapshot().edges(), decoded.snapshot().edges());
    }

    @Test
    void adoptedStagedGraphIsDirtyUntilAcknowledged(@TempDir Path directory) {
        Fixture original = Fixture.create();
        ShipKey ship = new ShipKey(30L);
        admit(original.system(), ship);
        conduit(original.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        PowerPersister persister =
                new PowerPersister(new FilePowerStore(directory, new PowerCodec()));
        persister.saveDirty(original.system());

        Fixture restored = Fixture.create();
        assertEquals(1, persister.loadAll(restored.system()));
        assertTrue(restored.system().snapshotDirtyGraphs().isEmpty());
        conduit(restored.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        admit(restored.system(), ship);
        assertEquals(1, restored.system().snapshotDirtyGraphs().size());
        persister.saveDirty(restored.system());
        assertTrue(restored.system().snapshotDirtyGraphs().isEmpty());
    }

    @Test
    void staleGraphNodeWithoutComponentIsPrunedOnAdoption(@TempDir Path directory) {
        Fixture original = Fixture.create();
        ShipKey ship = new ShipKey(77L);
        admit(original.system(), ship);
        conduit(original.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        conduit(original.registry(), ship, 1, ComponentOperatingState.OPERATIONAL);
        conduit(original.registry(), ship, 2, ComponentOperatingState.OPERATIONAL);
        PowerPersister persister =
                new PowerPersister(new FilePowerStore(directory, new PowerCodec()));
        persister.saveDirty(original.system());

        // The component file is fresher than the power file: the middle conduit no longer
        // exists. Its node must not survive adoption, or a phantom would bridge two networks
        // that no physical conduit backs.
        Fixture restored = Fixture.create();
        assertEquals(1, persister.loadAll(restored.system()));
        conduit(restored.registry(), ship, 0, ComponentOperatingState.OPERATIONAL);
        skipComponentKey(restored.registry(), ship);
        conduit(restored.registry(), ship, 2, ComponentOperatingState.OPERATIONAL);
        admit(restored.system(), ship);
        PowerGraph graph = restored.system().graph(ship).orElseThrow();
        assertEquals(2, graph.nodeCount());
        assertEquals(0, graph.edgeCount(),
                "no edge may bridge the gap the removed conduit left");
    }

    /** Burns one component key so surviving components keep their original key values. */
    private static void skipComponentKey(ComponentRegistry registry, ShipKey ship) {
        var record = registry.register(
                ship,
                PowerTypes.CONDUIT,
                new ComponentPlacement(new BlockCell(90, 90, 90), UP),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, true)),
                ComponentCause.FIXTURE,
                TICK).orElseThrow();
        registry.remove(record.key(), ship, record.revision(), ComponentCause.EXPLICIT_MUTATION,
                TICK).orElseThrow();
    }

    private static ShipHandle admit(PowerNetworkSystem system, ShipKey ship) {
        ShipHandle untracked = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipHandle discovered = new ShipHandle(ship, untracked.epoch().next());
        ShipHandle active = new ShipHandle(ship, discovered.epoch().next());
        system.onLifecycleTransition(new ShipLifecycleTransition(
                untracked, discovered, ShipLifecycleState.UNTRACKED, ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET, TICK));
        system.onLifecycleTransition(new ShipLifecycleTransition(
                discovered, active, ShipLifecycleState.DISCOVERED, ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED, TICK));
        return active;
    }

    private static void conduit(
            ComponentRegistry registry, ShipKey ship, int x, ComponentOperatingState state) {
        ComponentHealth health = state == ComponentOperatingState.OPERATIONAL
                ? new ComponentHealth(100, 100)
                : new ComponentHealth(0, 100);
        registry.register(
                ship,
                PowerTypes.CONDUIT,
                new ComponentPlacement(new BlockCell(x, 0, 0), UP),
                health,
                state,
                Optional.of(new PowerLinkExtension(PowerTypes.CONDUIT, 0, 16, true)),
                ComponentCause.FIXTURE,
                TICK).orElseThrow();
    }

    private static PowerGraphPersistState sampleState(ShipKey ship) {
        PowerGraph graph = new PowerGraph(ship);
        graph.apply(new PowerGraphMutation.AddNode(new PowerNode(
                new PowerNodeId(1L), ship, new BlockCell(0, 0, 0),
                PowerNodeRole.CONDUIT, 0, false)));
        graph.apply(new PowerGraphMutation.AddNode(new PowerNode(
                new PowerNodeId(2L), ship, new BlockCell(1, 0, 0),
                PowerNodeRole.CONDUIT, 0, true)));
        graph.apply(new PowerGraphMutation.AddEdge(new PowerEdge(
                new PowerEdgeId(1L), new PowerNodeId(1L), new PowerNodeId(2L), 16, true, false)));
        graph.restoreMintCounters(7L, 5L);
        return PowerGraphPersistState.of(graph);
    }

    private static Map<PowerNodeId, Boolean> damageByNode(PowerGraphSnapshot snapshot) {
        Map<PowerNodeId, Boolean> damage = new LinkedHashMap<>();
        for (PowerNode node : snapshot.nodes()) {
            damage.put(node.id(), node.damaged());
        }
        return damage;
    }

    private record Fixture(ComponentRegistry registry, PowerNetworkSystem system) {

        static Fixture create() {
            ComponentRegistry registry = new ComponentRegistry(PowerTypes.catalog());
            PowerTopologyScheduler scheduler = new PowerTopologyScheduler(
                    PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
            PowerNetworkSystem system = new PowerNetworkSystem(registry, scheduler);
            registry.addListener(system);
            return new Fixture(registry, system);
        }
    }

    /** In-memory store that counts saves, for asserting the persister writes only dirty ships. */
    private static final class CountingPowerStore implements PowerStore {

        private final Map<ShipKey, PowerGraphPersistState> saved = new LinkedHashMap<>();
        private int saveCalls;

        int saveCalls() {
            return saveCalls;
        }

        @Override
        public Optional<PowerGraphPersistState> load(ShipKey ship) {
            return Optional.ofNullable(saved.get(ship));
        }

        @Override
        public void save(PowerGraphPersistState state) {
            saveCalls++;
            saved.put(state.ship(), state);
        }

        @Override
        public void delete(ShipKey ship) {
            saved.remove(ship);
        }

        @Override
        public List<PowerGraphPersistState> loadAll() {
            return List.copyOf(saved.values());
        }
    }

    /** Store whose {@code loadAll} returns a fixed list, for driving the staging rollback. */
    private static final class FixedListPowerStore implements PowerStore {

        private final List<PowerGraphPersistState> states;

        FixedListPowerStore(List<PowerGraphPersistState> states) {
            this.states = states;
        }

        @Override
        public Optional<PowerGraphPersistState> load(ShipKey ship) {
            throw new UnsupportedOperationException("load is not part of this fixture");
        }

        @Override
        public void save(PowerGraphPersistState state) {
            throw new UnsupportedOperationException("save is not part of this fixture");
        }

        @Override
        public void delete(ShipKey ship) {
            throw new UnsupportedOperationException("delete is not part of this fixture");
        }

        @Override
        public List<PowerGraphPersistState> loadAll() {
            return states;
        }
    }
}
