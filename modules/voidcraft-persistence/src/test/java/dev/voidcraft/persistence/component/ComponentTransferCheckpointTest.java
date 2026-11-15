package dev.voidcraft.persistence.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ComponentTransferCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(7);
    private static final Id ID = new Id(new UUID(1, 2), 1);

    @Test
    void failedCheckpointCannotEraseUnreadableSharedCatalogThroughAnotherShipsOrdinarySave(@TempDir Path root)
            throws Exception {
        var registry = new ComponentRegistry(ProbeTypes.catalog());
        register(registry, SHIP, 0);
        var captured = registry.snapshotDirty().orElseThrow();
        var store = new FileComponentStore(root, new ComponentCodec(registry.catalog()));
        byte[] corrupt = {39, 1, 2};
        var persistence = new AsyncComponentPersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();
        try {
            persistence.fenceForTransfer(ID, SHIP).toCompletableFuture().get(5, TimeUnit.SECONDS);
            Files.write(root.resolve("catalog.dat"), corrupt);
            var write = persistence.writeTransferCheckpoint(ID, captured).toCompletableFuture();
            assertThrows(java.util.concurrent.ExecutionException.class, () -> write.get(5, TimeUnit.SECONDS));
            register(registry, new ShipKey(8), 1);
            persistence.capture(registry);
            persistence.capture(registry);
        } finally {
            persistence.flush(registry, failures::add);
        }
        assertArrayEquals(corrupt, Files.readAllBytes(root.resolve("catalog.dat")),
                "another ship's ordinary/shutdown save must preserve failed-file evidence");
        assertTrue(store.loadShip(SHIP).isEmpty());
        assertTrue(registry.dirtyShips().contains(new ShipKey(8)));
    }

    @Test
    void olderQueuedWriteFinishesBeforeCheckpointAndShutdownCannotOverwriteIt() throws Exception {
        var registry = new ComponentRegistry(ProbeTypes.catalog());
        var first = register(registry, SHIP, 0);
        var store = new BlockingStore();
        var persistence = new AsyncComponentPersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();
        try {
            persistence.capture(registry);
            assertTrue(store.entered.await(5, TimeUnit.SECONDS));
            var barrier = persistence.fenceForTransfer(ID, SHIP);
            assertFalse(barrier.toCompletableFuture().isDone());
            damage(registry, first, 9);
            var checkpoint = registry.snapshotDirty().orElseThrow();
            assertThrows(IllegalStateException.class, () -> persistence.writeTransferCheckpoint(ID, checkpoint));
            store.unblock.countDown();
            barrier.toCompletableFuture().get(5, TimeUnit.SECONDS);
            persistence.drain(registry, failures::add);
            persistence.writeTransferCheckpoint(ID, checkpoint).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(9, store.loadShip(SHIP).orElseThrow().records().get(0).health().current());
            // A later mutation must remain dirty, and ordinary/shutdown writers must leave the retained checkpoint.
            damage(registry, registry.get(first.key()).orElseThrow(), 8);
            assertEquals(0, persistence.capture(registry));
            assertTrue(registry.dirtyShips().contains(SHIP));
            register(registry, new ShipKey(8), 1);
            persistence.flush(registry, failures::add);
            assertEquals(9, store.loadShip(SHIP).orElseThrow().records().get(0).health().current());
            assertEquals(1, store.loadShip(new ShipKey(8)).orElseThrow().records().size());
            assertTrue(failures.isEmpty());
        } finally {
            store.unblock.countDown();
        }
    }

    @Test
    void partialCaptureIsDiscardedAndOtherShipsContinueWhileThisOneIsFenced() throws Exception {
        var registry = new ComponentRegistry(ProbeTypes.catalog());
        var first = register(registry, SHIP, 0);
        register(registry, SHIP, 1);
        ShipKey other = new ShipKey(8);
        register(registry, other, 2);
        var store = new BlockingStore();
        store.unblock.countDown();
        var persistence = new AsyncComponentPersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();
        assertEquals(1, persistence.capture(registry));
        persistence.fenceForTransfer(ID, SHIP).toCompletableFuture().get(5, TimeUnit.SECONDS);
        damage(registry, first, 9);
        for (int i = 0; i < 3; i++) { persistence.capture(registry); persistence.drain(registry, failures::add); }
        persistence.flush(registry, failures::add);
        assertTrue(store.loadShip(SHIP).isEmpty(), "a partial pre-fence capture must never reach the writer");
        assertTrue(store.loadShip(other).isPresent());
        assertTrue(failures.isEmpty());
    }

    private static ComponentRecord register(ComponentRegistry registry, ShipKey ship, int x) {
        return registry.register(ship, ProbeTypes.MARKER,
                new ComponentPlacement(new BlockCell(x, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(10, 10), ComponentOperatingState.OPERATIONAL, Optional.empty(),
                ComponentCause.FIXTURE, new TickStamp(1)).orElseThrow();
    }

    @Test
    void anOlderScopedCheckpointCannotRewindTheCatalogAfterAnotherShipWasSaved() throws Exception {
        var registry = new ComponentRegistry(ProbeTypes.catalog());
        register(registry, SHIP, 0);
        var captured = registry.snapshotDirty().orElseThrow();
        var store = new BlockingStore();
        store.unblock.countDown();
        var persistence = new AsyncComponentPersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();
        try {
            persistence.fenceForTransfer(ID, SHIP).toCompletableFuture().get(5, TimeUnit.SECONDS);
            ShipKey other = new ShipKey(8);
            register(registry, other, 1);
            long latestCounter = registry.nextKeyValue();
            assertEquals(0, persistence.capture(registry)); // rotate past the fenced ship
            assertEquals(1, persistence.capture(registry)); // a newer ordinary catalog + other ship
            persistence.writeTransferCheckpoint(ID, captured).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertTrue(store.loadShip(other).isPresent());
            assertEquals(latestCounter, store.loadCatalog().nextKeyValue(), "component IDs must never be reused");
        } finally {
            persistence.flush(registry, failures::add);
        }
        assertTrue(failures.isEmpty());
    }

    private static void damage(ComponentRegistry registry, ComponentRecord record, int health) {
        registry.update(record.key(), record.ship(), record.revision(), new ComponentHealth(health, 10),
                ComponentOperatingState.DEGRADED, record.extension(), ComponentCause.DAMAGE,
                new TickStamp(2)).orElseThrow();
    }

    private static final class BlockingStore implements ComponentStore {
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch unblock = new CountDownLatch(1);
        final Map<ShipKey, ComponentShipSnapshot> saved = new ConcurrentHashMap<>();
        volatile ComponentCatalogSnapshot catalog = ComponentCatalogSnapshot.EMPTY;
        @Override public ComponentCatalogSnapshot loadCatalog() { return catalog; }
        @Override public void saveCatalog(ComponentCatalogSnapshot snapshot) { catalog = snapshot; }
        @Override public Optional<ComponentShipSnapshot> loadShip(ShipKey ship) {
            return Optional.ofNullable(saved.get(ship));
        }
        @Override public void saveShip(ComponentShipSnapshot snapshot) {
            entered.countDown();
            try { assertTrue(unblock.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt(); throw new AssertionError(interrupted);
            }
            saved.put(snapshot.ship(), snapshot);
        }
        @Override public void deleteShip(ShipKey ship) { saved.remove(ship); }
        @Override public List<ShipKey> listShips() { return List.copyOf(saved.keySet()); }
    }
}
