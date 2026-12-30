package dev.voidcraft.contract.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.space.BlockCell;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0061: the ship systems wire format round-trips, stays inside its budget, and refuses every malformed shape. */
class ShipSystemsCodecTest {

    /** The byte budget {@code ShipSystemsPacket.MAX_ENCODED_BYTES} declares; the adapter test pins the two together. */
    static final int PACKET_BUDGET = 8 * 1024;

    private final ShipSystemsCodec codec = new ShipSystemsCodec();

    @Test
    @DisplayName("a frigate in shipyard coordinates round-trips exactly")
    void frigateRoundTrips() {
        ShipSystemsProjection projection = ShipSystemsFixtures.frigate();
        assertEquals(projection, codec.decode(codec.encode(projection)));
    }

    @Test
    @DisplayName("an empty hull round-trips as empty lists and no power, not as a missing projection")
    void emptyRoundTrips() {
        assertEquals(ShipSystemsProjection.empty(), codec.decode(codec.encode(ShipSystemsProjection.empty())));
    }

    @Test
    @DisplayName("every list at its ceiling round-trips and encodes inside the packet's budget")
    void capsFitTheBudget() {
        ShipSystemsProjection projection = ShipSystemsFixtures.atCaps();
        byte[] encoded = codec.encode(projection);
        assertEquals(projection, codec.decode(encoded));
        assertTrue(encoded.length < PACKET_BUDGET,
                "the widest projection the record admits must fit the channel's budget; it took " + encoded.length);
    }

    @Test
    @DisplayName("ADR-0180: the environment words round-trip after the defenses")
    void environmentRoundTrips() {
        ShipSystemsProjection projection = ShipSystemsFixtures.defendedFrigate()
                .withEnvironment(new SystemsEnvironment(
                        List.of(1, 3, 112, 61, 1_250, 250, 45, 425, 350, 0, 1, 2, 45, 0, 118,
                                600, 250, 780, 3, 1_400)));
        ShipSystemsProjection decoded = codec.decode(codec.encode(projection));
        assertEquals(projection, decoded);
        assertTrue(decoded.environment().isPresent());
    }

    @Test
    @DisplayName("ADR-0158: a defended hull's polarization, emitters, devices, fields and stealth field round-trip")
    void defenseRoundTrips() {
        ShipSystemsProjection projection = ShipSystemsFixtures.defendedFrigate();
        ShipSystemsProjection decoded = codec.decode(codec.encode(projection));
        assertEquals(projection, decoded);
        assertTrue(decoded.defense().isPresent());
        assertEquals(projection.defense(), decoded.defense());
    }

    @Test
    @DisplayName("ADR-0158: the defense block alone at its caps still leaves the whole packet inside its budget")
    void defenseAtCapsCountedInTheBudget() {
        byte[] without = codec.encode(new ShipSystemsProjection(ShipSystemsFixtures.atCaps().types(),
                ShipSystemsFixtures.atCaps().components(), ShipSystemsProjection.MAXIMUM_COUNT,
                ShipSystemsFixtures.atCaps().shields(), ShipSystemsFixtures.atCaps().power(),
                ShipSystemsFixtures.atCaps().reactors(), ShipSystemsProjection.MAXIMUM_COUNT,
                ShipSystemsFixtures.atCaps().compartments(), ShipSystemsProjection.MAXIMUM_COUNT,
                ShipSystemsFixtures.atCaps().breaches(), ShipSystemsProjection.MAXIMUM_COUNT,
                ShipSystemsFixtures.atCaps().damage(), Integer.MAX_VALUE, ShieldColour.VIOLET,
                ShipSystemsProjection.MAXIMUM_COUNT, Optional.empty()));
        byte[] with = codec.encode(ShipSystemsFixtures.atCaps());
        assertTrue(with.length - without.length > 400, "the defense block at its caps is " + (with.length
                - without.length) + " bytes; the fixture is not at its caps");
        assertTrue(with.length < PACKET_BUDGET, "it took " + with.length);
    }

