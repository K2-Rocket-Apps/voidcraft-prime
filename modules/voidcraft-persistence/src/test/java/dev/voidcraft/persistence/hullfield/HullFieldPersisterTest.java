package dev.voidcraft.persistence.hullfield;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.HullFieldSnapshot;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** {@link HullFieldPersister} and {@link HullFieldFileCodec} (ADR-0148 D10): round trip and every refusal. */
class HullFieldPersisterTest {

    @TempDir
    Path directory;

    private final HullFieldFileCodec codec = new HullFieldFileCodec();

    private static HullFieldSnapshot snapshot(long ship) {
        Map<ShieldRegion, Double> charges = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            charges.put(region, 100.0 + region.ordinal());
        }
        return new HullFieldSnapshot(new ShipKey(ship), true, 3, charges, StealthMode.CLOAK,
                StealthPhase.ACTIVE, 0, true, List.of(
                        new HullFieldSnapshot.Field(4, BreachFieldPhase.STABLE, 600, 900, 0,
                                List.of(new BlockCell(1, 2, 3), new BlockCell(1, 3, 3))),
                        new HullFieldSnapshot.Field(5, BreachFieldPhase.COLLAPSED, 0, 900, 75,
                                List.of(new BlockCell(-9, 0, 40)))), 6);
    }

    @Test
    @DisplayName("a ship's state round-trips byte for byte")
    void roundTrip() {
        HullFieldSnapshot original = snapshot(42);
        byte[] bytes = codec.encode(original);
        assertEquals(original, codec.decode(bytes));
        assertArrayEquals(bytes, codec.encode(codec.decode(bytes)));
    }

    @Test
    @DisplayName("a flipped byte, a newer version, trailing bytes and a short file are all refused")
    void refusals() {
        byte[] bytes = codec.encode(snapshot(7));
        byte[] flipped = bytes.clone();
        flipped[20] ^= 0x10;
        assertThrows(UnreadableHullFieldFileException.class, () -> codec.decode(flipped));
        assertThrows(UnreadableHullFieldFileException.class, () -> codec.decode(new byte[] {1, 2, 3}));
        byte[] newer = bytes.clone();
        newer[5] = 9;
        assertThrows(UnreadableHullFieldFileException.class, () -> codec.decode(rechecksum(newer)));
    }

    @Test
    @DisplayName("save, load, and a retired ship's file is deleted")
    void saveLoadRetire() {
        HullFieldPersister persister = new HullFieldPersister(directory, codec);
        persister.save(List.of(snapshot(1), snapshot(2)), List.of());
        List<HullFieldSnapshot> loaded = new ArrayList<>();
        assertEquals(2, persister.loadAll(loaded::add, ship -> { }, (name, why) -> { }));
        assertEquals(snapshot(1), loaded.get(0));
        persister.save(List.of(), List.of(new ShipKey(1)));
        assertFalse(Files.exists(directory.resolve("ship-1.dat")));
        assertTrue(Files.exists(directory.resolve("ship-2.dat")));
    }

    @Test
    @DisplayName("a ship whose state cannot be stored costs no other ship its write, nor a retired ship its deletion")
    void oneUnwritableShipBlocksNothing() {
        HullFieldPersister persister = new HullFieldPersister(directory, codec);
        persister.save(List.of(snapshot(3)), List.of());
        List<HullFieldSnapshot.Field> tooMany = new ArrayList<>();
        for (int id = 1; id <= HullFieldFileCodec.MAX_FIELDS + 1; id++) {
            tooMany.add(new HullFieldSnapshot.Field(id, BreachFieldPhase.COLLAPSED, 0, 900, 10,
                    List.of(new BlockCell(id, 0, 0))));
        }
        HullFieldSnapshot oversized = new HullFieldSnapshot(new ShipKey(1), true, 3, snapshot(1).charges(),
                StealthMode.OFF, StealthPhase.OFF, 0, false, tooMany, HullFieldFileCodec.MAX_FIELDS + 2);
        assertEquals(2, persister.save(List.of(oversized, snapshot(2)), List.of(new ShipKey(3))),
                "ship 2 written and ship 3 deleted, around ship 1");
        assertTrue(Files.exists(directory.resolve("ship-2.dat")));
        assertFalse(Files.exists(directory.resolve("ship-1.dat")));
        assertFalse(Files.exists(directory.resolve("ship-3.dat")));
        List<String> failures = persister.drainFailures();
        assertEquals(1, failures.size(), "ship 1 reported: " + failures);
        assertTrue(failures.get(0).startsWith(new ShipKey(1).toString()));
        assertTrue(persister.drainFailures().isEmpty(), "drained once");
    }

    @Test
    @DisplayName("a corrupt file is set aside, never overwritten, and its ship is reported lost")
    void corruptIsSetAside() throws Exception {
        Files.createDirectories(directory);
        Files.write(directory.resolve("ship-9.dat"), new byte[] {0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});
        HullFieldPersister persister = new HullFieldPersister(directory, codec);
        List<ShipKey> lost = new ArrayList<>();
        List<String> asides = new ArrayList<>();
        assertEquals(0, persister.loadAll(s -> { }, lost::add, (name, why) -> asides.add(name)));
        assertEquals(List.of(new ShipKey(9)), lost);
        assertEquals(List.of("ship-9.dat.unreadable"), asides);
        assertTrue(Files.exists(directory.resolve("ship-9.dat.unreadable")));
        assertFalse(Files.exists(directory.resolve("ship-9.dat")));
    }

    private static byte[] rechecksum(byte[] bytes) {
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(bytes, 0, bytes.length - 8);
        long value = crc.getValue();
        for (int i = 0; i < 8; i++) {
            bytes[bytes.length - 1 - i] = (byte) (value >>> (8 * i));
        }
        return bytes;
    }
}
