package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetIdentityPersistenceTest {
    private static final Id ID = new Id(new UUID(39, 6), 1);
    private static final ShipKey SHIP = new ShipKey(7);
    private static final DimensionKey SOURCE = new DimensionKey("voidcraft", "space");
    private static final DimensionKey DESTINATION = new DimensionKey("minecraft", "overworld");
    private static final ShipIdentityRecord ORIGINAL = new ShipIdentityRecord(SHIP, 39, SOURCE);
    private static final ShipIdentityRecord MOVED = new ShipIdentityRecord(SHIP, 39, DESTINATION);
    private static final ShipIdentitySnapshot SCOPED = snapshot(8, ORIGINAL);

    @Test
    void ordinaryAndShutdownWritesRetainOnlyTheHeldIdentityWhileOtherShipsProgress() {
        var jobs = new ArrayDeque<Runnable>();
        var store = new MemoryStore();
        var persistence = new PlanetIdentityPersistence(store, jobs::add);
        persistence.save(SCOPED);
        var barrier = persistence.fenceForTransfer(ID, SCOPED);
        assertFalse(barrier.toCompletableFuture().isDone());
        jobs.remove().run();
        var other = new ShipIdentityRecord(new ShipKey(8), 40, DESTINATION);
        persistence.save(snapshot(9, MOVED, other)); // Actual whole-file save path, also used by shutdown.
        assertEquals(snapshot(9, ORIGINAL, other), store.value);
        var checkpoint = persistence.writeTransferCheckpoint(ID, SHIP);
        jobs.remove().run();
        assertTrue(checkpoint.toCompletableFuture().isDone());
        assertEquals(snapshot(9, ORIGINAL, other), store.value); // Scoped checkpoint cannot roll back another ship.
        persistence.save(snapshot(9, other)); // A later ordinary capture must not delete the held mapping.
        assertEquals(snapshot(9, other, ORIGINAL), store.value);
        persistence.releaseTransferFence(ID, SHIP);
        persistence.save(snapshot(9, MOVED, other));
        assertEquals(snapshot(9, MOVED, other), store.value);
    }

    @Test
    void anOlderInFlightWholeFileSaveCompletesBeforeCheckpointAcknowledgement() throws Exception {
        var writer = Executors.newSingleThreadExecutor();
        var entered = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var store = new MemoryStore() {
            private boolean first = true;
            @Override public void save(ShipIdentitySnapshot value) {
                if (first) {
                    first = false;
                    entered.countDown();
                    try { assertTrue(unblock.await(5, TimeUnit.SECONDS)); }
                    catch (InterruptedException interrupted) { throw new AssertionError(interrupted); }
                }
                super.save(value);
            }
        };
        try {
            var persistence = new PlanetIdentityPersistence(store, writer);
            writer.execute(() -> persistence.save(ShipIdentitySnapshot.EMPTY));
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            var barrier = persistence.fenceForTransfer(ID, SCOPED);
            assertFalse(barrier.toCompletableFuture().isDone());
            assertThrows(IllegalStateException.class, () -> persistence.writeTransferCheckpoint(ID, SHIP));
            unblock.countDown();
            barrier.toCompletableFuture().get(5, TimeUnit.SECONDS);
            persistence.writeTransferCheckpoint(ID, SHIP).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(SCOPED, store.value);
            writer.submit(() -> persistence.save(snapshot(8, MOVED))).get(5, TimeUnit.SECONDS);
            assertEquals(SCOPED, store.value);
        } finally {
            unblock.countDown();
            writer.shutdownNow();
            assertTrue(writer.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void noRetryOrOtherOperationMayReplaceTheRetainedCheckpoint() {
        var jobs = new ArrayDeque<Runnable>();
        var persistence = new PlanetIdentityPersistence(new MemoryStore(), jobs::add);
        persistence.fenceForTransfer(ID, SCOPED);
        persistence.fenceForTransfer(ID, SCOPED);
        assertEquals(1, jobs.size());
        assertThrows(IllegalStateException.class, () -> persistence.fenceForTransfer(ID, snapshot(8, MOVED)));
        assertThrows(IllegalStateException.class,
                () -> persistence.fenceForTransfer(new Id(ID.journal(), 2), SCOPED));
        assertThrows(IllegalStateException.class, () -> persistence.releaseTransferFence(ID, SHIP));
        jobs.remove().run();
        persistence.writeTransferCheckpoint(ID, SHIP);
        assertThrows(IllegalStateException.class, () -> persistence.writeTransferCheckpoint(ID, SHIP));
        jobs.remove().run();
        assertThrows(IllegalStateException.class,
                () -> persistence.releaseTransferFence(new Id(ID.journal(), 2), SHIP));
    }

    @Test
    void failedCheckpointBlocksLaterWritesUntilAnExplicitOwnershipResolution() {
        var jobs = new ArrayDeque<Runnable>();
        var store = new MemoryStore() {
            @Override public ShipIdentitySnapshot load() {
                throw new IllegalStateException("unreadable identity store");
            }
        };
        var persistence = new PlanetIdentityPersistence(store, jobs::add);
        persistence.save(SCOPED);
        persistence.fenceForTransfer(ID, SCOPED);
        jobs.remove().run();
        var failed = persistence.writeTransferCheckpoint(ID, SHIP);
        jobs.remove().run();
        assertTrue(failed.toCompletableFuture().isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> persistence.save(snapshot(8, MOVED)));
        assertEquals(SCOPED, store.value);
    }

    @Test
    void conflictingNativeIdentityCannotBeReassignedByOrdinaryWrites() {
        for (var conflicting : List.of(new ShipIdentityRecord(SHIP, 999, DESTINATION),
                new ShipIdentityRecord(new ShipKey(8), 39, DESTINATION))) {
            var jobs = new ArrayDeque<Runnable>();
            var store = new MemoryStore();
            var persistence = new PlanetIdentityPersistence(store, jobs::add);
            persistence.save(SCOPED);
            persistence.fenceForTransfer(ID, SCOPED);
            jobs.remove().run();
            assertThrows(IllegalStateException.class, () -> persistence.save(snapshot(9, conflicting)));
            assertEquals(SCOPED, store.value);
        }
    }

    @Test
    void unreadableStoredIdentityEvidenceIsNotErasedByTheNextSave(@TempDir Path root) throws Exception {
        Path file = root.resolve("ship-identities.dat");
        var jobs = new ArrayDeque<Runnable>();
        var persistence = new PlanetIdentityPersistence(new FileShipIdentityStore(file), jobs::add);
        persistence.save(SCOPED);
        persistence.fenceForTransfer(ID, SCOPED);
        jobs.remove().run();
        byte[] corrupt = {1, 2, 3};
        Files.write(file, corrupt);
        var checkpoint = persistence.writeTransferCheckpoint(ID, SHIP);
        jobs.remove().run();
        assertTrue(checkpoint.toCompletableFuture().isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> persistence.save(snapshot(8, MOVED)));
        assertArrayEquals(corrupt, Files.readAllBytes(file));
    }

    private static ShipIdentitySnapshot snapshot(long next, ShipIdentityRecord... records) {
        return new ShipIdentitySnapshot(List.of(records), next, 0);
    }

    private static class MemoryStore implements ShipIdentityStore {
        volatile ShipIdentitySnapshot value = ShipIdentitySnapshot.EMPTY;
        @Override public ShipIdentitySnapshot load() { return value; }
        @Override public void save(ShipIdentitySnapshot snapshot) { value = snapshot; }
    }
}
