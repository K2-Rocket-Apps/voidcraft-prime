package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** chasestage: the power allocation file is written off the server thread, and its reads see the newest write. */
class WriteBehindPowerAllocationStoreTest {

    private static final ShipKey A = new ShipKey(7L);
    private static final ShipKey B = new ShipKey(8L);

    private static PowerAllocationPersistState state(ShipKey ship, int stored) {
        return new PowerAllocationPersistState(ship, Map.of(new PowerNodeId(9L), stored), Map.of());
    }

    /** The real files underneath, held at a gate, and the threads that wrote them. */
    private static final class Held implements PowerAllocationStore {
        final FilePowerAllocationStore files;
        final List<String> threads = Collections.synchronizedList(new ArrayList<>());
        volatile CountDownLatch gate = new CountDownLatch(0);

        Held(Path directory) {
            this.files = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        }

        private void pass() {
            threads.add(Thread.currentThread().getName());
            try {
                gate.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        @Override
        public Optional<PowerAllocationPersistState> load(ShipKey ship) {
            return files.load(ship);
        }

        @Override
        public void save(PowerAllocationPersistState state) {
            pass();
            files.save(state);
        }

        @Override
        public void delete(ShipKey ship) {
            pass();
            files.delete(ship);
        }

        @Override
        public List<PowerAllocationPersistState> loadAll() {
            return files.loadAll();
        }
    }

    @Test
    void savesAreWrittenOffTheCallersThreadAndReadAtOnce(@TempDir Path directory) {
        Held held = new Held(directory);
        held.files.save(state(B, 1));
        held.gate = new CountDownLatch(1);
        try (WriteBehindPowerAllocationStore store = new WriteBehindPowerAllocationStore(held, line -> { })) {
            store.save(state(A, 40));
            store.save(state(A, 41));
            store.delete(B);
            assertEquals(Optional.of(state(A, 41)), store.load(A), "the newest write, before it is on disk");
            assertEquals(Optional.empty(), store.load(B), "a delete waiting reads as no file");
            assertEquals(List.of(state(A, 41)), store.loadAll());
            held.gate.countDown();
            assertTrue(store.flush(5_000));
            assertEquals(0, store.failing());
        }
        FilePowerAllocationStore reopened = new FilePowerAllocationStore(directory, new PowerAllocationFrameCodec());
        assertEquals(Optional.of(state(A, 41)), reopened.load(A), "on disk once flushed");
        assertEquals(Optional.empty(), reopened.load(B));
        assertTrue(held.threads.stream().allMatch("voidcraft-allocation-writer"::equals), held.threads::toString);
    }
}
