package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipIdentityCodecTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey THE_END = new DimensionKey("minecraft", "the_end");

    private static ShipIdentitySnapshot sampleSnapshot() {
        return new ShipIdentitySnapshot(
                List.of(
                        new ShipIdentityRecord(new ShipKey(1), 42L, OVERWORLD),
                        new ShipIdentityRecord(new ShipKey(2), 7L, THE_END)),
                3L,
                17L);
    }

    @Test
    @DisplayName("an empty snapshot round-trips through bytes")
    void roundTripsEmpty() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] bytes = codec.encode(ShipIdentitySnapshot.EMPTY);
        assertEquals(ShipIdentitySnapshot.EMPTY, codec.decode(bytes));
    }

    @Test
    @DisplayName("a snapshot with several ships round-trips through bytes exactly")
    void roundTripsPopulated() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        ShipIdentitySnapshot original = sampleSnapshot();
        byte[] bytes = codec.encode(original);
        assertEquals(original, codec.decode(bytes));
    }

    @Test
    @DisplayName("the encoded size of one ship's identity is small and stable, backing ADR-0008's size claim")
    void encodedSizeOfOneShipIsMeasuredAndStable() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        ShipIdentitySnapshot oneShip = new ShipIdentitySnapshot(
                List.of(new ShipIdentityRecord(new ShipKey(1), 42L, OVERWORLD)), 2L, 0L);

        int size = codec.encode(oneShip).length;

        // 8 (checksum) + 4 (version) + 8 (admissionCursor) + 8 (nextKeyValue) + 4 (shipCount) = 32
        // fixed bytes, plus 8 (key) + 8 (engineId) + 11 ("minecraft") + 11 ("overworld") = 38 for the
        // one record. A change to this number is a change to the wire format and should be a
        // deliberate, reviewed edit — including to ADR-0008, which cites this exact figure.
        assertEquals(70, size);
    }

    @Test
    @DisplayName("fifty ships cost about 38 bytes each in steady state, the fixed header amortising away")
    void encodedSizeOfFiftyShipsAmortisesTheHeader() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        List<ShipIdentityRecord> fiftyShips = new ArrayList<>(50);
        for (long i = 1; i <= 50; i++) {
            fiftyShips.add(new ShipIdentityRecord(new ShipKey(i), i * 1000L, OVERWORLD));
        }
        ShipIdentitySnapshot fleet = new ShipIdentitySnapshot(fiftyShips, 51L, 0L);

        int size = codec.encode(fleet).length;

        assertEquals(1_932, size);
    }

    @Test
    @DisplayName("a flipped byte in the middle of the data fails the checksum rather than decoding wrongly")
    void corruptedByteIsRejected() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] bytes = codec.encode(sampleSnapshot());
        byte[] corrupted = Arrays.copyOf(bytes, bytes.length);
        corrupted[corrupted.length / 2] ^= 0xFF;
        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(corrupted));
    }

    @Test
    @DisplayName("a flipped byte inside the version field itself is caught by the checksum, not misread as a"
            + " different version")
    void corruptedVersionFieldIsRejectedByChecksum() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] bytes = codec.encode(sampleSnapshot());
        byte[] corrupted = Arrays.copyOf(bytes, bytes.length);
        // Bytes 0-7 are the checksum; byte 8 is the first byte of the 4-byte version field.
        corrupted[8] ^= 0xFF;
        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(corrupted));
    }

    @Test
    @DisplayName("a ship count that cannot possibly fit in the remaining bytes is rejected before allocating")
    void implausibleShipCountIsRejected() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(0L); // admissionCursor
            out.writeLong(1L); // nextKeyValue
            out.writeInt(Integer.MAX_VALUE); // no remaining bytes could hold this many records
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] data = ShipIdentityCodec.frame(ShipIdentityCodec.CURRENT_VERSION, body.toByteArray());

        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(data));
    }

    @Test
    @DisplayName("a negative ship count is rejected")
    void negativeShipCountIsRejected() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(body)) {
            out.writeLong(0L); // admissionCursor
            out.writeLong(1L); // nextKeyValue
            out.writeInt(-1); // negative ship count
        } catch (IOException e) {
            throw new AssertionError("writing to a ByteArrayOutputStream cannot fail", e);
        }
        byte[] data = ShipIdentityCodec.frame(ShipIdentityCodec.CURRENT_VERSION, body.toByteArray());

        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(data));
    }

    @Test
    @DisplayName("truncated data is rejected rather than parsed as a smaller, wrong snapshot")
    void truncatedDataIsRejected() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] bytes = codec.encode(sampleSnapshot());
        byte[] truncated = Arrays.copyOf(bytes, bytes.length - 5);
        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(truncated));
    }

    @Test
    @DisplayName("data too short to hold a header is rejected, not read as an empty snapshot")
    void emptyByteArrayIsRejected() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(new byte[0]));
    }

    @Test
    @DisplayName("a schema version newer than this build reads is refused, not guessed at")
    void newerVersionIsRefused() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] futureVersionData = ShipIdentityCodec.frame(ShipIdentityCodec.CURRENT_VERSION + 1, new byte[] {1, 2, 3});
        UnsupportedSchemaVersionException thrown =
                assertThrows(UnsupportedSchemaVersionException.class, () -> codec.decode(futureVersionData));
        assertEquals(ShipIdentityCodec.CURRENT_VERSION + 1, thrown.foundVersion());
        assertEquals(ShipIdentityCodec.CURRENT_VERSION, thrown.highestSupportedVersion());
    }

    @Test
    @DisplayName("an older version with no registered migration path is refused")
    void olderVersionWithNoMigrationIsRefused() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] oldVersionData = ShipIdentityCodec.frame(0, new byte[] {1, 2, 3});
        assertThrows(UnsupportedSchemaVersionException.class, () -> codec.decode(oldVersionData));
    }

    @Test
    @DisplayName("a registered migration is actually walked to upgrade an older version on decode")
    void migrationChainIsWalked() {
        ShipIdentitySnapshot expected = sampleSnapshot();
        byte[] currentBody = ShipIdentityCodec.encodeBodyForTest(expected);
        ShipIdentitySchemaMigration upgradeFromZero = new ShipIdentitySchemaMigration() {
            @Override
            public int fromVersion() {
                return 0;
            }

            @Override
            public byte[] migrate(byte[] body) {
                // A version-0 body in this synthetic fixture carries nothing usable; the migration's
                // job here is only to prove the chain is walked, not to model a real historical format.
                return currentBody;
            }
        };
        ShipIdentityCodec codec = new ShipIdentityCodec(List.of(upgradeFromZero));
        byte[] legacyData = ShipIdentityCodec.frame(0, new byte[] {9, 9, 9});
        assertEquals(expected, codec.decode(legacyData));
    }
}
