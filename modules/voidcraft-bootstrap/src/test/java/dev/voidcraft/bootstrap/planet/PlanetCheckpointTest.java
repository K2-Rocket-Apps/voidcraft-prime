package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.component.AsyncComponentPersistence;
import dev.voidcraft.persistence.component.ComponentCatalogSnapshot;
import dev.voidcraft.persistence.component.ComponentCheckpointCodec;
import dev.voidcraft.persistence.component.ComponentCodec;
import dev.voidcraft.persistence.component.ComponentShipSnapshot;
import dev.voidcraft.persistence.component.ComponentStore;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class PlanetCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(3));
    private static final Id ID = new Id(new UUID(39, 1), 1);

    @Test
    void capturesAtMost128RecordsPerTickAndRetainsCleanStateAndMintFloor() throws Exception {
        try (var fixture = new Fixture(300)) {
            // An ordinary save can already be clean. Checkpoints still retain every record.
            fixture.registry.acknowledge(fixture.registry.snapshotDirty().orElseThrow());
            fixture.readyWriter();
            assertEquals(0, fixture.capture(0, 1).examined());
            assertEquals(128, fixture.capture(128, 1).examined());
            assertEquals(0, fixture.capture(128, 1).examined(), "repeated calls cannot reset the tick budget");
            register(fixture.registry, new ShipKey(40), 0);
            assertEquals(128, fixture.capture(128, 2).examined());
            assertEquals(44, fixture.capture(128, 3).examined());
            var result = fixture.await(3);
            assertEquals(Progress.READY, result.progress());
            var checkpoint = result.checkpoint().orElseThrow();
            assertEquals(3, checkpoint.generation());
            var retained = fixture.codec.decode(checkpoint.payload());
            assertEquals(300, retained.ship().records().size());
            assertEquals(fixture.registry.nextKeyValue(), retained.nextKeyValue());
            assertEquals(retained.ship(), fixture.store.loadShip(SHIP).orElseThrow());
            assertEquals(checkpoint, fixture.capture(128, 4).checkpoint().orElseThrow());
        }
    }

    @Test
    void mutationBetweenPagesRefusesTheMixedSnapshotAndDoesNotReleaseTheWriter() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.readyWriter();
            assertEquals(128, fixture.capture(128, 1).examined());
            var record = fixture.registry.recordsOf(SHIP).get(0);
            fixture.registry.update(record.key(), SHIP, record.revision(), new ComponentHealth(9, 10),
                    ComponentOperatingState.DEGRADED, record.extension(), ComponentCause.DAMAGE,
                    new TickStamp(2)).orElseThrow();
            var refused = fixture.capture(128, 2);
            assertEquals(Progress.REFUSED, refused.progress());
            assertEquals(Fault.CONFLICT, refused.fault());
            assertTrue(refused.checkpoint().isEmpty());
            assertEquals(0, fixture.persistence.capture(fixture.registry));
            assertTrue(fixture.store.loadShip(SHIP).isEmpty());
        }
    }

    @Test
    void lifecycleReplacementBetweenPagesInvalidatesCaptureEvenWithNoGameplayEvent() throws Exception {
        try (var fixture = new Fixture(200)) {
            fixture.readyWriter();
            fixture.capture(128, 1);
            var records = new java.util.ArrayList<>(fixture.registry.dropLiveState(SHIP));
            var old = records.get(0);
            records.set(0, new ComponentRecord(old.key(), old.ship(), old.typeId(), old.origin(), old.placement(),
                    new ComponentHealth(8, 10), ComponentOperatingState.DEGRADED, old.revision().next(),
                    old.extension(), old.changedAt(), old.lastCause(), old.grade()));
            fixture.registry.restoreShip(SHIP, records).orElseThrow();
            assertEquals(Fault.CONFLICT, fixture.capture(128, 2).fault());
            assertTrue(fixture.store.loadShip(SHIP).isEmpty());
        }
    }

    @Test
    void recoveryChecksPayloadShipEvenIfItsOuterProvenanceNamesThisShip() throws Exception {
        try (var fixture = new Fixture(1)) {
            var foreign = new ComponentRegistry(ProbeTypes.catalog());
            register(foreign, new ShipKey(40), 0);
            fixture.retained = Optional.of(new Checkpoint("components", 3, "components/39",
                    fixture.codec.encode(foreign.snapshotDirty().orElseThrow())));
            fixture.readyWriter();
            fixture.capture(128, 1);
            var result = fixture.await(1);
            assertEquals(Progress.REFUSED, result.progress());
            assertTrue(result.checkpoint().isEmpty());
            assertTrue(fixture.store.loadShip(SHIP).isEmpty());
            // No ordinary retry after a refused retained payload, including during fixture shutdown.
            fixture.allowFailedFlush = true;
        }
    }

    @Test
    void recoveryKeepsOriginalPayloadAndGenerationWhilePreservingNewerComponentIds() throws Exception {
        Checkpoint original;
        try (var fixture = new Fixture(2)) {
            fixture.readyWriter();
            fixture.capture(128, 1);
            original = fixture.await(1).checkpoint().orElseThrow();
        }
        try (var recovered = new Fixture(1)) {
            recovered.registry.advanceNextKeyToAtLeast(70);
            recovered.store.catalog = new ComponentCatalogSnapshot(90);
            recovered.retained = Optional.of(original);
            recovered.handle = new ShipHandle(SHIP, new ShipEpoch(7));
            recovered.readyWriter();
            recovered.capture(128, 1);
            var result = recovered.await(1);
            assertEquals(original, result.checkpoint().orElseThrow());
            assertEquals(2, recovered.store.loadShip(SHIP).orElseThrow().records().size());
            assertEquals(90, recovered.store.loadCatalog().nextKeyValue());
            assertThrows(IllegalStateException.class,
                    () -> recovered.checkpoints.release(new Id(ID.journal(), 2), recovered.handle));
        }
    }

    @Test
    void foreignRecoveryPayloadCannotWriteTheWrongShip() throws Exception {
        Checkpoint original;
        try (var fixture = new Fixture(1)) {
            fixture.readyWriter();
            fixture.capture(128, 1);
            original = fixture.await(1).checkpoint().orElseThrow();
        }
        try (var fixture = new Fixture(1)) {
            fixture.retained = Optional.of(new Checkpoint("components", 3, "components/40", original.payload()));
            fixture.readyWriter();
            assertEquals(Fault.CONFLICT, fixture.capture(128, 1).fault());
            assertTrue(fixture.store.loadShip(SHIP).isEmpty());
        }
    }

    @Test
    void expiredWorkNeverPublishesALateCheckpointOrRetriesIt() throws Exception {
        try (var fixture = new Fixture(1)) {
            fixture.store.block = true;
            fixture.readyWriter();
            fixture.capture(128, 1);
            assertTrue(fixture.store.entered.await(5, TimeUnit.SECONDS));
            fixture.clock.set(TimeUnit.SECONDS.toNanos(11));
            assertEquals(Fault.TIMEOUT, fixture.capture(128, 2).fault());
            fixture.store.unblock.countDown();
            assertTrue(fixture.store.finished.await(5, TimeUnit.SECONDS));
            assertEquals(Fault.TIMEOUT, fixture.capture(128, 3).fault());
            assertThrows(IllegalStateException.class,
                    () -> fixture.persistence.writeTransferCheckpoint(
                            ID, fixture.registry.snapshotDirty().orElseThrow()));
        }
    }

    @Test
    void storageDeadlineStartsBeforeClaimingTheWriter() throws Exception {
        try (var fixture = new Fixture(1)) {
            var reads = new java.util.concurrent.atomic.AtomicInteger();
            var checkpoints = new PlanetComponentCheckpoint(fixture.registry, fixture.persistence, () -> {
                if (reads.getAndIncrement() == 0) {
                    // At the deadline's start, an older ordinary save must still be allowed to enter the queue.
                    // If the fence has already been claimed, submission time was excluded from the deadline.
                    assertEquals(1, fixture.persistence.capture(fixture.registry));
                    return 0;
                }
                return TimeUnit.SECONDS.toNanos(11);
            });
            var result = checkpoints.capture(ID, HANDLE, Optional.empty(), 128, new TickStamp(1));
            assertEquals(Fault.TIMEOUT, result.fault());
            assertEquals(Fault.TIMEOUT,
                    checkpoints.capture(ID, HANDLE, Optional.empty(), 128, new TickStamp(2)).fault());
        }
    }

    private static ComponentRecord register(ComponentRegistry registry, ShipKey ship, int x) {
        return registry.register(ship, ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(x, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.FIXTURE, new TickStamp(1)).orElseThrow();
    }

    private static final class Fixture implements AutoCloseable {
        final ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        final Store store = new Store();
        final AsyncComponentPersistence persistence = new AsyncComponentPersistence(store);
        final AtomicLong clock = new AtomicLong();
        final PlanetComponentCheckpoint checkpoints = new PlanetComponentCheckpoint(registry, persistence, clock::get);
        final ComponentCheckpointCodec codec = new ComponentCheckpointCodec(new ComponentCodec(registry.catalog()));
        Optional<Checkpoint> retained = Optional.empty();
        ShipHandle handle = HANDLE;
        boolean allowFailedFlush;
        Fixture(int records) { for (int i = 0; i < records; i++) { register(registry, SHIP, i); } }
        void readyWriter() throws Exception {
            persistence.fenceForTransfer(ID, SHIP).toCompletableFuture().get(5, TimeUnit.SECONDS);
        }
        PlanetComponentCheckpoint.Capture capture(int budget, long tick) {
            return checkpoints.capture(ID, handle, retained, budget, new TickStamp(tick));
        }
        PlanetComponentCheckpoint.Capture await(long tick) throws Exception {
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            PlanetComponentCheckpoint.Capture result;
            do {
                result = capture(128, tick);
                if (result.progress() != Progress.PENDING) { return result; }
                Thread.sleep(1);
            } while (System.nanoTime() < deadline);
            throw new AssertionError("checkpoint did not complete");
        }
        public void close() {
            store.unblock.countDown();
            persistence.flush(registry, failed -> {
                if (!allowFailedFlush) { throw new AssertionError(failed); }
            });
        }
    }

    private static final class Store implements ComponentStore {
        final Map<ShipKey, ComponentShipSnapshot> ships = new ConcurrentHashMap<>();
        volatile ComponentCatalogSnapshot catalog = ComponentCatalogSnapshot.EMPTY;
        volatile boolean block;
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch unblock = new CountDownLatch(1);
        final CountDownLatch finished = new CountDownLatch(1);
        public ComponentCatalogSnapshot loadCatalog() { return catalog; }
        public void saveCatalog(ComponentCatalogSnapshot next) { catalog = next; }
        public Optional<ComponentShipSnapshot> loadShip(ShipKey ship) { return Optional.ofNullable(ships.get(ship)); }
        public void saveShip(ComponentShipSnapshot ship) {
            entered.countDown();
            if (block) {
                try { assertTrue(unblock.await(5, TimeUnit.SECONDS)); }
                catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt(); throw new AssertionError(interrupted);
                }
            }
            ships.put(ship.ship(), ship);
            finished.countDown();
        }
        public void deleteShip(ShipKey ship) { ships.remove(ship); }
        public List<ShipKey> listShips() { return List.copyOf(ships.keySet()); }
    }
}
