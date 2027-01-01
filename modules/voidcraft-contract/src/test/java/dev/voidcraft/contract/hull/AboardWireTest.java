package dev.voidcraft.contract.hull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.hull.SupportRecord;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Optional;
import java.util.Random;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

class AboardWireTest {
    private static final ShipId SHIP = new ShipId(0x123456789abL, -1);
    private static final AboardWire.Move MOVE =
            new AboardWire.Move(14, 92, 7, 2, 196, ShipBand.PIVOT, 542, -33, true);

    private static AboardWire.State state(ShipId id) {
        var deck = new SupportRecord.Deck(id, 2, ShipBand.PIVOT, new ModelVector(0.3, 0, -2),
                ShipBand.PIVOT.plus(new ModelVector(1, 0, 0)));
        return new AboardWire.State(14, 92, new SupportRecord(deck, 542, -33, SupportRecord.Down.DECK,
                SupportRecord.Hold.GRAVITY, 197, 2), "moved 2 m");
    }

    @Test
    void moveKeepsItsDeckFrameAndTheDrawnStep() {
        byte[] raw = AboardWire.encode(MOVE);
        assertEquals(MOVE, AboardWire.move(raw));
        rejectsMalformedFrames(raw, AboardWire::move);
        raw[raw.length - 1] = 2;
        assertThrows(IllegalArgumentException.class, () -> AboardWire.move(raw));
        ByteBuffer.wrap(raw).put(raw.length - 1, (byte) 1).putFloat(raw.length - 9, Float.NaN);
        assertThrows(IllegalArgumentException.class, () -> AboardWire.move(raw));
    }

    @Test
    void onlyAConnectionNumberCrossesTheWireAndOnlyOnItsVisit() {
        var update = state(SHIP);
        byte[] raw = AboardWire.encode(update, id -> id.equals(SHIP) ? 7 : 0);
        assertArrayEquals(raw, AboardWire.encode(state(new ShipId(1, 2)), id -> 7));
        assertEquals(update, AboardWire.state(raw, (visit, number) ->
                visit == 14 && number == 7 ? Optional.of(SHIP) : Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> AboardWire.state(raw, (visit, n) -> Optional.empty()));
        assertThrows(IllegalArgumentException.class, () -> AboardWire.encode(update, id -> 0));
        rejectsMalformedFrames(raw, bytes -> AboardWire.state(bytes, (visit, n) -> Optional.of(SHIP)));
        raw[raw.length - 1] = (byte) 0xff;
        assertThrows(IllegalArgumentException.class, () -> AboardWire.state(raw, (visit, n) -> Optional.of(SHIP)));
    }

    @Test
    void aReleaseNeedsNoLiveShip() {
        var world = new SupportRecord.World(new WorldPoint(-7, 84, 1), WorldVector.ZERO, WorldPoint.ORIGIN);
        var update = new AboardWire.State(15, 93, new SupportRecord(world, 31, 4, SupportRecord.Down.WORLD,
                SupportRecord.Hold.COASTING, 198, 0), "débarqué");
        var raw = AboardWire.encode(update, id -> { throw new AssertionError(); });
        assertEquals(update, AboardWire.state(raw, (visit, number) -> { throw new AssertionError(); }));
        assertThrows(IllegalArgumentException.class, () ->
                AboardWire.encode(new AboardWire.State(0, 0, update.support(), "x".repeat(257)), id -> 1));
    }

    @Test
    void rejectsInvalidMovesBeforeTheyReachTheSimulation() {
        assertThrows(IllegalArgumentException.class, () ->
                new AboardWire.Move(1, -1, 7, 2, 1, ShipBand.PIVOT, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () ->
                new AboardWire.Move(1, 0, 0, 2, 1, ShipBand.PIVOT, 0, 0, false));
        assertThrows(IllegalArgumentException.class, () ->
                new AboardWire.Move(1, 0, 7, 2, 1, ShipBand.PIVOT, 0, 91, false));
    }

    @Test
    void boundedDecodersRejectLargeFramesAndHandleArbitraryInput() {
        var random = new Random(1048);
        var huge = new byte[1 << 20];
        huge[0] = 1;
        assertThrows(IllegalArgumentException.class, () -> AboardWire.move(huge));
        assertThrows(IllegalArgumentException.class, () -> AboardWire.state(huge, (v, n) -> Optional.of(SHIP)));
        for (int i = 0; i < 2000; i++) {
            byte[] bytes = new byte[i % 2 == 0 ? AboardWire.MOVE_BYTES : 1 + random.nextInt(400)];
            random.nextBytes(bytes);
            bytes[0] = 1;
            try {
                assertArrayEquals(bytes, AboardWire.encode(AboardWire.move(bytes)));
            } catch (IllegalArgumentException rejected) {
                // Only a clean rejection is expected for a malformed movement.
            }
            try {
                var decoded = AboardWire.state(bytes, (visit, n) -> Optional.of(SHIP));
                assertEquals(decoded, AboardWire.state(AboardWire.encode(decoded, id -> 1),
                        (visit, n) -> Optional.of(SHIP)));
            } catch (IllegalArgumentException rejected) {
                // No allocation, indexing or underflow exception may escape either decoder.
            }
        }
    }

    @Test
    void reasonIsLimitedByEncodedBytes() {
        var full = new AboardWire.State(1, 0, state(SHIP).support(), "é".repeat(128));
        var bytes = AboardWire.encode(full, id -> 1);
        assertEquals(AboardWire.MAX_STATE_BYTES, bytes.length);
        assertEquals(full, AboardWire.state(bytes, (visit, n) -> Optional.of(SHIP)));
        var longer = new AboardWire.State(1, 0, full.support(), full.reason() + "x");
        assertThrows(IllegalArgumentException.class, () -> AboardWire.encode(longer, id -> 1));
    }

    static void rejectsMalformedFrames(byte[] good, Consumer<byte[]> decode) {
        for (int n = 0; n < good.length; n++) {
            byte[] shortFrame = Arrays.copyOf(good, n);
            assertThrows(IllegalArgumentException.class, () -> decode.accept(shortFrame));
        }
        byte[] longFrame = Arrays.copyOf(good, good.length + 1);
        assertThrows(IllegalArgumentException.class, () -> decode.accept(longFrame));
        byte[] wrongVersion = good.clone();
        wrongVersion[0]++;
        assertThrows(IllegalArgumentException.class, () -> decode.accept(wrongVersion));
    }
}
