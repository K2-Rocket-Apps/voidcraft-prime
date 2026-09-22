package dev.voidcraft.contract.tactical;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #162: the tactical readiness wire format round-trips and refuses every malformed shape. */
class TacticalReadinessCodecTest {

    private final TacticalReadinessCodec codec = new TacticalReadinessCodec();

    @Test
    @DisplayName("a full complement round-trips exactly")
    void fullComplementRoundTrips() {
        TacticalReadinessProjection report = TacticalReadinessFixtures.fullComplement();
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("an unarmed hull round-trips as empty lists, not as a missing report")
    void unarmedRoundTrips() {
        TacticalReadinessProjection report = TacticalReadinessProjection.unarmed();
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("a mixed hull keeps each row's blocking reason and magazine through the wire")
    void mixedRoundTrips() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1), TacticalReadinessFixtures.chargingSpinal(3)), 0,
                List.of(TacticalReadinessFixtures.torpedoTube(1), TacticalReadinessFixtures.unwiredRack(2)), 0,
                List.of(TacticalReadinessFixtures.pointDefense(
                        1, dev.voidcraft.model.pointdefense.PointDefenseMode.AUTO, true)), 0);
        assertEquals(report, codec.decode(codec.encode(report)));
    }

    @Test
    @DisplayName("every truncation of a valid payload is refused")
    void truncationRefused() {
        byte[] encoded = codec.encode(TacticalReadinessFixtures.fullComplement());
        for (int length = 0; length < encoded.length; length++) {
            byte[] truncated = Arrays.copyOf(encoded, length);
            assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(truncated),
                    "truncated to " + length);
        }
    }

    @Test
    @DisplayName("trailing bytes are refused")
    void trailingBytesRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        byte[] padded = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(padded));
    }

    @Test
    @DisplayName("an unknown version is refused")
    void unknownVersionRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        ByteBuffer.wrap(encoded).putInt(0, TacticalReadinessCodec.VERSION + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a row count past the ceiling is refused before anything is allocated")
    void oversizedCountRefused() {
        byte[] encoded = codec.encode(TacticalReadinessProjection.unarmed());
        encoded[4] = (byte) (TacticalReadinessProjection.MAXIMUM_WEAPONS + 1);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("an out-of-range enum ordinal is refused")
    void badOrdinalRefused() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1)), 0, List.of(), 0, List.of(), 0);
        byte[] encoded = codec.encode(report);
        // version(4) count(1) omitted(2) slot(2) -> kind at offset 9
        encoded[9] = (byte) 0x7F;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a value the wire can carry but the record cannot hold is refused by the record")
    void recordInvariantRefused() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(TacticalReadinessFixtures.readyBeam(1)), 0, List.of(), 0, List.of(), 0);
        byte[] encoded = codec.encode(report);
        // blocking(1) at 10, capacitor(2) at 11: 5000 permille is not a capacitor reading
        ByteBuffer.wrap(encoded).putShort(11, (short) 5000);
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a flag byte that is neither zero nor one is refused")
    void badFlagRefused() {
        TacticalReadinessProjection report = new TacticalReadinessProjection(
                List.of(), 0, List.of(), 0,
                List.of(TacticalReadinessFixtures.pointDefense(
                        1, dev.voidcraft.model.pointdefense.PointDefenseMode.OFF, false)), 0);
        byte[] encoded = codec.encode(report);
        // version(4) weapons(1+2) launchers(1+2) pd count(1)+omitted(2) slot(2) mode(1) -> operational at 16
        encoded[16] = 2;
        assertThrows(MalformedTacticalReadinessException.class, () -> codec.decode(encoded));
    }
}
