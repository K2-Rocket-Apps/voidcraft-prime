package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.shield.FileShieldStore;
import dev.voidcraft.persistence.shield.ShieldCheckpointCodec;
import dev.voidcraft.persistence.shield.ShieldCodec;
import dev.voidcraft.persistence.shield.ShieldPersister;
import java.nio.file.Path;
import java.nio.file.Files;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetShieldCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(3));
    private static final Id ID = new Id(new UUID(39, 3), 1);

    @Test
    void cleanBankIsCapturedWithoutWalkingEmittersAndOnlyPublishedAfterAcknowledgement(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.persister.saveDirty(fixture.system);
        assertTrue(fixture.system.snapshotDirty().isEmpty());
        assertEquals(0, fixture.capture(0, 1).examined());
        assertTrue(fixture.jobs.isEmpty(), "zero work allowance cannot start another participant");
        var first = fixture.capture(1, 1);
        assertEquals(1, first.examined(), "retains one already-immutable published bank, not copied live records");
        assertEquals(Progress.PENDING, first.progress());
        assertTrue(first.checkpoint().isEmpty());
        fixture.nextJob();
        assertEquals(Progress.PENDING, fixture.capture(0, 1).progress());
        assertEquals(1, fixture.jobs.size());
        assertTrue(fixture.capture(128, 1).checkpoint().isEmpty());
        fixture.nextJob();
        var ready = fixture.capture(0, 2);
        assertEquals(Progress.READY, ready.progress());
        var retained = ready.checkpoint().orElseThrow();
        assertEquals(3, retained.generation());
        assertEquals(fixture.system.snapshot(SHIP).orElseThrow(), fixture.codec.decode(retained, SHIP));
        assertEquals(retained, fixture.capture(128, 2).checkpoint().orElseThrow());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void changedBankBeforeTheBarrierAcknowledgesCannotBeCapturedOrSaved(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.capture(1, 1);
        fixture.system.replaceRegion(SHIP, 0, new ShieldRegionState(
                ShieldRegion.FORWARD, 100, 12, true, false, 25, List.of())).orElseThrow();
        fixture.nextJob();
        assertEquals(Fault.CONFLICT, fixture.capture(128, 2).fault());
        fixture.persister.saveDirty(fixture.system);
        fixture.persister.flush(fixture.system, failure -> { throw failure.cause(); });
        assertTrue(fixture.store.load(SHIP).isEmpty());
        assertTrue(fixture.jobs.isEmpty());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void equalValuedReplacementAfterWriteSubmissionStillInvalidatesTheCapturedBank(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.capture(1, 1);
        fixture.nextJob();
        fixture.capture(0, 1);
        fixture.system.install(ShieldBankSnapshot.charged(SHIP, 100));
        fixture.nextJob();
        assertEquals(Fault.CONFLICT, fixture.capture(1, 2).fault());
        assertTrue(fixture.capture(1, 2).checkpoint().isEmpty());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void originalRecoveryGenerationAndChargeAreNotRecaptured(@TempDir Path path) {
        var fixture = new Fixture(path);
        var original = ShieldBankSnapshot.charged(SHIP, 500);
        fixture.retained = Optional.of(fixture.codec.encode(original, 2));
        fixture.capture(1, 1);
        fixture.nextJob();
        fixture.capture(0, 2);
        fixture.nextJob();
        var ready = fixture.capture(0, 2);
        assertEquals(Progress.READY, ready.progress());
        assertEquals(fixture.retained, ready.checkpoint());
        assertEquals(original, fixture.store.load(SHIP).orElseThrow());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void timeoutCannotReleaseAnUnfinishedWriterOrBecomeReadyAfterALateWrite(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.capture(1, 1);
        fixture.nextJob();
        fixture.capture(0, 2);
        fixture.clock.set(TimeUnit.SECONDS.toNanos(11));
        assertEquals(Fault.TIMEOUT, fixture.capture(0, 3).fault());
        assertThrows(IllegalStateException.class, () -> fixture.participant.release(ID, HANDLE));
        fixture.nextJob();
        assertEquals(Fault.TIMEOUT, fixture.capture(0, 4).fault());
        assertTrue(fixture.capture(0, 4).checkpoint().isEmpty());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void storageDeadlineIncludesSynchronousSubmissionTime(@TempDir Path path) {
        var fixture = new Fixture(path);
        var slow = new ShieldPersister(fixture.store, work -> {
            fixture.clock.addAndGet(TimeUnit.SECONDS.toNanos(11)); work.run();
        });
        var participant = new PlanetShieldCheckpoint(fixture.system, slow, fixture.clock::get);
        assertEquals(Fault.TIMEOUT, participant.capture(ID, HANDLE, Optional.empty(), 1, new TickStamp(1)).fault());
        assertTrue(fixture.store.load(SHIP).isEmpty());
        participant.release(ID, HANDLE);
    }

    @Test
    void foreignScopeNewerGenerationAndBackwardsTickRefuseBeforeWriting(@TempDir Path path) {
        var fixture = new Fixture(path);
        var original = fixture.codec.encode(ShieldBankSnapshot.charged(SHIP, 100), 4);
        fixture.retained = Optional.of(original);
        assertEquals(Fault.CONFLICT, fixture.capture(1, 1).fault());
        fixture.retained = Optional.of(new Checkpoint("power", 2, "shields/39", original.payload()));
        assertEquals(Fault.CONFLICT, fixture.capture(1, 1).fault());
        assertTrue(fixture.jobs.isEmpty());
        fixture.retained = Optional.empty();
        fixture.capture(1, 5);
        fixture.nextJob();
        assertEquals(Fault.CONFLICT, fixture.capture(1, 4).fault());
        assertTrue(fixture.jobs.isEmpty());
        assertTrue(fixture.store.load(SHIP).isEmpty());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void newerStoredSchemaHasANamedRefusalAndRetainsItsOriginalBytes(@TempDir Path path) throws Exception {
        var fixture = new Fixture(path);
        byte[] bytes = new ShieldCodec().encode(fixture.system.snapshot(SHIP).orElseThrow());
        ByteBuffer.wrap(bytes).putInt(8, 6);
        var crc = new CRC32();
        crc.update(bytes, 8, bytes.length - 8);
        ByteBuffer.wrap(bytes).putLong(crc.getValue());
        Path file = path.resolve("ship-39.dat");
        Files.write(file, bytes);
        fixture.capture(1, 1);
        fixture.nextJob();
        fixture.capture(0, 1);
        fixture.nextJob();
        assertEquals(Fault.UNSUPPORTED_SCHEMA, fixture.capture(0, 2).fault());
        assertTrue(fixture.capture(0, 2).checkpoint().isEmpty());
        fixture.persister.flush(fixture.system, failure -> { throw failure.cause(); });
        assertArrayEquals(bytes, Files.readAllBytes(file));
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void missingBankAndOffThreadCaptureDoNotInventStateOrAcquireWriterOwnership(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.system.uninstall(SHIP);
        assertEquals(Fault.UNKNOWN, fixture.capture(1, 1).fault());
        assertTrue(fixture.jobs.isEmpty());
        var failure = assertThrows(CompletionException.class,
                () -> CompletableFuture.runAsync(() -> fixture.capture(1, 1)).join());
        assertTrue(failure.getCause() instanceof IllegalStateException);
        assertTrue(fixture.jobs.isEmpty());
        assertTrue(fixture.store.load(SHIP).isEmpty());
    }

    private static final class Fixture {
        final ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final AtomicLong clock = new AtomicLong();
        final FileShieldStore store;
        final ShieldPersister persister;
        final ShieldCheckpointCodec codec = new ShieldCheckpointCodec();
        final PlanetShieldCheckpoint participant;
        Optional<Checkpoint> retained = Optional.empty();
        Fixture(Path path) {
            system.install(ShieldBankSnapshot.charged(SHIP, 100));
            store = new FileShieldStore(path, new ShieldCodec());
            persister = new ShieldPersister(store, jobs::add);
            participant = new PlanetShieldCheckpoint(system, persister, clock::get);
        }
        PlanetShieldCheckpoint.Capture capture(int budget, long tick) {
            return participant.capture(ID, HANDLE, retained, budget, new TickStamp(tick));
        }
        void nextJob() { CompletableFuture.runAsync(jobs.remove()).join(); }
    }
}
