package dev.voidcraft.persistence.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AsyncDamagePersistenceTest {

    private static final ShipKey SHIP = new ShipKey(71L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, ShipEpoch.INITIAL);
    private static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    @Test
    void boundedCaptureWritesImmutableIntegrityAndQueueOffThread(@TempDir Path directory) {
        DamageState state = stateWithIntegrity(20);
        enqueue(state, 1L);
        enqueue(state, 2L);
        FileDamageStore store = new FileDamageStore(directory, new DamageCodec());
        AsyncDamagePersistence persistence = new AsyncDamagePersistence(store, 3);
        List<Throwable> failures = new ArrayList<>();

        drainUntilClean(state, persistence, failures, 3);
        persistence.flush(state, failures::add);

        assertTrue(failures.isEmpty());
        assertTrue(state.dirtyShips().isEmpty());
        DamageState restored = new DamageState(DamageRuntimeConfig.defaults());
        new DamagePersister(store).loadAll(restored, new TickStamp(5L));
        assertEquals(3, restored.remainingIntegrity(SHIP, new BlockCell(19, 0, 0), STONE, 5));
        assertEquals(2, restored.queuedCount(SHIP));
    }

    @Test
    void generationChangeRestartsPartialCaptureBeforeWriting(@TempDir Path directory) {
        DamageState state = stateWithIntegrity(3);
        FileDamageStore store = new FileDamageStore(directory, new DamageCodec());
        AsyncDamagePersistence persistence = new AsyncDamagePersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();

        assertEquals(1, persistence.capture(state));
        state.applyIntegrity(SHIP, List.of(new BlockIntegrityChange(
                new BlockCell(0, 0, 0), STONE, 5, 3, 2)));
        drainUntilClean(state, persistence, failures, 1);
        persistence.flush(state, failures::add);

        assertTrue(failures.isEmpty());
        DamageState restored = new DamageState(DamageRuntimeConfig.defaults());
        new DamagePersister(store).loadAll(restored, new TickStamp(1L));
        assertEquals(2, restored.remainingIntegrity(SHIP, new BlockCell(0, 0, 0), STONE, 5));
    }

    @Test
    void captureCeilingFailsWithoutAcknowledgingDirtyState(@TempDir Path directory) {
        DamageState state = stateWithIntegrity(3);
        FileDamageStore store = new FileDamageStore(directory, new DamageCodec());
        AsyncDamagePersistence persistence = new AsyncDamagePersistence(store, 1, 2);
        List<Throwable> failures = new ArrayList<>();

        assertEquals(0, persistence.capture(state));
        persistence.drain(state, failures::add);

        assertEquals(1, failures.size());
        assertTrue(failures.get(0).getMessage().contains("2-record limit"));
        assertTrue(state.dirtyShips().contains(SHIP));
        assertTrue(store.load(SHIP).isEmpty());
        persistence.flush(state, failures::add);
    }

    @Test
    void retirementDeletesTheDurableFile(@TempDir Path directory) {
        DamageState state = stateWithIntegrity(1);
        FileDamageStore store = new FileDamageStore(directory, new DamageCodec());
        new DamagePersister(store).saveDirty(state);
        assertTrue(store.load(SHIP).isPresent());
        state.retire(SHIP);
        AsyncDamagePersistence persistence = new AsyncDamagePersistence(store, 1);
        List<Throwable> failures = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);

        while (!state.retiredShips().isEmpty() && System.nanoTime() < deadline) {
            persistence.capture(state);
            persistence.drain(state, failures::add);
            Thread.onSpinWait();
        }
        persistence.flush(state, failures::add);

        assertTrue(failures.isEmpty());
        assertTrue(state.retiredShips().isEmpty());
        assertTrue(store.load(SHIP).isEmpty());
    }

    @Test
    void writerRunsOffThreadAndItsStaleAcknowledgementCannotClearNewerState(
            @TempDir Path directory) throws InterruptedException {
        DamageState state = stateWithIntegrity(1);
        FileDamageStore delegate = new FileDamageStore(directory, new DamageCodec());
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<String> writerThread = new AtomicReference<>();
        DamageStore blocking = new ForwardingStore(delegate) {
            @Override
            public void save(dev.voidcraft.model.damage.DamageStateSnapshot snapshot) {
                writerThread.set(Thread.currentThread().getName());
                entered.countDown();
                await(release);
                super.save(snapshot);
            }
        };
        AsyncDamagePersistence persistence = new AsyncDamagePersistence(blocking, 8);
        List<Throwable> failures = new ArrayList<>();

        assertEquals(1, persistence.capture(state));
        assertTrue(entered.await(5, TimeUnit.SECONDS));
        state.applyIntegrity(SHIP, List.of(new BlockIntegrityChange(
                new BlockCell(0, 0, 0), STONE, 5, 3, 2)));
        release.countDown();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
        while (writerThread.get() != null && state.dirtyShips().contains(SHIP)
                && System.nanoTime() < deadline) {
            persistence.drain(state, failures::add);
            if (state.dirtyShips().contains(SHIP)) {
                persistence.capture(state);
            }
            Thread.onSpinWait();
        }
        persistence.flush(state, failures::add);

        assertTrue(failures.isEmpty());
        assertEquals("voidcraft-damage-writer", writerThread.get());
        DamageState restored = new DamageState(DamageRuntimeConfig.defaults());
        new DamagePersister(delegate).loadAll(restored, new TickStamp(5L));
        assertEquals(2, restored.remainingIntegrity(SHIP, new BlockCell(0, 0, 0), STONE, 5));
        assertTrue(state.dirtyShips().isEmpty());
    }

    @Test
    void shutdownReportsACompletedInFlightWriterFailure(@TempDir Path directory) {
        DamageState state = stateWithIntegrity(1);
        FileDamageStore delegate = new FileDamageStore(directory, new DamageCodec());
        java.util.concurrent.atomic.AtomicBoolean failFirst =
                new java.util.concurrent.atomic.AtomicBoolean(true);
        DamageStore failing = new ForwardingStore(delegate) {
            @Override
            public void save(dev.voidcraft.model.damage.DamageStateSnapshot snapshot) {
                if (failFirst.getAndSet(false)) {
                    throw new IllegalStateException("seeded asynchronous writer failure");
                }
                super.save(snapshot);
            }
        };
        AsyncDamagePersistence persistence = new AsyncDamagePersistence(failing, 8);
        List<Throwable> failures = new ArrayList<>();

        assertEquals(1, persistence.capture(state));
        persistence.flush(state, failures::add);

        assertEquals(1, failures.size());
        assertTrue(failures.get(0).getMessage().contains("seeded asynchronous writer failure"));
        assertTrue(state.dirtyShips().isEmpty(),
                "the later final snapshot still durably covers the failed earlier generation");
        assertTrue(delegate.load(SHIP).isPresent());
    }

    private static DamageState stateWithIntegrity(int entries) {
        DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        List<BlockIntegrityChange> changes = new ArrayList<>();
        for (int index = 0; index < entries; index++) {
            changes.add(new BlockIntegrityChange(
                    new BlockCell(index, 0, 0), STONE, 5, 5, 3));
        }
        state.applyIntegrity(SHIP, changes);
        return state;
    }

    private static void enqueue(DamageState state, long sequence) {
        state.enqueue(
                new DamageRequest(
                        HANDLE,
                        1L,
                        new WorldPoint(0.5, 0.5, 0.5),
                        new WorldPoint(0.5, 2.5, 0.5),
                        Optional.empty(),
                        1,
                        10,
                        DamageKind.RAY,
                        DamageIngress.PRIMARY,
                        0,
                        1,
                        "async:" + sequence,
                        sequence),
                new ModelPoint(0.5, 0.5, 0.5),
                new ModelPoint(0.5, 2.5, 0.5),
                Optional.empty(),
                new TickStamp(1L)).orElseThrow();
    }

    private static void drainUntilClean(
            DamageState state,
            AsyncDamagePersistence persistence,
            List<Throwable> failures,
            int budget) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5L);
        while (!state.dirtyShips().isEmpty() && System.nanoTime() < deadline) {
            assertTrue(persistence.capture(state) <= budget);
            persistence.drain(state, failures::add);
            Thread.onSpinWait();
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("timed out waiting for the persistence test latch");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(interrupted);
        }
    }

    private static class ForwardingStore implements DamageStore {
        private final DamageStore delegate;

        ForwardingStore(DamageStore delegate) {
            this.delegate = delegate;
        }

        @Override
        public Optional<dev.voidcraft.model.damage.DamageStateSnapshot> load(ShipKey ship) {
            return delegate.load(ship);
        }

        @Override
        public void save(dev.voidcraft.model.damage.DamageStateSnapshot snapshot) {
            delegate.save(snapshot);
        }

        @Override
        public void delete(ShipKey ship) {
            delegate.delete(ship);
        }

        @Override
        public List<dev.voidcraft.model.damage.DamageStateSnapshot> loadAll() {
            return delegate.loadAll();
        }
    }
}