    @Test
    @DisplayName("ADR-0158: every truncation of a defended hull's payload is refused")
    void defenseTruncationRefused() {
        byte[] encoded = codec.encode(ShipSystemsFixtures.defendedFrigate());
        for (int length = 0; length < encoded.length; length++) {
            byte[] truncated = Arrays.copyOf(encoded, length);
            assertThrows(MalformedShipSystemsException.class, () -> codec.decode(truncated), "truncated to " + length);
        }
    }

    @Test
    @DisplayName("ADR-0158: an undefined defense flag and an unknown fault code are refused")
    void defenseUndefinedRefused() {
        byte[] encoded = codec.encode(ShipSystemsFixtures.defendedFrigate());
        // The trailer ends: the stealth field's fault (1), demand (4), served (4) and the environment flag (1).
        int fault = encoded.length - 1 - 4 - 4 - 1;
        byte[] badFault = encoded.clone();
        badFault[fault] = (byte) (dev.voidcraft.model.hullfield.HullFieldFaultCode.values().length + 1);
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(badFault));
        byte[] badPresence = codec.encode(ShipSystemsFixtures.frigate());
        badPresence[badPresence.length - 2] = 2;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(badPresence));
        byte[] badEnvironment = codec.encode(ShipSystemsFixtures.frigate());
        badEnvironment[badEnvironment.length - 1] = 2;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(badEnvironment));
    }

    @Test
    @DisplayName("a projection spanning more cells than the wire's offsets carry is refused, never wrapped")
    void overSpanRefused() {
        ShipSystemsProjection wide = new ShipSystemsProjection(
                List.of("voidcraft:power/conduit"),
                List.of(row(new BlockCell(0, 0, 0)), row(new BlockCell(ShipSystemsCodec.MAXIMUM_SPAN + 1, 0, 0))),
                0, List.of(), SystemsPowerSummary.unavailable(), List.of(), 0, List.of(), 0, List.of(), 0,
                List.of(), 0);
        assertThrows(IllegalArgumentException.class, () -> codec.encode(wide));
    }

    @Test
    @DisplayName("every truncation of a valid payload is refused")
    void truncationRefused() {
        byte[] encoded = codec.encode(ShipSystemsFixtures.frigate());
        for (int length = 0; length < encoded.length; length++) {
            byte[] truncated = Arrays.copyOf(encoded, length);
            assertThrows(MalformedShipSystemsException.class, () -> codec.decode(truncated), "truncated to " + length);
        }
    }

    @Test
    @DisplayName("trailing bytes are refused")
    void trailingBytesRefused() {
        byte[] encoded = codec.encode(ShipSystemsFixtures.frigate());
        byte[] padded = Arrays.copyOf(encoded, encoded.length + 1);
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(padded));
    }

    @Test
    @DisplayName("an unknown version is refused")
    void unknownVersionRefused() {
        byte[] encoded = codec.encode(ShipSystemsFixtures.frigate());
        encoded[0] = (byte) (ShipSystemsCodec.VERSION + 1);
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a count above its ceiling is refused before anything is allocated")
    void overCountRefused() {
        byte[] encoded = codec.encode(ShipSystemsProjection.empty());
        // version, origin (12), then the type count.
        encoded[13] = (byte) (ShipSystemsProjection.MAXIMUM_TYPES + 1);
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a flag byte with an undefined bit, and an unknown ordinal, are refused")
    void undefinedBitsRefused() {
        ShipSystemsProjection one = new ShipSystemsProjection(
                List.of("voidcraft:power/conduit"), List.of(row(ShipSystemsFixtures.at(0, 0, 0))), 0, List.of(),
                SystemsPowerSummary.unavailable(), List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0);
        byte[] encoded = codec.encode(one);
        // version 1, origin 12, type count 1, type length 1 + 23 ascii, component count 1, omitted 2,
        // type 1, cell 6, health 2 -> state ordinal, then the power flag.
        int state = 1 + 12 + 1 + 1 + "voidcraft:power/conduit".length() + 1 + 2 + 1 + 6 + 2;
        byte[] badState = encoded.clone();
        badState[state] = (byte) ComponentOperatingState.values().length;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(badState));
        byte[] badFlag = encoded.clone();
        badFlag[state + 1] = 2;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(badFlag));
    }

    @Test
    @DisplayName("the field's colour crosses the wire by its fixed id, and an unknown id is refused")
    void shieldColourCrosses() {
        ShipSystemsProjection frigate = ShipSystemsFixtures.frigate();
        assertEquals(ShieldColour.GREEN, codec.decode(codec.encode(frigate)).shieldColour());
        assertEquals(ShieldColour.DEFAULT, codec.decode(codec.encode(ShipSystemsProjection.empty())).shieldColour());
        byte[] encoded = codec.encode(ShipSystemsProjection.empty());
        // version 1, origin 12, type count 1, component count 1, omitted 2, shield count 1, then the colour.
        int colour = 1 + 12 + 1 + 1 + 2 + 1;
        assertEquals(ShieldColour.DEFAULT.wireId(), encoded[colour]);
        encoded[colour] = (byte) ShieldColour.values().length;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("an origin and offset that overflow a cell are refused as malformed, not thrown raw")
    void overflowingCellRefused() {
        ShipSystemsProjection one = new ShipSystemsProjection(
                List.of(), List.of(), 0, List.of(), SystemsPowerSummary.unavailable(), List.of(), 0, List.of(), 0,
                List.of(ShipSystemsFixtures.at(0, 0, 0)), 0, List.of(), 0);
        byte[] encoded = codec.encode(one);
        // The origin's x is the four bytes after the version; push it to the top of the int range so the
        // breach cell's offset carries it past.
        java.nio.ByteBuffer.wrap(encoded, 1, 4).putInt(Integer.MAX_VALUE);
        // The trailer after the breach cell: the damage count (1), the damaged-block total (4) and, from
        // codec version 2 (ADR-0068), the destroyed-block count (2) and, from version 3 (ADR-0158), the
        // hull-defense flag (1) and, from version 5 (ADR-0180), the environment flag (1).
        int breachOffsetX = encoded.length - 1 - 1 - 2 - 4 - 1 - 6;
        encoded[breachOffsetX] = 0;
        encoded[breachOffsetX + 1] = 5;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("a type id that is not printable ASCII is refused")
    void nonAsciiTypeRefused() {
        byte[] encoded = codec.encode(ShipSystemsFixtures.frigate());
        encoded[1 + 12 + 1 + 1] = 0x7F;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(encoded));
    }

    @Test
    @DisplayName("version 4 carries every component's class by its wire code, and refuses one no build writes")
    void componentClassCrosses() {
        for (ComponentGrade grade : ComponentGrade.values()) {
            SystemsComponentRow row = new SystemsComponentRow(0, ShipSystemsFixtures.at(0, 0, 0), 1_000,
                    ComponentOperatingState.OPERATIONAL, Optional.empty(), grade);
            ShipSystemsProjection one = new ShipSystemsProjection(List.of("voidcraft:power/conduit"), List.of(row), 0,
                    List.of(), SystemsPowerSummary.unavailable(), List.of(), 0, List.of(), 0, List.of(), 0, List.of(),
                    0);
            assertEquals(grade, codec.decode(codec.encode(one)).components().get(0).grade(), grade.name());
        }
        ShipSystemsProjection one = new ShipSystemsProjection(List.of("voidcraft:power/conduit"),
                List.of(row(ShipSystemsFixtures.at(0, 0, 0))), 0, List.of(), SystemsPowerSummary.unavailable(),
                List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0);
        byte[] encoded = codec.encode(one);
        // version 1, origin 12, type count 1, type length 1 + 23 ascii, component count 1, omitted 2,
        // type 1, cell 6, health 2, state 1, power flag 1 (no feed) -> the class's wire code.
        int grade = 1 + 12 + 1 + 1 + "voidcraft:power/conduit".length() + 1 + 2 + 1 + 6 + 2 + 1 + 1;
        assertEquals(ComponentGrade.STANDARD.wireCode(), encoded[grade]);
        encoded[grade] = (byte) ComponentGrade.values().length;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(encoded));
    }

    private static SystemsComponentRow row(BlockCell cell) {
        return new SystemsComponentRow(0, cell, 1_000, ComponentOperatingState.OPERATIONAL, Optional.empty());
    }
}
