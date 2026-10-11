package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileShieldStoreAtomicRetryTest {

    @Test
    void retriesDeniedAtomicReplacementUsingSameWrittenTemp(@TempDir Path directory) throws IOException {
        ShieldCodec codec = new ShieldCodec();
        ShipKey ship = new ShipKey(1);
        ShieldBankSnapshot old = ShieldBankSnapshot.charged(ship, 10);
        ShieldBankSnapshot next = ShieldBankSnapshot.charged(ship, 20);
        new FileShieldStore(directory, codec).save(old);
        AtomicInteger attempts = new AtomicInteger();
        FileShieldStore store = new FileShieldStore(directory, codec, (source, target, options) -> {
            assertArrayEquals(new StandardCopyOption[] {
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING}, options);
            assertEquals(next, codec.decode(Files.readAllBytes(source)));
            if (attempts.incrementAndGet() == 1) {
                // A distinguishable timestamp proves the retry does not rewrite the temp file.
                Files.setLastModifiedTime(source, java.nio.file.attribute.FileTime.fromMillis(1000));
                throw new AccessDeniedException(source.toString(), target.toString(), "transient sharing denial");
            }
            assertEquals(1000, Files.getLastModifiedTime(source).toMillis());
            Files.move(source, target, options);
        });
        store.save(next);
        assertEquals(2, attempts.get());
        assertEquals(next, store.load(ship).orElseThrow());
        assertFalse(Files.exists(directory.resolve("ship-1.dat.tmp")));
    }

    @Test
    void persistentDenialRetainsValidBytesAndUnacknowledgedDirtyBank(@TempDir Path directory) throws IOException {
        ShieldCodec codec = new ShieldCodec();
        ShipKey ship = new ShipKey(2);
        ShieldBankSnapshot old = ShieldBankSnapshot.charged(ship, 10);
        ShieldBankSnapshot next = ShieldBankSnapshot.charged(ship, 20);
        new FileShieldStore(directory, codec).save(old);
        byte[] prior = Files.readAllBytes(directory.resolve("ship-2.dat"));
        AtomicInteger attempts = new AtomicInteger();
        AccessDeniedException denied = new AccessDeniedException("owned temp", "valid target", "locked");
        FileShieldStore store = new FileShieldStore(directory, codec, (source, target, options) -> {
            assertArrayEquals(new StandardCopyOption[] {
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING}, options);
            attempts.incrementAndGet();
            throw denied;
        });
        ShieldSystem system = new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
        system.install(next);
        UncheckedIOException failed = assertThrows(UncheckedIOException.class,
                () -> new ShieldPersister(store).saveDirty(system));
        assertSame(denied, failed.getCause());
        assertEquals(2, attempts.get());
        assertArrayEquals(prior, Files.readAllBytes(directory.resolve("ship-2.dat")));
        assertEquals(old, store.load(ship).orElseThrow());
        assertEquals(next, codec.decode(Files.readAllBytes(directory.resolve("ship-2.dat.tmp"))));
        assertEquals(1, system.snapshotDirty().size());
    }

    @Test
    void otherIoFailuresAndUnsupportedAtomicMovesAreNeverRetried(@TempDir Path directory) {
        for (IOException failure : new IOException[] {
            new IOException("disk failure"), new AtomicMoveNotSupportedException("temp", "target", "unsupported")}) {
            AtomicInteger attempts = new AtomicInteger();
            FileShieldStore store = new FileShieldStore(directory, new ShieldCodec(), (source, target, options) -> {
                attempts.incrementAndGet();
                throw failure;
            });
            UncheckedIOException failed = assertThrows(UncheckedIOException.class,
                    () -> store.save(ShieldBankSnapshot.charged(new ShipKey(3), 20)));
            assertSame(failure, failed.getCause());
            assertEquals(1, attempts.get());
        }
    }

    @Test
    void actualAtomicReplacementCompletesOneThousandDecodedSaves(@TempDir Path directory) {
        FileShieldStore store = new FileShieldStore(directory, new ShieldCodec());
        ShipKey ship = new ShipKey(4);
        for (int i = 1; i <= 1000; i++) {
            ShieldBankSnapshot snapshot = ShieldBankSnapshot.charged(ship, i);
            store.save(snapshot);
            assertEquals(snapshot, store.load(ship).orElseThrow());
        }
        System.out.println("SHIELD_ATOMIC_REPLACE_PASS completed=1000 java=" + System.getProperty("java.version"));
    }
}
