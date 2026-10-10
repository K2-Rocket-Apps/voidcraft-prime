package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import dev.voidcraft.model.content.VesselRecordState;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AsyncVesselLedgerTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "skiff");

    @TempDir
    Path directory;

    private static VesselLedgerRecord record(int revision, VesselRecordState state) {
        return new VesselLedgerRecord(KEY, revision, state, 7L, 100L);
    }

    /** A store whose saves are recorded, and which can be told to fail or to wait. */
    private static final class RecordingStore implements VesselLedgerStore {
        final List<VesselLedgerSnapshot> saved = new CopyOnWriteArrayList<>();
        final List<String> threads = new CopyOnWriteArrayList<>();
        volatile boolean failing;
        volatile CountDownLatch gate = new CountDownLatch(0);

        @Override
        public Optional<VesselLedgerSnapshot> load() {
            return Optional.empty();
        }

        @Override
        public void save(VesselLedgerSnapshot snapshot) {
            try {
                gate.await(5, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            if (failing) {
                throw new UncheckedIOException(new IOException("disk full"));
            }
            threads.add(Thread.currentThread().getName());
            saved.add(snapshot);
        }
    }

    private static void awaitSaves(RecordingStore store, int count) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (store.saved.size() < count && System.nanoTime() < deadline) {
            Thread.sleep(5);
        }
        assertEquals(count, store.saved.size(), "the writer finished its writes");
    }

    @Test
    @DisplayName("a put changes memory at once, but its callback runs only from drain, on the calling thread")
    void drainRunsCallbacks() throws Exception {
        RecordingStore store = new RecordingStore();
        try (AsyncVesselLedger ledger = new AsyncVesselLedger(store)) {
            AtomicInteger durable = new AtomicInteger();
            AtomicInteger failed = new AtomicInteger();
            List<Thread> ran = new ArrayList<>();
            ledger.put(record(1, VesselRecordState.SPAWNING), () -> {
                durable.incrementAndGet();
                ran.add(Thread.currentThread());
            }, failed::incrementAndGet);
            assertEquals(Optional.of(record(1, VesselRecordState.SPAWNING)), ledger.record(KEY, 1),
                    "memory is changed at once");
            awaitSaves(store, 1);
            assertEquals(0, durable.get(), "the callback waits for drain");
            ledger.drain();
            assertEquals(1, durable.get());
            assertEquals(0, failed.get());
            assertEquals(List.of(Thread.currentThread()), ran, "run on the thread that drained, not the writer");
            assertEquals("voidcraft-vessel-ledger-writer", store.threads.get(0));
            ledger.drain();
            assertEquals(1, durable.get(), "a callback runs once");
        }
    }

    @Test
    @DisplayName("two puts in a row both land, in order, each write holding everything before it")
    void putsLandInOrder() throws Exception {
        RecordingStore store = new RecordingStore();
        store.gate = new CountDownLatch(1);
        try (AsyncVesselLedger ledger = new AsyncVesselLedger(store)) {
            ledger.put(record(1, VesselRecordState.SPAWNING), () -> { }, () -> { });
            ledger.put(record(1, VesselRecordState.STANDING), () -> { }, () -> { });
            ledger.put(record(2, VesselRecordState.SPAWNING), () -> { }, () -> { });
            store.gate.countDown();
            awaitSaves(store, 3);
            assertEquals(1, store.saved.get(0).records().size());
            assertEquals(VesselRecordState.STANDING, store.saved.get(1).records().get(0).state());
            assertEquals(2, store.saved.get(2).records().size());
            assertEquals(store.saved.get(2).records(), ledger.records());
        }
    }

    @Test
    @DisplayName("a store that throws runs the failure callback and never the durable one")
    void failedWrite() throws Exception {
        RecordingStore store = new RecordingStore();
        store.failing = true;
        try (AsyncVesselLedger ledger = new AsyncVesselLedger(store)) {
            AtomicInteger durable = new AtomicInteger();
            AtomicInteger failed = new AtomicInteger();
            ledger.put(record(1, VesselRecordState.SPAWNING), durable::incrementAndGet, failed::incrementAndGet);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (failed.get() == 0 && System.nanoTime() < deadline) {
                ledger.drain();
                Thread.sleep(5);
            }
            assertEquals(1, failed.get());
            assertEquals(0, durable.get());
        }
    }

    @Test
    @DisplayName("a ledger over a corrupt file is unusable, says why, refuses every put and leaves the file alone")
    void unusable() throws IOException {
        Path file = directory.resolve("space-vessels.dat");
        byte[] junk = new byte[40];
        junk[3] = 9;
        Files.write(file, junk);
        try (AsyncVesselLedger ledger = new AsyncVesselLedger(
                new FileVesselLedgerStore(directory, new VesselLedgerCodec()))) {
            assertFalse(ledger.usable());
            assertFalse(ledger.unusableReason().isEmpty());
            assertEquals(List.of(), ledger.records());
            assertThrows(IllegalStateException.class,
                    () -> ledger.put(record(1, VesselRecordState.SPAWNING), () -> { }, () -> { }));
        }
        assertArrayEquals(junk, Files.readAllBytes(file), "never overwritten");
    }

    @Test
    @DisplayName("a ledger over a newer schema is unusable too")
    void newerSchema() throws IOException {
        byte[] current = new VesselLedgerCodec().encode(VesselLedgerSnapshot.empty());
        // Rebuild the frame at version 2: checksum over (version, body), where the body is the zero count.
        java.io.ByteArrayOutputStream payload = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(payload)) {
            out.writeInt(2);
            out.writeInt(0);
        }
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(payload.toByteArray());
        java.io.ByteArrayOutputStream whole = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(whole)) {
            out.writeLong(crc.getValue());
            out.write(payload.toByteArray());
        }
        assertEquals(current.length, whole.size());
        Files.write(directory.resolve("space-vessels.dat"), whole.toByteArray());
        try (AsyncVesselLedger ledger = new AsyncVesselLedger(
                new FileVesselLedgerStore(directory, new VesselLedgerCodec()))) {
            assertFalse(ledger.usable());
            assertTrue(ledger.unusableReason().contains("schema"), ledger.unusableReason());
        }
    }

    @Test
    @DisplayName("a ledger with no room for another record reports the put as failed rather than throwing")
    void full() {
        RecordingStore store = new RecordingStore();
        try (AsyncVesselLedger ledger = new AsyncVesselLedger(store)) {
            AtomicInteger failed = new AtomicInteger();
            for (int i = 1; i <= VesselLedgerSnapshot.MAX_RECORDS; i++) {
                ledger.put(new VesselLedgerRecord(new CelestialKey("pack", "v" + i), 1,
                        VesselRecordState.STANDING, 1L, 1L), () -> { }, failed::incrementAndGet);
            }
            ledger.put(record(1, VesselRecordState.SPAWNING), () -> { }, failed::incrementAndGet);
            ledger.drain();
            assertEquals(1, failed.get());
            assertEquals(VesselLedgerSnapshot.MAX_RECORDS, ledger.records().size());
        }
    }
}
