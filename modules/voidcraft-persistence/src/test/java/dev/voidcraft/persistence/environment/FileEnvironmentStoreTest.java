package dev.voidcraft.persistence.environment;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.environment.CrewDoseState;
import dev.voidcraft.model.environment.EnvironmentStateCodec;
import dev.voidcraft.model.environment.EnvironmentTuning;
import dev.voidcraft.model.environment.ShipEnvironmentBook;
import dev.voidcraft.model.environment.ShipThermalState;
import dev.voidcraft.model.environment.StellarExposure;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileEnvironmentStoreTest {

    @TempDir
    Path directory;

    @Test
    @DisplayName("a save round-trips, and a refused replace leaves the previous file")
    void roundTripAndRefusal() throws Exception {
        FileEnvironmentStore store = new FileEnvironmentStore(directory);
        ShipKey ship = new ShipKey(4);
        ShipThermalState thermal = ShipThermalState.atCelsius(80.0, 40.0);
        store.save(ship, thermal, new CrewDoseState(50L));
        EnvironmentStateCodec.Snapshot loaded = store.load(ship).orElseThrow();
        assertEquals(ship, loaded.ship());
        assertEquals(thermal, loaded.thermal());
        assertEquals(50L, loaded.dose().accumulatedNanoGray());
        assertTrue(store.load(new ShipKey(5)).isEmpty());

        byte[] previous = Files.readAllBytes(directory.resolve("ship-4.dat"));
        FileEnvironmentStore refused = new FileEnvironmentStore(directory, (source, target) -> {
            throw new AccessDeniedException(source.toString(), target.toString(), "locked");
        });
        assertThrows(java.io.UncheckedIOException.class,
                () -> refused.save(ship, ShipThermalState.atCelsius(90.0, 50.0), CrewDoseState.NONE));
        assertArrayEquals(previous, Files.readAllBytes(directory.resolve("ship-4.dat")));
    }

    @Test
    @DisplayName("an unchanged ship is not written again, so periodic saves stay cheap")
    void unchangedShipsAreNotRewritten() {
        int[] writes = {0};
        FileEnvironmentStore store = new FileEnvironmentStore(directory, (source, target) -> {
            writes[0]++;
            Files.move(source, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        });
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        book.sample(new ShipKey(12), 20, new StellarExposure(6.7, 1_000, java.util.Optional.empty(), 0.0),
                dev.voidcraft.model.environment.EnvironmentProtection.NONE, tuning);
        store.saveAll(book);
        store.saveAll(book);
        assertEquals(1, writes[0]);
        book.sample(new ShipKey(12), 40, new StellarExposure(6.7, 1_000, java.util.Optional.empty(), 0.0),
                dev.voidcraft.model.environment.EnvironmentProtection.NONE, tuning);
        store.saveAll(book);
        assertEquals(2, writes[0]);
        store.delete(new ShipKey(12));
        assertTrue(store.load(new ShipKey(12)).isEmpty());
    }

    @Test
    @DisplayName("a newer-version file is left byte for byte and the load fails")
    void newerVersionStays() throws Exception {
        ShipKey ship = new ShipKey(8);
        byte[] bytes = EnvironmentStateCodec.encode(
                ship, ShipThermalState.atCelsius(21.0, 21.0), CrewDoseState.NONE);
        bytes[0] = 2;
        Files.createDirectories(directory);
        Path file = directory.resolve("ship-8.dat");
        Files.write(file, bytes);
        FileEnvironmentStore store = new FileEnvironmentStore(directory);
        assertThrows(IllegalArgumentException.class, () -> store.load(ship));
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }

    @Test
    @DisplayName("saveAll restores a book, dose included")
    void saveAllRestores() {
        FileEnvironmentStore store = new FileEnvironmentStore(directory);
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipKey ship = new ShipKey(12);
        book.sample(ship, 20, new StellarExposure(6.7, 1_000, java.util.Optional.empty(), 0.0),
                dev.voidcraft.model.environment.EnvironmentProtection.NONE, tuning);
        store.saveAll(book);
        ShipEnvironmentBook restored = new ShipEnvironmentBook();
        EnvironmentStateCodec.Snapshot snapshot = store.load(ship).orElseThrow();
        restored.restore(snapshot.ship(), snapshot.thermal(), snapshot.dose(), 20);
        assertEquals(book.state(ship, tuning), restored.state(ship, tuning));
        assertEquals(book.records().get(0).dose(), restored.records().get(0).dose());
    }

    @Test
    @DisplayName("loadInto restores a good file and leaves a newer-version file byte for byte")
    void loadIntoSkipsABadFile() throws Exception {
        FileEnvironmentStore store = new FileEnvironmentStore(directory);
        EnvironmentTuning tuning = EnvironmentTuning.defaults();
        ShipKey good = new ShipKey(21);
        ShipEnvironmentBook book = new ShipEnvironmentBook();
        book.sample(good, 20, new StellarExposure(1.0, 1_000, java.util.Optional.empty(), 0.0),
                dev.voidcraft.model.environment.EnvironmentProtection.NONE, tuning);
        store.saveAll(book);
        ShipKey bad = new ShipKey(22);
        byte[] bytes = EnvironmentStateCodec.encode(
                bad, ShipThermalState.atCelsius(21.0, 21.0), CrewDoseState.NONE);
        bytes[0] = 2;
        Path file = directory.resolve("ship-22.dat");
        Files.write(file, bytes);
        ShipEnvironmentBook loaded = new ShipEnvironmentBook();
        FileEnvironmentStore.LoadReport report = store.loadInto(loaded, 40);
        assertEquals(1, report.loaded());
        assertEquals(1, report.refused().size());
        assertEquals(book.state(good, tuning), loaded.state(good, tuning));
        assertArrayEquals(bytes, Files.readAllBytes(file));
    }
}
