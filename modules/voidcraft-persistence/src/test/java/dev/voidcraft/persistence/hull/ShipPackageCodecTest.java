package dev.voidcraft.persistence.hull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Random;
import java.util.TreeMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;

final class ShipPackageCodecTest {

    private static final UUID RIDER = new UUID(101, 201);

    static ShipHeader header(long owner, long save, Optional<ShipHeader.Transfer> transfer) {
        return header(928, 401, 302, owner, save, transfer);
    }

    static ShipHeader header(long serial, long owner, long save, Optional<ShipHeader.Transfer> transfer) {
        return header(serial, serial + 1, serial + 2, owner, save, transfer);
    }

    private static ShipHeader header(long serial, long number, long key, long owner, long save,
            Optional<ShipHeader.Transfer> transfer) {
        var region = RegionId.local(new DimensionKey("voidcraft", "space"));
        var pose = new HullPose(region, 11, 12, 13, 0, 0, 0, 1, -4.5, 0, 1, 0, 0.3, 0);
        int x = ShipBand.ORIGIN_XZ;
        var box = new CellBox(x - 10, 1270, x - 5, x + 10, 1290, x + 40);
        return new ShipHeader(3465, new ShipId(18, serial), number, new ShipKey(key), "Zephyr", pose, box, 140,
                List.of(RIDER, new UUID(9, 4)), owner, save, 2, 6, "fleet", 17, transfer,
                OptionalLong.of(28), Optional.of("endeavour3"), "today", "test-194", 1000, 4900,
                new ModelPoint(x + 2.5, 1282.25, x + 1.5));
    }

    static ShipPackage revision(long save, int incarnation, int version, long move) throws IOException {
        var h = header(7, save, Optional.empty());
        var changed = new ShipHeader(h.dataVersion(), h.id(), h.number(), h.key(), h.name(), h.pose(), h.extent(),
                h.highestComponent(), h.aboard(), h.owner(), h.save(), incarnation, version, h.vessel(), move,
                h.transfer(), h.originalNumber(), h.design(), h.feel(), h.build(), h.worldTime(), h.massHint(),
                h.centreHint());
        return new ShipPackage(changed, parts());
    }

    @Test
    void retainingAnOutputBufferCannotChangeASealedSnapshot() throws IOException {
        var ship = new ShipPackage(header(2, 99, Optional.empty()), parts());
        byte[] before = write(ship);
        var retained = new ArrayList<byte[]>();
        ShipPackageCodec.write(new ByteArrayOutputStream() {
            @Override
            public void write(byte[] bytes, int from, int length) {
                retained.add(bytes);
                super.write(bytes, from, length);
            }
        }, ship);
        retained.forEach(bytes -> Arrays.fill(bytes, (byte) 0));
        assertArrayEquals(before, write(ship));
    }

    static Map<String, ShipPackage.Part> parts() throws IOException {
        var parts = new TreeMap<String, ShipPackage.Part>();
        for (var entry : ShipPackage.FORMATS.entrySet()) {
            var format = entry.getValue();
            byte[] data = entry.getKey().getBytes(StandardCharsets.UTF_8);
            var part = ShipPackage.SECTIONED.contains(entry.getKey()) ? ShipSections.encode(Map.of(9, data))
                    : new ShipPackage.Part(format.version(), format.required(), data);
            parts.put(entry.getKey(), part);
        }
        var empty = ShipBlocks.capture(List.of(), ignored -> null);
        parts.put("blocks", empty.blocks());
        parts.put("looks", empty.looks());
        parts.put("riders", ShipRiders.encode(List.of()));
        return parts;
    }

    static byte[] write(ShipPackage ship) throws IOException {
        var bytes = new ByteArrayOutputStream();
        ShipPackageCodec.write(bytes, ship);
        return bytes.toByteArray();
    }

    private static ShipPackage read(byte[] file) throws IOException {
        return ShipPackageCodec.read(new ByteArrayInputStream(file));
    }

