package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShieldCheckpointTest {
    private static final ShipKey SHIP = new ShipKey(39);
    private static final Id ID = new Id(new UUID(39, 3), 1);
    private static final ShieldCheckpointCodec CODEC = new ShieldCheckpointCodec();

    @Test
    void workerRetainsEveryRegionStockAndSettingOnlyAfterWriting(@TempDir Path directory) {
        var jobs = new ArrayDeque<Runnable>();
        var store = new TrackingStore(directory);
        var persister = new ShieldPersister(store, jobs::add);
        var captured = bank(SHIP);
        var barrier = persister.fenceForTransfer(ID, SHIP).toCompletableFuture();
        assertFalse(barrier.isDone());
        jobs.remove().run();
        var result = persister.retainTransferCheckpoint(ID, captured, 7, CODEC).toCompletableFuture();
        assertFalse(result.isDone());
        assertTrue(store.load(SHIP).isEmpty());
        CompletableFuture.runAsync(jobs.remove()).join();
        var checkpoint = result.join();
        assertEquals("shields", checkpoint.participant());
        assertEquals("shields/39", checkpoint.provenance());
        assertEquals(7, checkpoint.generation());
        assertEquals(captured, CODEC.decode(checkpoint, SHIP));
        assertEquals(captured, store.load(SHIP).orElseThrow());
        assertFalse(Thread.currentThread() == store.writtenOn);
        assertThrows(IllegalStateException.class,
                () -> persister.retainTransferCheckpoint(ID, captured, 7, CODEC));
        byte[] copy = checkpoint.payload().copy();
        copy[0] ^= 1;
        assertEquals(captured, CODEC.decode(checkpoint, SHIP));
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void ordinaryAndShutdownSavesAndRetirementStayExcludedUntilResolved(@TempDir Path directory) {
        var jobs = new ArrayDeque<Runnable>();
        var store = new FileShieldStore(directory, new ShieldCodec());
        var persister = new ShieldPersister(store, jobs::add);
        var system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        var original = ShieldBankSnapshot.charged(SHIP, 100);
        system.install(original);
        persister.saveDirty(system);
        assertTrue(system.snapshotDirty().isEmpty());
        persister.fenceForTransfer(ID, SHIP);
        system.replaceRegion(SHIP, 0, new ShieldRegionState(
                ShieldRegion.FORWARD, 100, 13, true, false, 25, List.of())).orElseThrow();
        var other = ShieldBankSnapshot.charged(new ShipKey(40), 200);
        system.install(other);
        persister.saveDirty(system);
        persister.flush(system, failure -> { throw failure.cause(); });
        assertEquals(original, store.load(SHIP).orElseThrow());
        assertEquals(other, store.load(other.ship()).orElseThrow());
        assertEquals(1, system.snapshotDirty().size(), "a held save is not acknowledged");
        system.uninstall(SHIP);
        persister.flush(system, failure -> { throw failure.cause(); });
        assertEquals(original, store.load(SHIP).orElseThrow());
        assertTrue(system.retired().contains(SHIP));
        assertThrows(IllegalStateException.class, () -> persister.releaseTransferFence(ID, SHIP));
        jobs.remove().run();
        persister.releaseTransferFence(ID, SHIP);
        persister.flush(system, failure -> { throw failure.cause(); });
        assertTrue(store.load(SHIP).isEmpty());
        assertFalse(system.retired().contains(SHIP));
    }

    @Test
    void recoveryUsesOriginalPayloadAndGeneration(@TempDir Path directory) {
        var store = new FileShieldStore(directory, new ShieldCodec());
        var retained = CODEC.encode(bank(SHIP), 2);
        store.save(ShieldBankSnapshot.charged(SHIP, 100));
        var persister = new ShieldPersister(store);
        persister.fenceForTransfer(ID, SHIP).toCompletableFuture().join();
        assertEquals(retained, persister.restoreTransferCheckpoint(ID, SHIP, retained, CODEC)
                .toCompletableFuture().join());
        assertEquals(bank(SHIP), store.load(SHIP).orElseThrow());
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void failedCapturePreservesCorruptFileAndNeverRetriesOrUnfences(@TempDir Path directory) throws Exception {
        byte[] corrupt = {1, 2, 3};
        Path file = directory.resolve("ship-39.dat");
        Files.write(file, corrupt);
        var persister = new ShieldPersister(new FileShieldStore(directory, new ShieldCodec()));
        var system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        system.install(ShieldBankSnapshot.charged(SHIP, 100));
        persister.fenceForTransfer(ID, SHIP).toCompletableFuture().join();
        assertThrows(CompletionException.class, () -> persister.retainTransferCheckpoint(
                ID, system.snapshot(SHIP).orElseThrow(), 2, CODEC).toCompletableFuture().join());
        assertThrows(IllegalStateException.class, () -> persister.retainTransferCheckpoint(
                ID, system.snapshot(SHIP).orElseThrow(), 2, CODEC));
        persister.saveDirty(system);
        persister.flush(system, failure -> { throw failure.cause(); });
        assertArrayEquals(corrupt, Files.readAllBytes(file));
        assertEquals(1, system.snapshotDirty().size());
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void foreignScopeAndInnerOwnerCannotOverwriteTheSelectedShip(@TempDir Path directory) {
        var original = bank(SHIP);
        var foreign = CODEC.encode(bank(new ShipKey(40)), 2);
        var forged = new Checkpoint("shields", 2, "shields/39", foreign.payload());
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(foreign, SHIP));
        assertThrows(IllegalArgumentException.class, () -> CODEC.decode(forged, SHIP));
        assertThrows(IllegalArgumentException.class,
                () -> CODEC.decode(new Checkpoint("shields", 0, "shields/39", foreign.payload()), SHIP));
        var store = new FileShieldStore(directory, new ShieldCodec());
        store.save(original);
        var persister = new ShieldPersister(store);
        persister.fenceForTransfer(ID, SHIP).toCompletableFuture().join();
        assertThrows(CompletionException.class, () -> persister.restoreTransferCheckpoint(ID, SHIP, forged, CODEC)
                .toCompletableFuture().join());
        assertEquals(original, store.load(SHIP).orElseThrow());
        persister.releaseTransferFence(ID, SHIP);
    }

    @Test
    void boundedReaderRefusesOversizeNewerAndHostileCountsWithoutChangingBytes(@TempDir Path directory)
            throws Exception {
        var store = new FileShieldStore(directory, new ShieldCodec());
        Path file = directory.resolve("ship-39.dat");
        assertTrue(store.loadForTransfer(SHIP).isEmpty());
        byte[] oversized = new byte[ShieldCheckpointCodec.MAX_BYTES + 1];
        byte[] newer = new ShieldCodec().encode(bank(SHIP));
        ByteBuffer.wrap(newer).putInt(8, 6);
        checksum(newer);
        byte[] hostile = new ShieldCodec().encode(bank(SHIP));
        ByteBuffer.wrap(hostile).putInt(150, Integer.MAX_VALUE);
        checksum(hostile);
        byte[] foreign = new ShieldCodec().encode(bank(new ShipKey(40)));
        for (byte[] bytes : List.of(oversized, newer, hostile, foreign)) {
            Files.write(file, bytes);
            assertThrows(RuntimeException.class, () -> store.loadForTransfer(SHIP));
            assertArrayEquals(bytes, Files.readAllBytes(file));
        }
    }

    private static ShieldBankSnapshot bank(ShipKey ship) {
        var regions = new EnumMap<ShieldRegion, ShieldRegionState>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            int n = region.ordinal();
            regions.put(region, new ShieldRegionState(region, 200 + n, 17 + n, n % 2 == 0, true,
                    26 + n, List.of(new ComponentKey(n + 1)), 4 + n, 5 + n, 6 + n, 7 + n,
                    8 + n, 1200 + n, 250 + n, 9 + n, 10 + n));
        }
        var snapshot = new ShieldBankSnapshot(ship, 21, ShieldFieldGeometry.standard(), regions, ShieldColour.VIOLET);
        regions.clear();
        return snapshot;
    }

    private static void checksum(byte[] bytes) {
        var crc = new CRC32();
        crc.update(bytes, 8, bytes.length - 8);
        ByteBuffer.wrap(bytes).putLong(crc.getValue());
    }

    private static final class TrackingStore implements ShieldStore {
        final FileShieldStore delegate;
        volatile Thread writtenOn;
        TrackingStore(Path directory) { delegate = new FileShieldStore(directory, new ShieldCodec()); }
        @Override public Optional<ShieldBankSnapshot> load(ShipKey ship) { return delegate.load(ship); }
        @Override public void save(ShieldBankSnapshot snapshot) {
            writtenOn = Thread.currentThread(); delegate.save(snapshot);
        }
        @Override public void delete(ShipKey ship) { delegate.delete(ship); }
        @Override public List<ShieldBankSnapshot> loadAll() { return delegate.loadAll(); }
    }
}
