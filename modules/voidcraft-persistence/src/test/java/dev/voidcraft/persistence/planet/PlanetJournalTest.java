package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetJournal;
import dev.voidcraft.domain.planet.PlanetTransforms;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Passenger;
import dev.voidcraft.model.planet.PlanetTransfer.PassengerKind;
import dev.voidcraft.model.planet.PlanetTransfer.Receipt;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetJournalTest {
    static final UUID SERVER = UUID.fromString("00000000-0000-0000-0000-000000000039");
    static final String DIGEST = "ab".repeat(32);
    static final long DAY = 86_400_000L;
    @TempDir Path directory;

    @Test
    void codecRoundTripChecksVersionLengthChecksumAndTrailingBytes() {
        PlanetJournalCodec codec = new PlanetJournalCodec();
        JournalState state = JournalState.empty(SERVER).allocate();
        byte[] encoded = codec.encode(state).copy();
        assertEquals(state, codec.decode(new Bytes(encoded)));
        for (int offset : new int[] {0, 4, 8, encoded.length - 1}) {
            byte[] corrupt = encoded.clone();
            corrupt[offset] ^= 1;
            assertThrows(IllegalArgumentException.class, () -> codec.decode(new Bytes(corrupt)));
        }
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(new Bytes(java.util.Arrays.copyOf(encoded, encoded.length - 1))));
        assertThrows(IllegalArgumentException.class,
                () -> codec.decode(new Bytes(java.util.Arrays.copyOf(encoded, encoded.length + 1))));
    }

    /**
     * Issue #41, ADR-0170 D4: a production manifest carries up to 64 passengers, SHIPYARD entities among them, and
     * the schema-1 codec round-trips it (SHIPYARD is appended, so ADR-0163's journals still read).
     */
    @Test
    void aManifestOfSixtyFourPassengersWithShipyardEntitiesRoundTrips() {
        Manifest base = manifest(List.of());
        ModelPoint anchor = base.request().source().frame().modelAnchor();
        List<Passenger> passengers = new ArrayList<>();
        for (int i = 0; i < PlanetTransfer.MAX_PASSENGERS; i++) {
            PassengerKind kind = i < PlanetTransfer.MAX_PLAYERS ? PassengerKind.PLAYER
                    : i % 3 == 0 ? PassengerKind.SHIPYARD : i % 3 == 1 ? PassengerKind.MOB : PassengerKind.ITEM;
            passengers.add(new Passenger(new UUID(41, i), kind, anchor,
                    kind == PassengerKind.PLAYER ? Optional.empty() : Optional.of("minecraft:armor_stand")));
        }
        Manifest manifest = new Manifest(base.request(), base.requestFingerprint(), base.fenced(), base.hullBlocks(),
                base.occupiedColumns(), base.hullFingerprint(), passengers, List.of());
        JournalState state = new JournalState(SERVER, 2, 1, 0, 0, Optional.of(new Record(manifest, Stage.ADMITTED,
                true, 0)), List.of());
        PlanetJournalCodec codec = new PlanetJournalCodec();
        assertEquals(state, codec.decode(codec.encode(state)));
        assertEquals(3, PassengerKind.SHIPYARD.ordinal());
        List<Passenger> tooManyPlayers = new ArrayList<>(passengers.subList(0, PlanetTransfer.MAX_PLAYERS));
        tooManyPlayers.add(new Passenger(new UUID(41, 999), PassengerKind.PLAYER, anchor, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new Manifest(base.request(), base.requestFingerprint(),
                base.fenced(), base.hullBlocks(), base.occupiedColumns(), base.hullFingerprint(), tooManyPlayers,
                List.of()));
        List<Passenger> tooMany = new ArrayList<>(passengers);
        tooMany.add(new Passenger(new UUID(41, 1_000), PassengerKind.MOB, anchor, Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> new Manifest(base.request(), base.requestFingerprint(),
                base.fenced(), base.hullBlocks(), base.occupiedColumns(), base.hullFingerprint(), tooMany,
                List.of()));
    }

    @Test
    void snapshotsOwnTheirByteArraysAndLists() {
        byte[] input = {1, 2, 3};
        Bytes owned = new Bytes(input);
        input[0] = 99;
        byte[] read = owned.copy();
        read[1] = 99;
        assertArrayEquals(new byte[] {1, 2, 3}, owned.copy());
        assertEquals(new Bytes(new byte[] {1, 2, 3}), owned);
        List<Receipt> receipts = new ArrayList<>();
        receipts.add(receipt(1, 0));
        JournalState state = state(1, 1, 0, 0, receipts);
        receipts.clear();
        assertEquals(1, state.receipts().size());
        assertThrows(UnsupportedOperationException.class, () -> state.receipts().clear());
    }

    @Test
    void missingAndUnreadableAreDifferentAndUnreadableDataIsNotOverwritten() throws Exception {
        MemoryStore missing = new MemoryStore();
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(missing, SERVER)) {
            assertTrue(journal.usable());
            assertEquals(0, journal.snapshot().allocatedThrough());
        }
        for (boolean unreadable : new boolean[] {true, false}) {
            MemoryStore bad = new MemoryStore();
            bad.readFailure = unreadable;
            bad.bytes = Optional.of(new Bytes(new byte[] {7, 8, 9}));
            try (AsyncPlanetJournal journal = new AsyncPlanetJournal(bad, SERVER)) {
                assertFalse(journal.usable());
                assertThrows(IllegalStateException.class, journal::snapshot,
                        "unreadable storage must not be observable as a valid empty journal");
                assertFalse(journal.submit(JournalState.empty(SERVER).allocate(), 0).accepted());
                assertEquals(0, bad.writes);
                assertArrayEquals(new byte[] {7, 8, 9}, bad.bytes.orElseThrow().copy());
            }
        }
    }

    @Test
    void allocationDoesNotBecomeUsableBeforeAcknowledgementAndQueueIncludesUndrainedJobs() throws Exception {
        MemoryStore store = new MemoryStore();
        store.gate = new CountDownLatch(1);
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            JournalState one = journal.snapshot().allocate();
            PlanetJournal.Submission first = journal.submit(one, 0);
            assertTrue(first.accepted());
            JournalState two = one.allocate();
            assertTrue(journal.submit(two, 1).accepted());
            assertEquals(Fault.CAPACITY, journal.submit(two.allocate(), 2).fault());
            assertEquals(0, journal.snapshot().allocatedThrough(), "no request ID is issued from speculative state");
            assertTrue(journal.drain().isEmpty());
            store.gate.countDown();
            assertTrue(store.twoWrites.await(5, TimeUnit.SECONDS));
            assertEquals(0, journal.snapshot().allocatedThrough(), "writer cannot publish to the game thread");
            assertEquals(Fault.CAPACITY, journal.submit(two.allocate(), 2).fault());
            List<PlanetJournal.WriteCompletion> done = awaitCompletions(journal, 2);
            assertTrue(done.stream().allMatch(PlanetJournal.WriteCompletion::durable));
            assertEquals(first.token(), done.get(0).token());
            assertEquals(2, journal.snapshot().allocatedThrough());
            assertTrue(journal.drain().isEmpty(), "an acknowledgement is delivered once");
            try (AsyncPlanetJournal restarted = new AsyncPlanetJournal(store, SERVER)) {
                assertEquals(2, restarted.snapshot().allocatedThrough());
                assertEquals(3, restarted.snapshot().allocate().allocatedThrough());
            }
        }
    }

    @Test
    void failurePoisonsQueuedSuccessorsAndLateCompletionCannotReenableAdmission() throws Exception {
        MemoryStore store = new MemoryStore();
        store.gate = new CountDownLatch(1);
        store.writeFailure = true;
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            JournalState one = journal.snapshot().allocate();
            journal.submit(one, 0);
            journal.submit(one.allocate(), 1);
            store.gate.countDown();
            List<PlanetJournal.WriteCompletion> done = awaitCompletions(journal, 2);
            assertTrue(done.stream().noneMatch(PlanetJournal.WriteCompletion::durable));
            assertFalse(journal.usable());
            assertEquals(0, journal.snapshot().allocatedThrough());
            assertEquals(1, store.writes, "the queued successor never overwrites the failed predecessor");
        }
        MemoryStore slow = new MemoryStore();
        slow.gate = new CountDownLatch(1);
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(slow, SERVER)) {
            journal.submit(journal.snapshot().allocate(), 0);
            assertTrue(slow.entered.await(5, TimeUnit.SECONDS));
            journal.invalidate(Fault.TIMEOUT);
            slow.gate.countDown();
            List<PlanetJournal.WriteCompletion> done = awaitCompletions(journal, 1);
            assertFalse(done.get(0).durable(), "late disk success is not permission to mutate the engine");
            assertFalse(journal.usable());
            assertFalse(journal.submit(journal.snapshot().allocate(), 0).accepted());
        }
    }

    @Test
    void everyDurabilityBoundaryMustSucceedAndFailureNeverClaimsDurable() throws Exception {
        for (String failure : List.of("force", "rename", "directory")) {
            Path folder = directory.resolve(failure);
            Files.createDirectories(folder);
            TestOperations operations = new TestOperations(failure);
            FilePlanetJournal store = new FilePlanetJournal(folder.resolve("journal.dat"), operations);
            try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
                journal.submit(journal.snapshot().allocate(), 0);
                List<PlanetJournal.WriteCompletion> done = awaitCompletions(journal, 1);
                assertEquals(Fault.DURABILITY_UNAVAILABLE, done.get(0).fault());
                assertFalse(done.get(0).durable());
                assertFalse(journal.usable());
                assertEquals(0, journal.snapshot().allocatedThrough());
            }
        }
    }

    @Test
    void receiptsExpireOnlyAfterDurableWatermarkAndSurviveAnInterruptedCompaction() throws Exception {
        JournalState original = state(4, 3, 0, 6 * DAY,
                List.of(receipt(1, 0), receipt(2, 2 * DAY), receipt(3, 5 * DAY)));
        JournalState watermark = original.markExpired(8 * DAY, 4_096);
        assertEquals(1, watermark.expiredThrough());
        assertEquals(3, watermark.receipts().size(), "watermark commit retains the receipts first");
        assertEquals(8 * DAY, watermark.clockMillis());
        assertEquals(1, watermark.markExpired(3 * DAY, 4_096).expiredThrough(), "clock rollback cannot resurrect IDs");
        MemoryStore store = new MemoryStore();
        store.bytes = Optional.of(new PlanetJournalCodec().encode(original));
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            assertEquals(Fault.CONFLICT, journal.submit(watermark.pruneExpired(), original.generation()).fault(),
                    "a caller cannot skip the durable watermark generation");
            journal.submit(watermark, original.generation());
            assertTrue(awaitCompletions(journal, 1).get(0).durable());
        }
        try (AsyncPlanetJournal recovered = new AsyncPlanetJournal(store, SERVER)) {
            assertEquals(1, recovered.snapshot().expiredThrough());
            assertEquals(3, recovered.snapshot().receipts().size());
            recovered.submit(recovered.snapshot().pruneExpired(), recovered.snapshot().generation());
            assertTrue(awaitCompletions(recovered, 1).get(0).durable());
            assertEquals(List.of(receipt(2, 2 * DAY), receipt(3, 5 * DAY)), recovered.snapshot().receipts());
            assertEquals(Fault.EXPIRED, recovered.snapshot().replay(new Id(SERVER, 1), DIGEST).fault());
            assertEquals(Fault.CONFLICT, recovered.snapshot().replay(new Id(SERVER, 2), "cd".repeat(32)).fault());
        }
    }

    @Test
    void receiptCapacitySequenceExhaustionAndForeignJournalAreNamedRefusals() throws Exception {
        List<Receipt> receipts = new ArrayList<>();
        for (int n = 1; n <= 4_096; n++) { receipts.add(receipt(n, 0)); }
        JournalState full = state(1, 4_096, 0, 0, receipts);
        assertThrows(IllegalStateException.class, full::allocate);
        receipts.add(receipt(4_097, 0));
        assertThrows(IllegalArgumentException.class, () -> state(1, 4_097, 0, 0, receipts));
        assertEquals(1, full.markExpired(0, 4_095).expiredThrough());
        assertThrows(IllegalStateException.class, () -> state(1, Long.MAX_VALUE, 0, 0, List.of()).allocate());
        MemoryStore store = new MemoryStore();
        store.bytes = Optional.of(new PlanetJournalCodec().encode(JournalState.empty(SERVER)));
        try (AsyncPlanetJournal foreign = new AsyncPlanetJournal(store, UUID.randomUUID())) {
            assertFalse(foreign.usable());
            assertEquals(0, store.writes);
        }
    }

    @Test
    void completeManifestRoundTripsAtEveryStageAndOwnsCheckpointBytes() {
        byte[] original = {10, 20, 30};
        Checkpoint checkpoint = new Checkpoint("components", 17, "scoped-store-generation-17", new Bytes(original));
        Manifest manifest = manifest(List.of(checkpoint));
        original[0] = 99;
        PlanetJournalCodec codec = new PlanetJournalCodec();
        for (Stage stage : Stage.values()) {
            Record active = new Record(manifest, stage, true, 0);
            JournalState state = new JournalState(SERVER, 2, 1, 0, 0, Optional.of(active), List.of());
            JournalState decoded = codec.decode(codec.encode(state));
            assertEquals(state, decoded);
            assertArrayEquals(new byte[] {10, 20, 30}, decoded.active().orElseThrow().manifest()
                    .checkpoints().get(0).payload().copy());
        }
        Manifest oversized = manifest(List.of(new Checkpoint("components", 17, "generation-17",
                new Bytes(new byte[1 << 20]))));
        JournalState tooLarge = new JournalState(SERVER, 2, 1, 0, 0,
                Optional.of(new Record(oversized, Stage.FENCED, true, 0)), List.of());
        assertThrows(IllegalArgumentException.class, () -> codec.encode(tooLarge),
                "the limit covers the encoded bundle, not just checkpoint payloads");
    }

    @Test
    void validChecksumsCannotHideOversizedCountsOrFutureSchema() {
        PlanetJournalCodec codec = new PlanetJournalCodec();
        Bytes empty = codec.encode(JournalState.empty(SERVER));
        byte[] payload = PlanetJournalCodec.unframe(PlanetJournalCodec.MAGIC, empty,
                PlanetJournalCodec.MAX_FILE_BYTES).copy();
        ByteBuffer.wrap(payload).putInt(49, Integer.MAX_VALUE);
        Bytes hostileCount = PlanetJournalCodec.frame(PlanetJournalCodec.MAGIC, new Bytes(payload));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(hostileCount));
        byte[] future = empty.copy();
        ByteBuffer.wrap(future).putInt(4, 2);
        MemoryStore store = new MemoryStore();
        store.bytes = Optional.of(new Bytes(future));
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            assertFalse(journal.usable());
            assertEquals(Fault.UNSUPPORTED_SCHEMA, journal.fault());
            assertArrayEquals(future, store.bytes.orElseThrow().copy());
            assertEquals(0, store.writes);
        }
    }

    @Test
    void terminalGameplayOutcomeCannotDiscardUnresolvedStorageOrChangeTheManifest() throws Exception {
        Manifest manifest = manifest(List.of(new Checkpoint("power", 11, "power-generation-11",
                new Bytes(new byte[] {7}))));
        Record obligation = new Record(manifest, Stage.TERMINAL, true, 0);
        Receipt outcome = new Receipt(manifest.request().id(), manifest.requestFingerprint(), Outcome.DESTINATION, 0);
        JournalState unresolved = new JournalState(SERVER, 4, 1, 0, 0, Optional.of(obligation), List.of(outcome));
        assertThrows(IllegalStateException.class, unresolved::allocate);
        JournalState aged = unresolved.markExpired(100 * DAY, 0);
        assertEquals(0, aged.expiredThrough());
        assertEquals(List.of(outcome), aged.pruneExpired().receipts());
        MemoryStore store = new MemoryStore();
        store.bytes = Optional.of(new PlanetJournalCodec().encode(unresolved));
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            assertEquals(Fault.CONFLICT, journal.submit(new JournalState(SERVER, 5, 1, 0, 0,
                    Optional.empty(), List.of(outcome)), 4).fault());
            Manifest altered = manifest(List.of(new Checkpoint("power", 12, "power-generation-12",
                    new Bytes(new byte[] {8}))));
            assertEquals(Fault.CONFLICT, journal.submit(new JournalState(SERVER, 5, 1, 0, 0,
                    Optional.of(new Record(altered, Stage.TERMINAL, true, 0)), List.of(outcome)), 4).fault());
            assertEquals(0, store.writes);
            assertEquals(Optional.of(obligation), journal.snapshot().replay(manifest.request().id(),
                    manifest.requestFingerprint()).active());
        }
    }

    @Test
    void watermarkCannotDeleteReceiptsWhileItsAcknowledgementIsStillQueued() throws Exception {
        MemoryStore store = new MemoryStore();
        JournalState original = state(2, 1, 0, 0, List.of(receipt(1, 0)));
        store.bytes = Optional.of(new PlanetJournalCodec().encode(original));
        store.gate = new CountDownLatch(1);
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            JournalState watermark = original.markExpired(8 * DAY, 4_096);
            assertTrue(journal.submit(watermark, 2).accepted());
            assertEquals(Fault.CONFLICT, journal.submit(watermark.pruneExpired(), 3).fault());
            store.gate.countDown();
            assertTrue(awaitCompletions(journal, 1).get(0).durable());
            assertTrue(journal.submit(watermark.pruneExpired(), 3).accepted());
            assertTrue(awaitCompletions(journal, 1).get(0).durable());
        }
    }

    @Test
    void failedCompactionRetainsOldReceiptsAndOnlyAcknowledgementCanOpenAnEngineGate() throws Exception {
        MemoryStore store = new MemoryStore();
        JournalState original = state(2, 1, 0, 0, List.of(receipt(1, 0)));
        store.bytes = Optional.of(new PlanetJournalCodec().encode(original));
        store.writeFailure = true;
        int engineCalls = 0;
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, SERVER)) {
            journal.submit(original.markExpired(8 * DAY, 4_096), 2);
            for (PlanetJournal.WriteCompletion completion : awaitCompletions(journal, 1)) {
                if (completion.durable()) { engineCalls++; }
            }
            assertEquals(0, engineCalls, "failed acknowledgement never authorizes the consumer's engine gate");
            assertEquals(original, new PlanetJournalCodec().decode(store.bytes.orElseThrow()));
        }
    }

    @Test
    void gameThreadMethodsRejectCallsFromAWorker() throws Exception {
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(new MemoryStore(), SERVER)) {
            var failure = new java.util.concurrent.atomic.AtomicReference<Throwable>();
            Thread outsider = new Thread(() -> {
                try { journal.drain(); } catch (Throwable caught) { failure.set(caught); }
            });
            outsider.start();
            outsider.join(5_000);
            assertTrue(failure.get() instanceof IllegalStateException);
        }
    }

    @Test
    void aStaleFileWriterCannotOverwriteAnotherOpenersAcknowledgedState() throws Exception {
        Path file = directory.resolve("journal.dat");
        FilePlanetJournal old = new FilePlanetJournal(file, new TestOperations(""));
        FilePlanetJournal fresh = new FilePlanetJournal(file, new TestOperations(""));
        assertTrue(old.read().isEmpty());
        assertTrue(fresh.read().isEmpty());
        PlanetJournalCodec codec = new PlanetJournalCodec();
        Bytes newer = codec.encode(JournalState.empty(SERVER).allocate());
        fresh.write(newer);
        byte[] before = Files.readAllBytes(file);
        assertThrows(IOException.class, () -> old.write(codec.encode(JournalState.empty(SERVER))));
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void closingTheJournalCannotPublishALateEngineAuthorization() throws Exception {
        AsyncPlanetJournal journal = new AsyncPlanetJournal(new MemoryStore(), SERVER);
        journal.submit(journal.snapshot().allocate(), 0);
        journal.close();
        assertFalse(journal.usable());
        List<PlanetJournal.WriteCompletion> late = journal.drain();
        assertEquals(1, late.size());
        assertFalse(late.get(0).durable());
        assertEquals(Fault.CLOSED, late.get(0).fault());
        assertFalse(journal.submit(JournalState.empty(SERVER).allocate(), 0).accepted());
    }

    static Manifest manifest(List<Checkpoint> checkpoints) {
        CelestialKey earth = PlanetBindingStoreTest.EARTH;
        DimensionKey space = new DimensionKey("voidcraft", "space");
        PlanetBinding binding = PlanetBindingStoreTest.EARTH_MAP;
        ModelPoint anchor = new ModelPoint(20_000_003, 65, -20_000_004);
        Motion source = new Motion(new ShipFrame(space, anchor, new WorldPoint(300, 145_128, -20),
                Rotation.ofAxisAngle(1, 2, 3, 0.4), 1), new WorldVector(3, -4, 12), new WorldVector(0, 0.1, 0));
        BodyFrame body = new BodyFrame(earth, space, 20, WorldPoint.ORIGIN, Rotation.IDENTITY,
                WorldVector.ZERO, WorldVector.ZERO);
        SurfaceMotion relative = PlanetTransforms.captureAssisted(binding, body, source, false);
        Motion destination = new Motion(PlanetTransforms.surfaceFrame(binding, relative), relative.linearVelocity(),
                relative.angularVelocity());
        ShipHandle expected = new ShipHandle(new ShipKey(39), ShipEpoch.INITIAL);
        Request request = new Request(new Id(SERVER, 1), expected, "qualified-adapter/ship-39", binding,
                Direction.DESCEND, source, destination, relative, 20);
        return new Manifest(request, new PlanetJournalCodec().fingerprint(request),
                new ShipHandle(expected.ship(), expected.epoch().next()), 50, 1, DIGEST,
                List.of(new Passenger(SERVER, PassengerKind.PLAYER, anchor, Optional.of("helm")),
                        new Passenger(new UUID(0, 40), PassengerKind.ITEM, anchor, Optional.empty())), checkpoints);
    }

    static JournalState state(long generation, long allocated, long expired, long clock, List<Receipt> receipts) {
        return new JournalState(SERVER, generation, allocated, expired, clock, Optional.empty(), receipts);
    }

    static Receipt receipt(long sequence, long time) {
        return new Receipt(new Id(SERVER, sequence), DIGEST, Outcome.DESTINATION, time);
    }

    static List<PlanetJournal.WriteCompletion> awaitCompletions(AsyncPlanetJournal journal, int count)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        List<PlanetJournal.WriteCompletion> result = new ArrayList<>();
        while (result.size() < count && System.nanoTime() < deadline) {
            result.addAll(journal.drain());
            if (result.size() < count) { Thread.sleep(2); }
        }
        assertEquals(count, result.size(), "writer acknowledgements returned within the test deadline");
        return result;
    }

    static final class MemoryStore implements PlanetJournalStore {
        volatile Optional<Bytes> bytes = Optional.empty();
        volatile int writes;
        volatile boolean readFailure;
        volatile boolean writeFailure;
        volatile CountDownLatch gate = new CountDownLatch(0);
        final CountDownLatch entered = new CountDownLatch(1);
        final CountDownLatch twoWrites = new CountDownLatch(2);

        @Override public Optional<Bytes> read() throws IOException {
            if (readFailure) { throw new IOException("access denied"); }
            return bytes;
        }

        @Override public void write(Bytes value) throws IOException {
            writes++;
            entered.countDown();
            try {
                if (!gate.await(5, TimeUnit.SECONDS)) { throw new IOException("test gate timed out"); }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException(interrupted);
            }
            if (writeFailure) { throw new IOException("disk full"); }
            bytes = Optional.of(value);
            twoWrites.countDown();
        }
    }

    /** Real temporary files, with injected fsync/rename failures; this is not a filesystem qualification. */
    static final class TestOperations extends DurablePlanetFile.NioOperations {
        private final String failure;
        TestOperations(String failure) { this.failure = failure; }

        @Override public void forceWrite(Path file, Bytes bytes) throws IOException {
            if (failure.equals("force")) { throw new IOException("force refused"); }
            super.forceWrite(file, bytes);
        }

        @Override public void atomicReplace(Path source, Path destination) throws IOException {
            if (failure.equals("rename")) { throw new IOException("rename refused"); }
            super.atomicReplace(source, destination);
        }

        @Override public void syncDirectory(Path folder) throws IOException {
            if (failure.equals("directory")) { throw new IOException("directory sync refused"); }
        }
    }
}
