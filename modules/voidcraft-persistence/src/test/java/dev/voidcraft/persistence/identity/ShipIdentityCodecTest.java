package dev.voidcraft.persistence.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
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
    @DisplayName("a flipped byte in the middle of the data fails the checksum rather than decoding wrongly")
    void corruptedByteIsRejected() {
        ShipIdentityCodec codec = new ShipIdentityCodec();
        byte[] bytes = codec.encode(sampleSnapshot());
        byte[] corrupted = Arrays.copyOf(bytes, bytes.length);
        corrupted[corrupted.length / 2] ^= 0xFF;
        assertThrows(CorruptShipIdentityDataException.class, () -> codec.decode(corrupted));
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
