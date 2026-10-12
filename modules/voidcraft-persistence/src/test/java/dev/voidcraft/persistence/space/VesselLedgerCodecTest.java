package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.VesselLedgerRecord;
import dev.voidcraft.model.content.VesselLedgerSnapshot;
import dev.voidcraft.model.content.VesselRecordState;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.CRC32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class VesselLedgerCodecTest {

    private final VesselLedgerCodec codec = new VesselLedgerCodec();

    private static VesselLedgerSnapshot two() {
        return new VesselLedgerSnapshot(List.of(
                new VesselLedgerRecord(new CelestialKey("voidcraft", "skiff"), 1, VesselRecordState.STANDING,
                        0x0123456789abcdefL, 4_000L),
                new VesselLedgerRecord(new CelestialKey("pack", "wreck"), 2, VesselRecordState.SPAWNING,
                        -2L, 12L)));
    }

    /** Frames a body at a version the way SpaceCodec does: a CRC-32 of (version, body), then (version, body). */
    private static byte[] framed(int version, byte[] body) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(payload)) {
            out.writeInt(version);
            out.write(body);
        }
        CRC32 crc = new CRC32();
        crc.update(payload.toByteArray());
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(whole)) {
            out.writeLong(crc.getValue());
            out.write(payload.toByteArray());
        }
        return whole.toByteArray();
    }

    private static byte[] body(int count, int state) throws IOException {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeInt(count);
            out.writeUTF("voidcraft");
            out.writeUTF("skiff");
            out.writeInt(1);
            out.writeByte(state);
            out.writeLong(7L);
            out.writeLong(8L);
        }
        return body.toByteArray();
    }

    @Test
    @DisplayName("two records round trip, and cost 16 bytes of frame and count plus 34 to 39 a record")
    void roundTrip() {
        byte[] bytes = codec.encode(two());
        assertEquals(two(), codec.decode(bytes));
        // 8 (checksum) + 4 (schema) + 4 (count), then per record 2 + namespace + 2 + path + 4 + 1 + 8 + 8
        assertEquals(16 + (2 + 9 + 2 + 5 + 21) + (2 + 4 + 2 + 5 + 21), bytes.length);
    }

    @Test
    @DisplayName("an empty ledger is 16 bytes and round trips")
    void empty() {
        byte[] bytes = codec.encode(VesselLedgerSnapshot.empty());
        assertEquals(16, bytes.length);
        assertEquals(VesselLedgerSnapshot.empty(), codec.decode(bytes));
    }

    @Test
    @DisplayName("the bytes of a fixed ledger are pinned, so a reordered field fails")
    void golden() {
        assertEquals("00000000552b2d14" + "00000001" + "00000002"
                + "0009766f696463726166740005736b696666" + "00000001" + "01" + "0123456789abcdef" + "0000000000000fa0"
                + "00047061636b0005777265636b" + "00000002" + "00" + "fffffffffffffffe" + "000000000000000c",
                HexFormat.of().formatHex(codec.encode(two())));
    }

    @Test
    @DisplayName("a flipped bit, a newer schema, a truncation, a huge count, trailing bytes and a state that does not "
            + "exist are each refused")
    void refusals() throws IOException {
        byte[] flipped = codec.encode(two());
        flipped[flipped.length - 1] ^= 1;
        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(flipped));

        assertThrows(UnsupportedSpaceSchemaException.class, () -> codec.decode(framed(2, body(1, 0))));

        byte[] whole = body(1, 0);
        byte[] truncated = java.util.Arrays.copyOf(whole, whole.length - 3);
        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed(1, truncated)));

        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed(1, body(0x7f000000, 0))));

        byte[] withTail = java.util.Arrays.copyOf(whole, whole.length + 1);
        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed(1, withTail)));

        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed(1, body(1, 3))));
        assertEquals(1, codec.decode(framed(1, body(1, 2))).records().size(), "REMOVED is state 2");
    }

    @Test
    @DisplayName("a duplicate key and revision, and a revision out of range, are refused as corrupt")
    void malformed() throws IOException {
        ByteArrayOutputStream twice = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(twice)) {
            out.writeInt(2);
            for (int i = 0; i < 2; i++) {
                out.writeUTF("voidcraft");
                out.writeUTF("skiff");
                out.writeInt(1);
                out.writeByte(0);
                out.writeLong(1L);
                out.writeLong(1L);
            }
        }
        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed(1, twice.toByteArray())));

        ByteArrayOutputStream revision = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(revision)) {
            out.writeInt(1);
            out.writeUTF("voidcraft");
            out.writeUTF("skiff");
            out.writeInt(0);
            out.writeByte(0);
            out.writeLong(1L);
            out.writeLong(1L);
        }
        assertThrows(CorruptSpaceDataException.class, () -> codec.decode(framed(1, revision.toByteArray())));
    }
}
