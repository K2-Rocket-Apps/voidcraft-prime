package dev.voidcraft.persistence.tractor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorSettingsBook;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorMode;
import dev.voidcraft.model.tractor.TractorShipSettings;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Tractor v2's per-ship settings file: its frame, and the store's load, save, delete and set-aside. */
class TractorSettingsPersisterTest {

    static final ShipKey SHIP = new ShipKey(7L);

    static TractorShipSettings sample() {
        Map<BlockCell, TractorShipSettings.EmitterSwitches> switches = new LinkedHashMap<>();
        switches.put(new BlockCell(4, 0, 1), new TractorShipSettings.EmitterSwitches(true, Optional.empty(), false));
        switches.put(new BlockCell(-2, 3, 0),
                new TractorShipSettings.EmitterSwitches(false, Optional.of(false), true));
        return new TractorShipSettings(TractorAutoLevel.AUTO_CATCH, switches,
                Map.of(new ShipKey(11L), TractorMode.DOCK, new ShipKey(12L), TractorMode.PULL));
    }

    @Test
    void aFileReadsBackAsItWasWritten() {
        TractorSettingsFileCodec codec = new TractorSettingsFileCodec();
        byte[] bytes = codec.encode(SHIP, sample());
        TractorSettingsFileCodec.Stored stored = codec.decode(bytes);
        assertEquals(SHIP, stored.ship());
        assertEquals(sample(), stored.settings());
        assertArrayEquals(bytes, codec.encode(stored.ship(), stored.settings()), "one file for one setting");
    }

    @Test
    void aDamagedOrNewerFileIsRefusedByName() {
        TractorSettingsFileCodec codec = new TractorSettingsFileCodec();
        byte[] bytes = codec.encode(SHIP, sample());
        byte[] flipped = bytes.clone();
        flipped[bytes.length - 1] ^= 1;
        assertEquals("tractor settings fail their checksum",
                assertThrows(UnreadableTractorSettingsException.class, () -> codec.decode(flipped)).getMessage());
        byte[] cut = java.util.Arrays.copyOf(bytes, 6);
        assertThrows(UnreadableTractorSettingsException.class, () -> codec.decode(cut));
        byte[] newer = codec.encodeVersion(SHIP, sample(), TractorSettingsFileCodec.VERSION + 1);
        assertEquals("unsupported tractor settings schema " + (TractorSettingsFileCodec.VERSION + 1),
                assertThrows(UnreadableTractorSettingsException.class, () -> codec.decode(newer)).getMessage());
        byte[] unknown = codec.encodeLevelName(SHIP, sample(), "AUTO_EVERYTHING");
        assertThrows(UnreadableTractorSettingsException.class, () -> codec.decode(unknown));
    }

    @Test
    void aChangedShipIsWrittenADefaultOneDeletedAndARetiredOneRemoved(@TempDir Path directory) throws Exception {
        Book book = new Book();
        TractorSettingsPersister persister = new TractorSettingsPersister(directory, new TractorSettingsFileCodec());
        book.put(SHIP, sample());
        assertEquals(1, persister.saveDirty(book).written());
        Path file = directory.resolve("ship-7.dat");
        assertTrue(Files.exists(file));
        assertTrue(book.dirty.isEmpty(), "acknowledged");

        Book restarted = new Book();
        assertEquals(1, persister.loadAll(restarted, (name, why) -> { }));
        assertEquals(sample(), restarted.installed.get(SHIP));

        book.put(SHIP, TractorShipSettings.defaults());
        persister.saveDirty(book);
        assertFalse(Files.exists(file), "a ship at her defaults has no file");

        book.put(SHIP, sample());
        persister.saveDirty(book);
        book.retired.add(SHIP);
        persister.saveDirty(book);
        assertFalse(Files.exists(file), "a retired ship's file is deleted");
        assertTrue(book.retired.isEmpty());
    }

    @Test
    void anUnreadableFileIsSetAsideAndTheRestStillLoad(@TempDir Path directory) throws Exception {
        TractorSettingsPersister persister = new TractorSettingsPersister(directory, new TractorSettingsFileCodec());
        Book book = new Book();
        book.put(SHIP, sample());
        persister.saveDirty(book);
        Files.write(directory.resolve("ship-8.dat"), new byte[] {1, 2, 3});
        Files.write(directory.resolve("ship-9.dat"), new TractorSettingsFileCodec().encode(new ShipKey(10), sample()));
        List<String> asides = new ArrayList<>();
        Book loaded = new Book();
        assertEquals(1, persister.loadAll(loaded, (name, why) -> asides.add(name)));
        assertEquals(Set.of(SHIP), loaded.installed.keySet());
        assertEquals(List.of("ship-8.dat.unreadable", "ship-9.dat.unreadable"), asides);
        assertTrue(Files.exists(directory.resolve("ship-8.dat.unreadable")));
        assertFalse(Files.exists(directory.resolve("ship-8.dat")), "the next save cannot overwrite it");
    }

    /** An in-memory book: what the system would hand the store. */
    static final class Book implements TractorSettingsBook {
        final Map<ShipKey, TractorShipSettings> settings = new LinkedHashMap<>();
        final Map<ShipKey, TractorShipSettings> installed = new LinkedHashMap<>();
        final Set<ShipKey> dirty = new LinkedHashSet<>();
        final Set<ShipKey> retired = new LinkedHashSet<>();

        void put(ShipKey ship, TractorShipSettings value) {
            settings.put(ship, value);
            dirty.add(ship);
        }

        @Override
        public void installSettings(ShipKey ship, TractorShipSettings value) {
            installed.put(ship, value);
        }

        @Override
        public TractorShipSettings settingsOf(ShipKey ship) {
            return settings.getOrDefault(ship, TractorShipSettings.defaults());
        }

        @Override
        public Set<ShipKey> settingsShips() {
            Set<ShipKey> ships = new LinkedHashSet<>();
            settings.forEach((ship, value) -> {
                if (!value.isDefault()) {
                    ships.add(ship);
                }
            });
            return ships;
        }

        @Override
        public Set<ShipKey> dirtySettings() {
            return Set.copyOf(dirty);
        }

        @Override
        public Set<ShipKey> retiredSettings() {
            return Set.copyOf(retired);
        }

        @Override
        public void acknowledgeSettings(Set<ShipKey> ships) {
            dirty.removeAll(ships);
        }

        @Override
        public void acknowledgeRetiredSettings(Set<ShipKey> ships) {
            retired.removeAll(ships);
        }
    }
}