    @Test
    void theIndexReadsAloneAndEveryRegisteredPartRoundTripsByteForByte() throws IOException {
        var transfer = new ShipHeader.Transfer(ShipHeader.Stage.LEAVING, new UUID(0, 982));
        var header = header(9, 12, Optional.of(transfer));
        var original = new ShipPackage(header, parts());
        byte[] bytes = write(original);
        int payload = original.parts().values().stream().mapToInt(ShipPackage.Part::size).sum();
        var prefix = new ByteArrayInputStream(bytes, 0, bytes.length - payload);
        assertEquals(header, ShipPackageCodec.header(prefix));
        assertEquals(0, prefix.available());
        var after = read(bytes);
        assertEquals(original, after);
        assertEquals(ShipPackage.FORMATS.keySet(), after.parts().keySet());
        for (String name : ShipPackage.FORMATS.keySet()) {
            assertArrayEquals(original.parts().get(name).bytes(), after.parts().get(name).bytes(), name);
        }
        assertArrayEquals(bytes, write(after));
        after.parts().get("ticks").bytes()[0] ^= 1;
        assertArrayEquals(bytes, write(after));
    }

    @Test
    void aChangedLampOnlyInvalidatesItsOwnSection() throws IOException {
        var stone = "minecraft:stone".getBytes(StandardCharsets.UTF_8);
        var lamp = "minecraft:redstone_lamp[lit=true]".getBytes(StandardCharsets.UTF_8);
        var first = ShipSections.encode(Map.of(901, lamp, 7, stone));
        var second = ShipSections.encode(Map.of(7, stone, 901, stone));
        assertArrayEquals(lamp, ShipSections.decode(first).get(901));
        assertEquals(ShipSections.hashes(first).get(7), ShipSections.hashes(second).get(7));
        assertNotEquals(ShipSections.hashes(first).get(901), ShipSections.hashes(second).get(901));
        byte[] damaged = first.bytes();
        damaged[damaged.length - 1] ^= 1;
        assertThrows(IOException.class, () -> ShipSections.verify(damaged));
    }

    @Test
    void optionalFuturePartsSurviveUntilAnEditAndRequiredPartsNameTheirWriter() throws IOException {
        var parts = parts();
        var header = header(2, 99, Optional.empty());
        parts.put("future", new ShipPackage.Part(17, false, new byte[] {0, -1, 2}));
        parts.put("dry_mask", new ShipPackage.Part(42, false, new byte[] {2, 3}));
        var restored = read(write(new ShipPackage(header, parts)));
        var log = new ArrayList<String>();
        assertEquals(restored, restored.recapture(header, parts(), false, log::add));
        assertEquals(List.of(), log);
        var changed = restored.recapture(header, parts(), true, log::add);
        assertFalse(changed.parts().containsKey("future"));
        assertEquals(1, changed.parts().get("dry_mask").version());
        assertEquals(2, log.size());
        for (String name : List.of("future", "blocks")) {
            parts.put(name, new ShipPackage.Part(9, true, new byte[0]));
            var error = assertThrows(IllegalArgumentException.class, () -> new ShipPackage(header, parts));
            assertTrue(error.getMessage().contains(name));
            assertTrue(error.getMessage().contains(header.build()));
            parts.remove(name);
        }
        assertThrows(IllegalArgumentException.class, () -> new ShipPackage(header, parts));
    }

    @Test
    void cutsBitFlipsNewFormatsAndImpossibleLengthsAreRefused() throws IOException {
        byte[] bytes = write(new ShipPackage(header(2, 99, Optional.empty()), parts()));
        for (int length : new int[] {0, 1, 8, 43, 44, bytes.length / 2, bytes.length - 1, bytes.length + 1}) {
            assertThrows(IOException.class, () -> read(Arrays.copyOf(bytes, length)));
        }
        for (int position : new int[] {0, 7, 11, 12, 44, bytes.length / 2, bytes.length - 1}) {
            var changed = bytes.clone();
            changed[position] ^= 1;
            assertThrows(IOException.class, () -> read(changed));
        }
        var newer = bytes.clone();
        ByteBuffer.wrap(newer).putInt(4, 2);
        assertThrows(IOException.class, () -> read(newer));
        ByteBuffer.wrap(bytes).putInt(8, Integer.MAX_VALUE);
        assertThrows(IOException.class, () -> read(bytes));
        var random = new Random(473920);
        for (int i = 0; i < 100; i++) {
            var junk = new byte[random.nextInt(8192)];
            random.nextBytes(junk);
            assertThrows(IOException.class, () -> read(junk));
        }
    }
}
