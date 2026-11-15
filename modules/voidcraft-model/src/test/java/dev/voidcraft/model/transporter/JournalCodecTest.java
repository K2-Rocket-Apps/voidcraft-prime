package dev.voidcraft.model.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.transporter.TransportJournalCodec.CorruptJournalException;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.zip.CRC32;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The transport journal's record format, {@link TransportJournalCodec} (ADR-0153 D3 and amendment 1). */
class JournalCodecTest {

    private static final TransportOperationId OP = new TransportOperationId(
            UUID.fromString("00000000-0000-0000-0000-00000000000a"), 3);
    private static final UUID ALICE = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final UUID BOB = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa");
    private static final TransportAnchor SHIP_A =
            new TransportAnchor.Ship(new ShipKey(12), new ModelPoint(4.5, 2, 6.5));
    private static final TransportAnchor SHIP_B =
            new TransportAnchor.Ship(new ShipKey(13), new ModelPoint(5.5, 2, 8.5));

    private static List<TransportJournalEntry> sample() {
        TransportAnchor world = new TransportAnchor.World(new DimensionKey("voidcraft", "space"),
                new WorldPoint(40_000.5, 64, -12.25));
        return List.of(
                new TransportJournalEntry.Intent(OP, TransportOperationKind.VOLUNTARY, new ComponentKey(77), List.of(
                        new TransportJournalEntry.PlannedMove(ALICE, SHIP_A, SHIP_B),
                        new TransportJournalEntry.PlannedMove(BOB, world, SHIP_B)), 1_000),
                new TransportJournalEntry.Committed(OP, ALICE, 1_032),
                new TransportJournalEntry.Committed(OP, BOB, 1_032),
                new TransportJournalEntry.Settled(OP, TransportJournalEntry.Outcome.COMPLETED, 1_060));
    }

    private static byte[] segment(List<TransportJournalEntry> entries) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (TransportJournalEntry entry : entries) {
            out.writeBytes(TransportJournalCodec.encode(entry));
        }
        return out.toByteArray();
    }

    @Test
    @DisplayName("every record type round-trips exactly, ship and world anchors included")
    void roundTrip() {
        List<TransportJournalEntry> entries = sample();
        assertEquals(entries, TransportJournalCodec.decode(segment(entries)));
    }

    @Test
    @DisplayName("a torn tail (a write cut short by a crash) is dropped, and every whole record before it kept")
    void tornTailIgnored() {
        byte[] whole = segment(sample());
        int lastLength = TransportJournalCodec.encode(sample().get(3)).length;
        for (int cut = 1; cut < lastLength; cut++) {
            byte[] torn = Arrays.copyOf(whole, whole.length - cut);
            assertEquals(sample().subList(0, 3), TransportJournalCodec.decode(torn), "cut " + cut);
        }
        assertEquals(List.of(), TransportJournalCodec.decode(new byte[0]));
    }

    @Test
    @DisplayName("a tail of zero bytes (a file extended before its data reached the disk) is dropped")
    void zeroTailIgnored() {
        byte[] whole = segment(sample());
        assertEquals(sample(), TransportJournalCodec.decode(Arrays.copyOf(whole, whole.length + 8)));
        assertEquals(sample(), TransportJournalCodec.decode(Arrays.copyOf(whole, whole.length + 3)));
    }

    @Test
    @DisplayName("a corrupted length in the middle of a segment is corruption, never a silent torn tail")
    void corruptedLengthIsDetected() {
        byte[] whole = segment(sample());
        int second = TransportJournalCodec.encode(sample().get(0)).length;
        for (int bit = 0; bit < 32; bit++) {
            byte[] bad = whole.clone();
            bad[second + 3 - bit / 8] ^= (byte) (1 << (bit % 8));
            assertThrows(CorruptJournalException.class, () -> TransportJournalCodec.decode(bad), "bit " + bit);
        }
    }

    @Test
    @DisplayName("a whole record with a flipped body bit makes the segment unreadable")
    void checksumMismatchIsCorrupt() {
        byte[] whole = segment(sample());
        whole[14] ^= 0x04;
        assertThrows(CorruptJournalException.class, () -> TransportJournalCodec.decode(whole));
    }

    @Test
    @DisplayName("an impossible header or an unknown version is corrupt, not a torn tail")
    void badHeaderAndVersion() {
        byte[] badHeader = {0x7f, 0x7f, 0x7f, 0x7f, 0, 0, 0, 0, 1, 2, 3};
        assertThrows(CorruptJournalException.class, () -> TransportJournalCodec.decode(badHeader));
        byte[] record = TransportJournalCodec.encode(sample().get(1));
        record[8] = 9;
        CRC32 crc = new CRC32();
        crc.update(record, 8, record.length - 12);
        ByteBuffer.wrap(record).putInt(record.length - 4, (int) crc.getValue());
        assertThrows(CorruptJournalException.class, () -> TransportJournalCodec.decode(record));
    }

    @Test
    @DisplayName("an intent the decoder would refuse cannot be built or encoded: 0 or 65 passengers, or a repeat")
    void encodeNeverWritesWhatDecodeRefuses() {
        List<TransportJournalEntry.PlannedMove> many = new ArrayList<>();
        for (int i = 0; i < 65; i++) {
            many.add(new TransportJournalEntry.PlannedMove(new UUID(0, i), SHIP_A, SHIP_B));
        }
        assertThrows(IllegalArgumentException.class, () -> new TransportJournalEntry.Intent(OP,
                TransportOperationKind.VOLUNTARY, new ComponentKey(1), many, 0));
        assertThrows(IllegalArgumentException.class, () -> new TransportJournalEntry.Intent(OP,
                TransportOperationKind.VOLUNTARY, new ComponentKey(1), List.of(), 0));
        assertThrows(IllegalArgumentException.class, () -> new TransportJournalEntry.Intent(OP,
                TransportOperationKind.VOLUNTARY, new ComponentKey(1), List.of(
                        new TransportJournalEntry.PlannedMove(ALICE, SHIP_A, SHIP_B),
                        new TransportJournalEntry.PlannedMove(ALICE, SHIP_B, SHIP_A)), 0));
        TransportAnchor longName = new TransportAnchor.World(
                new DimensionKey("n".repeat(600), "p".repeat(600)), WorldPoint.ORIGIN);
        List<TransportJournalEntry.PlannedMove> heavy = new ArrayList<>();
        for (int i = 0; i < 64; i++) {
            heavy.add(new TransportJournalEntry.PlannedMove(new UUID(1, i), longName, longName));
        }
        TransportJournalEntry.Intent tooBig = new TransportJournalEntry.Intent(OP, TransportOperationKind.VOLUNTARY,
                new ComponentKey(1), heavy, 0);
        assertThrows(IllegalArgumentException.class, () -> TransportJournalCodec.encode(tooBig));
    }
}
