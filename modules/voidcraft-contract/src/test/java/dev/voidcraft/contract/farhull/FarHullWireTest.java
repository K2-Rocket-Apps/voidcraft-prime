package dev.voidcraft.contract.farhull;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: the far-hull channels round-trip and refuse anything else.
 *
 * <p>Red without the code: nothing compiles without {@link FarHullWire}; a decoder without its bounds would accept the
 * oversized, trailing, wrong-version, non-unit and out-of-grid payloads each case feeds it.
 */
class FarHullWireTest {

    private static FarHullLevel level(int quads) {
        int[] packed = new int[2 * quads];
        for (int i = 0; i < quads; i++) {
            packed[2 * i] = FarHullLevel.packA(i % 6, 4, i % 100, (i / 100) % 100);
            packed[2 * i + 1] = FarHullLevel.packB(1, 1, i % 2);
        }
        return new FarHullLevel(0, new ModelPoint(28_000_123.5, 64, -27_999_000.25), 2f, 120, 120, 120,
                new int[] {0x808080, 0xffcc66 | FarHullLevel.LIT}, packed);
    }

    @Test
    @DisplayName("an update and a gone round-trip, shipyard-scale anchors exactly")
    void motionRoundTrips() {
        var update = new FarHullEntry.Update(42L, 7, 3, new WorldPoint(12_345.25, 80, -9_876.5),
                new ModelPoint(28_000_123.5, 70.25, -27_999_000.75), Rotation.ofAxisAngle(0, 1, 0, 0.5),
                new WorldVector(1, 2, 3), new WorldVector(0, 0.1, 0), 261.5f,
                FarHullEntry.DISCONTINUOUS | FarHullEntry.ARRIVED);
        var gone = new FarHullEntry.Gone(43L, 1, 0, FarHullEntry.Reason.JUMPED);
        byte[] bytes = FarHullWire.encodeMotion(99L, List.of(update, gone));
        assertEquals(1 + 8 + 1 + FarHullWire.UPDATE_BYTES + FarHullWire.GONE_BYTES, bytes.length);
        FarHullWire.Motion motion = FarHullWire.decodeMotion(bytes);
        assertEquals(99L, motion.serverTick());
        FarHullEntry.Update back = (FarHullEntry.Update) motion.entries().get(0);
        assertEquals(update.worldAnchor(), back.worldAnchor());
        assertEquals(update.modelAnchor(), back.modelAnchor(), "doubles: shipyard coordinates near 28 million");
        assertEquals(update.rotation().y(), back.rotation().y(), 1e-6);
        assertTrue(back.arrived() && back.discontinuous());
        assertEquals(gone, motion.entries().get(1));
    }

    @Test
    @DisplayName("a level splits into pieces and reassembles to the same level, in any order")
    void levelRoundTripsThroughPieces() {
        FarHullLevel original = level(5_000);
        byte[] body = FarHullWire.encodeLevel(original);
        List<byte[]> pieces = FarHullWire.encodePieces(42L, 7, 3, 0, body);
        assertEquals((body.length + FarHullWire.PIECE_BYTES - 1) / FarHullWire.PIECE_BYTES, pieces.size());
        FarHullWire.Assembler assembler = new FarHullWire.Assembler(FarHullWire.decodePiece(pieces.get(1)));
        byte[] whole = null;
        for (int i = pieces.size() - 1; i >= 0; i--) {
            if (i != 1) {
                whole = assembler.add(FarHullWire.decodePiece(pieces.get(i)));
            }
        }
        assertArrayEquals(body, whole);
        assertEquals(original, FarHullWire.decodeLevel(0, whole));
    }

    @Test
    @DisplayName("a piece arriving twice, or from another level, is refused")
    void assemblerRefusesStrangers() {
        List<byte[]> pieces = FarHullWire.encodePieces(42L, 7, 3, 0, FarHullWire.encodeLevel(level(5_000)));
        FarHullWire.Assembler assembler = new FarHullWire.Assembler(FarHullWire.decodePiece(pieces.get(0)));
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class,
                () -> assembler.add(FarHullWire.decodePiece(pieces.get(0))));
        List<byte[]> other = FarHullWire.encodePieces(42L, 7, 4, 0, FarHullWire.encodeLevel(level(5_000)));
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class,
                () -> assembler.add(FarHullWire.decodePiece(other.get(1))));
        assertTrue(!new FarHullWire.Assembler(FarHullWire.decodePiece(pieces.get(0))).complete(),
                "one piece of several is not a level");
    }

    @Test
    @DisplayName("wrong version, trailing bytes, oversize and an out-of-grid quad are all refused")
    void strict() {
        byte[] hello = FarHullWire.encodeHello(32_000);
        assertEquals(32_000, FarHullWire.decodeHello(hello));
        byte[] wrong = hello.clone();
        wrong[0] = 2;
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class, () -> FarHullWire.decodeHello(wrong));
        byte[] trailing = Arrays.copyOf(hello, hello.length + 1);
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class, () -> FarHullWire.decodeHello(trailing));
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class,
                () -> FarHullWire.decodeMotion(new byte[FarHullWire.MOTION_BYTES + 1]));
        byte[] body = FarHullWire.encodeLevel(level(1));
        // The one quad's plane byte sits after the header and palette: push it past the grid (size x is 120).
        int quadAt = 24 + 4 + 3 + 1 + 4 * 2 + 4;
        body[quadAt] = 1;
        body[quadAt + 1] = (byte) 200;
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class, () -> FarHullWire.decodeLevel(0, body));
        // A face byte past the six faces is refused, not folded onto face 0 or 7 by the packing's three bits.
        for (int face : new int[] {6, 7, 8, 255}) {
            byte[] faced = FarHullWire.encodeLevel(level(1));
            faced[quadAt] = (byte) face;
            assertThrows(FarHullWire.MalformedFarHullPayloadException.class, () -> FarHullWire.decodeLevel(0, faced),
                    "face " + face);
        }
    }

    @Test
    @DisplayName("a request names at most eight levels, each 0 to 2")
    void requests() {
        var request = new FarHullWire.Request(42L, 7, 3, 2);
        assertEquals(List.of(request), FarHullWire.decodeRequest(FarHullWire.encodeRequest(List.of(request))));
        assertThrows(IllegalArgumentException.class, () -> FarHullWire.encodeRequest(
                java.util.Collections.nCopies(FarHullWire.MAX_REQUESTS + 1, request)));
        byte[] bad = FarHullWire.encodeRequest(List.of(request));
        bad[bad.length - 1] = 3;
        assertThrows(FarHullWire.MalformedFarHullPayloadException.class, () -> FarHullWire.decodeRequest(bad));
    }
}
