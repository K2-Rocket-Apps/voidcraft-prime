package dev.voidcraft.persistence.drone;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneBaySnapshot;
import dev.voidcraft.model.drone.DroneBehavior;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DronePolicy;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DroneFleetCodecTest {

    private static final ShipKey SHIP = new ShipKey(41L);

    static RepairMaterial m(String path, int count) {
        return new RepairMaterial(new BlockTypeId("voidcraft", path), count);
    }

    static DroneFleetSnapshot sample() {
        DroneBaySite light = new DroneBaySite(new DroneBayId(1), ComponentGrade.LIGHT, new BlockCell(0, 0, 0),
                new BlockCell(0, 0, 2), Optional.of(new ComponentKey(77L)));
        DroneBaySite capital = new DroneBaySite(new DroneBayId(2), ComponentGrade.CAPITAL, new BlockCell(-4, 1, 0),
                new BlockCell(-4, 1, 3), Optional.empty());
        DroneSnapshot flying = new DroneSnapshot(DroneId.of(SHIP, 1), new DroneBayId(1), ComponentGrade.LIGHT,
                "STRAKE-1", DroneState.HOLDING, 42, 123_456L, new ModelPoint(3.5, 0.5, 9.25),
                List.of(m("hull_plating", 3)), List.of(m("hull_plating", 1)), true);
        return new DroneFleetSnapshot(SHIP, new DroneBehavior(false, DronePolicy.EMERGENCY, 0b000111, 3, 8, 40),
                List.of(m("capital_armor", 5), m("component_parts", 12)), 432,
                List.of(new DroneBaySnapshot(light, Optional.empty(), 0),
                        new DroneBaySnapshot(capital, Optional.of(ComponentGrade.CAPITAL), 1200)),
                List.of(flying), 17L);
    }

    @Test
    @DisplayName("a fleet round-trips exactly: behaviour, locker, bays with orders, drones with hold and escrow")
    void roundTrip() {
        DroneFleetCodec codec = new DroneFleetCodec();
        assertEquals(sample(), codec.decode(codec.encode(sample())));
    }

    @Test
    @DisplayName("schema 2 bytes are pinned and schema 1 loads with its original origin")
    void golden() {
        byte[] bytes = new DroneFleetCodec().encode(sample());
        assertEquals(GOLDEN_V2, HexFormat.of().formatHex(bytes));
        assertEquals(sample(), new DroneFleetCodec().decode(HexFormat.of().parseHex(GOLDEN)));
    }

    @Test
    @DisplayName("a flipped bit, an unknown schema or a truncated file refuses the whole fleet")
    void refusals() {
        DroneFleetCodec codec = new DroneFleetCodec();
        byte[] flipped = codec.encode(sample());
        flipped[flipped.length - 1] ^= 0x01;
        assertThrows(CorruptDroneFleetDataException.class, () -> codec.decode(flipped));
        assertThrows(CorruptDroneFleetDataException.class, () -> codec.decode(new byte[3]));
        byte[] future = reframe(codec.encode(sample()), DroneFleetCodec.VERSION + 1);
        assertThrows(UnsupportedDroneFleetSchemaException.class, () -> codec.decode(future));
    }

    @Test
    @DisplayName("an invalid record inside a valid frame is corrupt data, not a crash")
    void invalidRecord() {
        DroneFleetCodec codec = new DroneFleetCodec();
        String hex = HexFormat.of().formatHex(codec.encode(sample()));
        String policy = HexFormat.of().formatHex("EMERGENCY".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        String bogus = HexFormat.of().formatHex("EMERGENCX".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] body = HexFormat.of().parseHex(hex.replace(policy, bogus));
        assertThrows(CorruptDroneFleetDataException.class, () -> codec.decode(reframe(body, DroneFleetCodec.VERSION)));
    }

    @Test
    @DisplayName("the file store writes atomically, loads what it wrote, reports a bad file and deletes on retire")
    void fileStore(@TempDir Path dir) throws Exception {
        FileDroneFleetStore store = new FileDroneFleetStore(dir, new DroneFleetCodec());
        store.save(sample());
        Files.write(dir.resolve("fleet-99.dat"), new byte[] {1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12});
        List<DroneFleetStore.StoredFleet> loaded = store.loadAll();
        assertEquals(2, loaded.size());
        assertTrue(loaded.stream().anyMatch(f -> f.snapshot().equals(Optional.of(sample()))));
        assertTrue(loaded.stream().anyMatch(f -> f.file().equals("fleet-99.dat") && f.failure().isPresent()));
        store.delete(SHIP);
        assertEquals(1, store.loadAll().size());
        assertTrue(Files.list(dir).noneMatch(p -> p.toString().endsWith(".tmp")));
    }

    @Test
    void aCopiedFleetFileCannotRestoreTheOriginalCarrierTwice(@TempDir Path dir) throws Exception {
        FileDroneFleetStore store = new FileDroneFleetStore(dir, new DroneFleetCodec());
        store.save(sample());
        Files.copy(dir.resolve("fleet-41.dat"), dir.resolve("fleet-42.dat"));
        assertEquals(1, store.loadAll().stream().filter(f -> f.snapshot().isPresent()).count());
        assertTrue(store.loadAll().stream().anyMatch(f -> f.file().equals("fleet-42.dat") && f.failure().isPresent()));
    }

    /** Rewrites the version and recomputes the checksum, so only the schema check can refuse it. */
    static byte[] reframe(byte[] framed, int version) {
        byte[] payload = java.util.Arrays.copyOfRange(framed, Long.BYTES, framed.length);
        ByteBuffer.wrap(payload).putInt(0, version);
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(payload);
        return ByteBuffer.allocate(Long.BYTES + payload.length).putLong(crc.getValue()).put(payload).array();
    }

    private static final String GOLDEN_V2 = String.join("",
            "00000000804586b80000000200000000000000290000000009454d455247454e43590000000700000003000000080000",
            "0028000001b00000000200000009766f696463726166740000000d6361706974616c5f61726d6f720000000500000009",
            "766f696463726166740000000f636f6d706f6e656e745f70617274730000000c00000002000000000000000100000005",
            "4c4947485400000000000000000000000000000000000000000000000201000000000000004d000000064c4547414359",
            "00000000000000000000000002000000074341504954414cfffffffc0000000100000000fffffffc0000000100000003",
            "00000000064c454741435901000000074341504954414c000004b0000000010000000000000291000000000000000100",
            "0000054c4947485400000008535452414b452d3100000007484f4c44494e470000002a000000000001e240400c000000",
            "0000003fe000000000000040228000000000000000000100000009766f696463726166740000000c68756c6c5f706c61",
            "74696e67000000030000000100000009766f696463726166740000000c68756c6c5f706c6174696e6700000001010000",
            "000000000011");

    private static final String GOLDEN = String.join("",
            "00000000d237bd090000000100000000000000290000000009454d455247454e43590000000700000003000000080000",
            "0028000001b00000000200000009766f696463726166740000000d6361706974616c5f61726d6f720000000500000009",
            "766f696463726166740000000f636f6d706f6e656e745f70617274730000000c00000002000000000000000100000005",
            "4c4947485400000000000000000000000000000000000000000000000201000000000000004d00000000000000000000",
            "000002000000074341504954414cfffffffc0000000100000000fffffffc000000010000000300010000000743415049",
            "54414c000004b00000000100000000000002910000000000000001000000054c4947485400000008535452414b452d31",
            "00000007484f4c44494e470000002a000000000001e240400c0000000000003fe0000000000000402280000000000000",
            "00000100000009766f696463726166740000000c68756c6c5f706c6174696e67000000030000000100000009766f6964",
            "63726166740000000c68756c6c5f706c6174696e6700000001010000000000000011");
}
