package dev.voidcraft.bootstrap.planet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.combat.CombatStatusCheckpointCodec;
import dev.voidcraft.persistence.combat.CombatStatusCodec;
import dev.voidcraft.persistence.combat.CombatStatusPersister;
import dev.voidcraft.persistence.combat.FileCombatStatusStore;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PlanetCombatCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(3));
    private static final Id ID = new Id(new UUID(39, 4), 1);

    @Test
    void retainsCleanHistoryInConstantWorkAndWaitsForTheActualWriter(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.persister.saveDirty(fixture.system);
        assertTrue(fixture.system.snapshotDirty().isEmpty());
        assertEquals(0, fixture.capture(0, 1).examined());
        assertTrue(fixture.jobs.isEmpty());
        var first = fixture.capture(1, 1);
        assertEquals(1, first.examined());
        assertEquals(Progress.PENDING, first.progress());
        fixture.nextJob();
        assertEquals(Progress.PENDING, fixture.capture(0, 1).progress());
        assertTrue(fixture.capture(128, 1).checkpoint().isEmpty());
        assertEquals(1, fixture.jobs.size(), "polling must not submit a second write");
        fixture.nextJob();
        var ready = fixture.capture(0, 2);
        assertEquals(Progress.READY, ready.progress());
        assertEquals(fixture.system.record(SHIP).orElseThrow(),
                fixture.codec.decode(ready.checkpoint().orElseThrow(), SHIP));
        assertEquals(3, ready.checkpoint().orElseThrow().generation());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void anUncountedStructureChangeInvalidatesAnOtherwiseIdenticalRecord(@TempDir Path path) {
        var fixture = new Fixture(path);
        var record = fixture.system.record(SHIP).orElseThrow();
        fixture.capture(1, 1);
        fixture.system.onStructureChanged(new ShipStructureChange(HANDLE, BlockRegion.of(new BlockCell(0, 0, 0)),
                StructureChangeKind.values()[0], new TickStamp(2), Optional.empty()));
        assertTrue(record == fixture.system.record(SHIP).orElseThrow());
        fixture.nextJob();
        assertEquals(Fault.CONFLICT, fixture.capture(0, 2).fault());
        assertTrue(fixture.jobs.isEmpty());
        assertTrue(fixture.store.loadForTransfer(SHIP).isEmpty());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void equalRecordReplacementInvalidatesTheCaptureAfterTheWriteWasSubmitted(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.capture(1, 1);
        fixture.nextJob();
        fixture.capture(0, 1);
        var before = fixture.system.record(SHIP).orElseThrow();
        fixture.system.install(new ShipCombatRecord(before.ship(), before.status(), before.since(), before.cause(),
                before.fielded(), before.generatorsFielded(), before.peakBlocks()));
        fixture.system.tick(2, List.of(SHIP));
        assertEquals(before, fixture.system.record(SHIP).orElseThrow());
        fixture.nextJob();
        assertEquals(Fault.CONFLICT, fixture.capture(0, 2).fault());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void recoveryRewritesTheOriginalPayloadAndGenerationWithoutReplacingLiveState(@TempDir Path path) {
        var fixture = new Fixture(path);
        var original = ShipCombatRecord.fresh(SHIP, 99);
        fixture.retained = Optional.of(fixture.codec.encode(original, 2));
        fixture.capture(1, 1);
        fixture.nextJob();
        fixture.capture(0, 2);
        fixture.nextJob();
        var ready = fixture.capture(0, 2);
        assertEquals(Progress.READY, ready.progress());
        assertEquals(fixture.retained, ready.checkpoint());
        assertEquals(original, fixture.store.loadForTransfer(SHIP).orElseThrow());
        assertEquals(128, fixture.system.record(SHIP).orElseThrow().peakBlocks());
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void lateWriteNeverRevivesATimeoutOrAllowsEarlyRelease(@TempDir Path path) {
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
    void pendingBootRecordAndUnsettledLiveStateCannotStartACheckpoint(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.system.reset(SHIP, 5);
        assertEquals(Fault.UNKNOWN, fixture.capture(1, 1).fault());
        assertTrue(fixture.jobs.isEmpty());
        fixture.system.tick(6, List.of(SHIP));
        fixture.store.save(ShipCombatRecord.fresh(SHIP, 99));
        fixture.persister.loadAll((name, failure) -> { throw failure; });
        assertEquals(Fault.UNREADABLE, fixture.capture(1, 6).fault());
        assertTrue(fixture.jobs.isEmpty());
        fixture.participant.release(ID, HANDLE);
        assertEquals(1, fixture.persister.installPending(fixture.system), "no persister fence was acquired");
    }

    @Test
    void storageDeadlineIncludesTimeInsideSubmission(@TempDir Path path) {
        var fixture = new Fixture(path);
        var slow = new CombatStatusPersister(fixture.store, work -> {
            fixture.clock.addAndGet(TimeUnit.SECONDS.toNanos(11)); work.run();
        });
        var participant = new PlanetCombatCheckpoint(fixture.system, slow, fixture.clock::get);
        assertEquals(Fault.TIMEOUT, participant.capture(ID, HANDLE, Optional.empty(), 1, new TickStamp(1)).fault());
        assertTrue(fixture.store.loadForTransfer(SHIP).isEmpty());
        participant.release(ID, HANDLE);
    }

    @Test
    void newerSchemaIsRefusedByNameAndLeftByteForByte(@TempDir Path path) throws Exception {
        var fixture = new Fixture(path);
        byte[] bytes = new CombatStatusCodec().encode(fixture.system.record(SHIP).orElseThrow());
        ByteBuffer.wrap(bytes).putInt(8, 2);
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
        assertEquals(0, fixture.persister.saveDirty(fixture.system));
        assertArrayEquals(bytes, Files.readAllBytes(file));
        fixture.participant.release(ID, HANDLE);
    }

    @Test
    void rejectsWrongScopeAndOffThreadCaptureBeforeAnyWriterIsClaimed(@TempDir Path path) {
        var fixture = new Fixture(path);
        fixture.retained = Optional.of(fixture.codec.encode(ShipCombatRecord.fresh(SHIP, 1), 4));
        assertEquals(Fault.CONFLICT, fixture.capture(1, 1).fault());
        fixture.retained = Optional.of(fixture.codec.encode(ShipCombatRecord.fresh(new ShipKey(40), 1), 2));
        assertEquals(Fault.CONFLICT, fixture.capture(1, 1).fault());
        assertTrue(fixture.jobs.isEmpty());
        fixture.retained = Optional.empty();
        var failed = assertThrows(CompletionException.class,
                () -> CompletableFuture.runAsync(() -> fixture.capture(1, 1)).join());
        assertTrue(failed.getCause() instanceof IllegalStateException);
        assertTrue(fixture.jobs.isEmpty());
        fixture.capture(1, 5);
        fixture.nextJob();
        assertEquals(Fault.CONFLICT, fixture.capture(0, 4).fault());
        assertTrue(fixture.jobs.isEmpty());
        fixture.participant.release(ID, HANDLE);
    }

    private static final class Fixture {
        final ShipCombatStatusSystem system;
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final AtomicLong clock = new AtomicLong();
        final FileCombatStatusStore store;
        final CombatStatusPersister persister;
        final CombatStatusCheckpointCodec codec = new CombatStatusCheckpointCodec();
        final PlanetCombatCheckpoint participant;
        Optional<Checkpoint> retained = Optional.empty();
        Fixture(Path path) {
            var registry = new ComponentRegistry(new ComponentTypeCatalog());
            system = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(registry,
                    new ComponentConditionLedger(registry), ship -> Optional.empty(), (ship, cell) -> Optional.empty(),
                    ship -> OptionalInt.of(128)));
            system.tick(1, List.of(SHIP));
            store = new FileCombatStatusStore(path, new CombatStatusCodec());
            persister = new CombatStatusPersister(store, jobs::add);
            participant = new PlanetCombatCheckpoint(system, persister, clock::get);
        }
        PlanetCombatCheckpoint.Capture capture(int budget, long tick) {
            return participant.capture(ID, HANDLE, retained, budget, new TickStamp(tick));
        }
        void nextJob() { CompletableFuture.runAsync(jobs.remove()).join(); }
    }
}
