package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.ship.ShipKey;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ShieldSaveFailureTest {

    @Test
    void globalDenialHasBoundedTickWorkAndDoesNotStarveTailShips(@TempDir Path directory) {
        ShieldSystem system = system();
        for (int ship = 1; ship <= 130; ship++) {
            system.install(ShieldBankSnapshot.charged(new ShipKey(ship), 20));
        }
        var locked = new java.util.concurrent.atomic.AtomicBoolean(true);
        var files = new FileShieldStore(directory, new ShieldCodec());
        var store = new ShieldStore() {
            @Override
            public Optional<ShieldBankSnapshot> load(ShipKey ship) {
                return Optional.empty();
            }

            @Override
            public void save(ShieldBankSnapshot snapshot) {
                if (locked.get()) {
                    throw new UncheckedIOException(new AccessDeniedException("directory"));
                }
                files.save(snapshot);
            }

            @Override
            public void delete(ShipKey ship) {
                throw new UncheckedIOException(new AccessDeniedException("directory"));
            }

            @Override
            public List<ShieldBankSnapshot> loadAll() {
                return List.of();
            }
        };
        var persister = new ShieldPersister(store);
        List<ShieldPersister.Failure> failures = new ArrayList<>();
        for (int tick = 0; tick < 4; tick++) {
            int before = failures.size();
            persister.saveDirty(system, failures::add);
            assertTrue(failures.size() - before <= 64, "a directory-wide denial has a per-tick attempt budget");
        }
        assertEquals(130, failures.stream().map(ShieldPersister.Failure::ship).distinct().count(),
                "round robin reaches the last bank while earlier banks are still failing");
        assertEquals(130, system.snapshotDirty().size());
        locked.set(false);
        for (int tick = 0; tick < 100; tick++) {
            persister.saveDirty(system, failures::add);
        }
        assertTrue(system.snapshotDirty().isEmpty(), "every formerly denied bank eventually recovers");
        assertEquals(130, files.loadAll().size());
    }

    @Test
    void tickFailureKeepsOldFileAndLatestDirtyStateUntilRecovery(@TempDir Path directory) throws Exception {
        ShieldSystem system = system();
        ShipKey denied = new ShipKey(2);
        ShipKey healthy = new ShipKey(3);
        FileShieldStore files = new FileShieldStore(directory, new ShieldCodec());
        ShieldBankSnapshot old = ShieldBankSnapshot.charged(denied, 20);
        files.save(old);
        byte[] before = Files.readAllBytes(directory.resolve("ship-2.dat"));
        system.install(old);
        system.setColour(denied, 0, ShieldColour.AMBER).orElseThrow();
        system.install(ShieldBankSnapshot.charged(healthy, 30));
        DeniedStore store = new DeniedStore(files, denied);
        ShieldPersister persister = new ShieldPersister(store);
        List<ShieldPersister.Failure> failures = new ArrayList<>();

        assertDoesNotThrow(() -> persister.saveDirty(system, failures::add));
        assertEquals(1, failures.size());
        assertEquals(denied, failures.get(0).ship());
        assertEquals("save", failures.get(0).operation());
        assertEquals(20, failures.get(0).retryAfterCalls());
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("ship-2.dat")));
        assertEquals(List.of(denied), system.snapshotDirty().stream().map(ShieldBankSnapshot::ship).toList());
        assertTrue(files.load(healthy).isPresent());

        system.setColour(denied, 1, ShieldColour.DEFAULT).orElseThrow();
        store.locked = false;
        for (int call = 0; call < 19; call++) {
            persister.saveDirty(system, failures::add);
        }
        assertArrayEquals(before, Files.readAllBytes(directory.resolve("ship-2.dat")));
        persister.saveDirty(system, failures::add);
        assertTrue(system.snapshotDirty().isEmpty());
        assertEquals(1, failures.size());
        ShieldSystem restarted = system();
        assertEquals(2, new ShieldPersister(new FileShieldStore(directory, new ShieldCodec())).loadAll(restarted));
        assertEquals(system.snapshot(denied), restarted.snapshot(denied));
        assertEquals(system.snapshot(healthy), restarted.snapshot(healthy));
        assertEquals(2, restarted.snapshot(denied).orElseThrow().revision());
    }

    @Test
    void persistentFailuresAreReportedAtCappedIntervalsAndFlushBypassesCooldown(@TempDir Path directory) {
        ShieldSystem system = system();
        ShipKey ship = new ShipKey(2);
        system.install(ShieldBankSnapshot.charged(ship, 20));
        FileShieldStore files = new FileShieldStore(directory, new ShieldCodec());
        DeniedStore store = new DeniedStore(files, ship);
        ShieldPersister persister = new ShieldPersister(store);
        List<ShieldPersister.Failure> failures = new ArrayList<>();
        for (int tick = 0; tick < 1900; tick++) {
            assertDoesNotThrow(() -> persister.saveDirty(system, failures::add));
        }
        assertEquals(List.of(20, 40, 80, 160, 320, 600, 600, 600),
                failures.stream().map(ShieldPersister.Failure::retryAfterCalls).toList());
        assertFalse(system.snapshotDirty().isEmpty());
        persister.flush(system, failures::add);
        assertEquals(9, failures.size(), "shutdown attempts immediately and reports a persistent error");
        store.locked = false;
        persister.flush(system, failures::add);
        assertTrue(system.snapshotDirty().isEmpty());
        assertTrue(files.load(ship).isPresent());
    }

    @Test
    void failedRetirementDoesNotBlockOtherDeletesOrLoseRetry(@TempDir Path directory) {
        ShieldSystem system = system();
        ShipKey denied = new ShipKey(2);
        ShipKey healthy = new ShipKey(3);
        system.install(ShieldBankSnapshot.charged(denied, 20));
        system.install(ShieldBankSnapshot.charged(healthy, 30));
        FileShieldStore files = new FileShieldStore(directory, new ShieldCodec());
        new ShieldPersister(files).saveDirty(system);
        system.uninstall(denied);
        system.uninstall(healthy);
        DeniedStore store = new DeniedStore(files, denied);
        ShieldPersister persister = new ShieldPersister(store);
        List<ShieldPersister.Failure> failures = new ArrayList<>();
        assertDoesNotThrow(() -> persister.saveDirty(system, failures::add));
        assertEquals(java.util.Set.of(denied), system.retired());
        assertEquals("delete", failures.get(0).operation());
        assertTrue(files.load(denied).isPresent());
        assertTrue(files.load(healthy).isEmpty());
        store.locked = false;
        persister.flush(system, failures::add);
        assertTrue(system.retired().isEmpty());
        assertTrue(files.loadAll().isEmpty());
    }

    @Test
    void revisionChangedDuringSaveRemainsDirty(@TempDir Path directory) {
        ShieldSystem system = system();
        ShipKey ship = new ShipKey(2);
        system.install(ShieldBankSnapshot.charged(ship, 20));
        var store = new FileShieldStore(directory, new ShieldCodec(), (source, target) -> {
            system.setColour(ship, 0, ShieldColour.AMBER).orElseThrow();
            Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        });
        new ShieldPersister(store).saveDirty(system);
        assertEquals(1, system.snapshotDirty().size());
        assertEquals(0, store.load(ship).orElseThrow().revision());
        assertEquals(1, system.snapshot(ship).orElseThrow().revision());
    }

    @Test
    void failedShipDoesNotBlockSavingOrAcknowledgingOtherShips(@TempDir Path directory) {
        ShieldSystem system = system();
        ShipKey denied = new ShipKey(2);
        ShipKey healthy = new ShipKey(3);
        system.install(ShieldBankSnapshot.charged(denied, 20));
        system.install(ShieldBankSnapshot.charged(healthy, 30));
        FileShieldStore files = new FileShieldStore(directory, new ShieldCodec());
        ShieldPersister persister = new ShieldPersister(new DeniedStore(files, denied));

        assertThrows(UncheckedIOException.class, () -> persister.saveDirty(system));

        assertEquals(List.of(denied), system.snapshotDirty().stream().map(ShieldBankSnapshot::ship).toList());
        assertEquals(30, files.load(healthy).orElseThrow().region(
                dev.voidcraft.model.shield.ShieldRegion.FORWARD).charge());
        assertTrue(files.load(denied).isEmpty());
    }

    static ShieldSystem system() {
        return new ShieldSystem(new ComponentRegistry(ShieldEmitterTypes.catalog()));
    }

    static final class DeniedStore implements ShieldStore {
        private final ShieldStore delegate;
        private final ShipKey denied;
        boolean locked = true;

        DeniedStore(ShieldStore delegate, ShipKey denied) {
            this.delegate = delegate;
            this.denied = denied;
        }

        @Override
        public Optional<ShieldBankSnapshot> load(ShipKey ship) {
            return delegate.load(ship);
        }

        @Override
        public void save(ShieldBankSnapshot snapshot) {
            deny(snapshot.ship());
            delegate.save(snapshot);
        }

        @Override
        public void delete(ShipKey ship) {
            deny(ship);
            delegate.delete(ship);
        }

        @Override
        public List<ShieldBankSnapshot> loadAll() {
            return delegate.loadAll();
        }

        private void deny(ShipKey ship) {
            if (locked && ship.equals(denied)) {
                throw new UncheckedIOException(new AccessDeniedException("ship-" + ship.value() + ".dat"));
            }
        }
    }
}
