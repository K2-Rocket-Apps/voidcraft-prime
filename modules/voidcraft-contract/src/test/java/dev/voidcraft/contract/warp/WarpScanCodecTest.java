package dev.voidcraft.contract.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0186: the warp scanner's picture as it crosses the wire, {@code voidcraft:warp_scan}. */
class WarpScanCodecTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");

    private final WarpScanCodec codec = new WarpScanCodec();

    private static WarpFieldReading capital() {
        return new WarpFieldReading(Optional.of(Warp.State.READY), 1000, false, Optional.of(ComponentGrade.CAPITAL), 8,
                Optional.of(LANE), Optional.of(VAEL), "Sol", "Vael", WarpFieldReading.UNKNOWN,
                Optional.of(Warp.Kind.TRANSWARP));
    }

    @Test
    void aPictureRoundTrips() {
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.CAPITAL), List.of(
                        WarpScanProjection.Row.of(3, 271, -4, 12_500, capital()),
                        WarpScanProjection.Row.of(4, 10, 2, 4_000, WarpFieldReading.charging())));
        WarpScanProjection back = codec.decode(codec.encode(picture));
        assertEquals(picture, back);
        assertEquals("Vael", back.rows().get(0).toName());
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), back.rows().get(0).kind());
        assertEquals(Optional.empty(), back.rows().get(1).band());
    }

    /** The master plan's "how fast it can go": a capital reading's set and top factor cross the wire, version 3. */
    @Test
    void herFactorsRoundTrip() {
        WarpFieldReading read = new WarpFieldReading(Optional.of(Warp.State.READY), 1000, false,
                Optional.of(ComponentGrade.CAPITAL), 8, Optional.of(LANE), Optional.of(VAEL), "Sol", "Vael",
                WarpFieldReading.UNKNOWN, Optional.of(Warp.Kind.NORMAL), 5, 7);
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.CAPITAL), List.of(WarpScanProjection.Row.of(3, 271, -4, 12_500, read)));
        byte[] bytes = codec.encode(picture);
        assertEquals(3, WarpScanCodec.VERSION, "the row grew: the version moves");
        assertEquals(3, bytes[0]);
        WarpScanProjection.Row back = codec.decode(bytes).rows().get(0);
        assertEquals(5, back.setFactor());
        assertEquals(7, back.topFactor());
        assertEquals(picture, codec.decode(bytes));
    }

    /** What a light scanner may not read never reaches the wire: no lane name, no charge, no coils. */
    @Test
    void aLightReadingCarriesNothingMore() {
        WarpScanProjection light = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.LIGHT), List.of(WarpScanProjection.Row.of(1, 0, 0, 3_000,
                        WarpFieldReading.charging())));
        byte[] bytes = codec.encode(light);
        assertFalse(new String(bytes, StandardCharsets.ISO_8859_1).contains("Vael"));
        WarpScanProjection.Row row = codec.decode(bytes).rows().get(0);
        assertEquals(WarpFieldReading.UNKNOWN, row.chargePermille());
        assertEquals(0, row.coils());
        assertEquals("", row.toName());
        assertEquals(WarpFieldReading.UNKNOWN, row.etaTicks());
    }

    /** One reading costs no more than one contact does (KnowledgeBudget.CONTACT_BYTES), at its longest. */
    @Test
    void budgetHolds() {
        String longest = "\u0416".repeat(WarpFieldReading.NAME_LIMIT);
        WarpFieldReading worst = new WarpFieldReading(Optional.of(Warp.State.ENGAGING), 1000, true,
                Optional.of(ComponentGrade.STRATEGIC), 255, Optional.of(LANE), Optional.of(VAEL), longest, longest,
                Long.MAX_VALUE / 2, Optional.of(Warp.Kind.RIPTIDE));
        WarpScanProjection one = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.STRATEGIC), List.of(WarpScanProjection.Row.of(Integer.MAX_VALUE, 359, -90,
                        60_000, worst)));
        WarpScanProjection none = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.STRATEGIC), List.of());
        int row = codec.encode(one).length - codec.encode(none).length;
        assertTrue(row <= KnowledgeBudget.CONTACT_BYTES, "a reading costs " + row + " B");
        List<WarpScanProjection.Row> full = new ArrayList<>();
        for (int i = 0; i < WarpScanProjection.MAX_ROWS; i++) {
            full.add(WarpScanProjection.Row.of(i + 1, 359, -90, 60_000, worst));
        }
        assertTrue(codec.encode(new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.STRATEGIC), full)).length <= WarpScanCodec.MAX_BYTES);
    }

    /** ADR-0186 B3: a supercapital picture carries wakes; no smaller class may. */
    @Test
    void wakesRoundTripOnlyFromASupercapitalScanner() {
        WarpScanProjection.WakeRow arrived = new WarpScanProjection.WakeRow(1, 90, 0, 2_000,
                WarpScanProjection.WakeEnd.ARRIVED, "Sol", 600, Warp.Kind.RIPTIDE);
        WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.SUPERCAPITAL), List.of(), List.of(arrived));
        assertEquals(picture, codec.decode(codec.encode(picture)));
        assertThrows(IllegalArgumentException.class, () -> new WarpScanProjection(
                WarpScanProjection.Status.READING, Optional.of(ComponentGrade.CAPITAL), List.of(), List.of(arrived)),
                "a capital scanner reads no wake");
        String longest = "\u0416".repeat(WarpFieldReading.NAME_LIMIT);
        List<WarpScanProjection.WakeRow> full = new ArrayList<>();
        for (int i = 0; i < WarpScanProjection.MAX_WAKES; i++) {
            full.add(new WarpScanProjection.WakeRow(i + 1, 359, -90, 60_000, WarpScanProjection.WakeEnd.DEPARTED,
                    longest, WarpScanProjection.MAX_WAKE_AGE_TICKS, Warp.Kind.NORMAL));
        }
        List<WarpScanProjection.Row> rows = new ArrayList<>();
        WarpFieldReading worst = new WarpFieldReading(Optional.of(Warp.State.ENGAGING), 1000, true,
                Optional.of(ComponentGrade.STRATEGIC), 255, Optional.of(LANE), Optional.of(VAEL), longest, longest,
                Long.MAX_VALUE / 2, Optional.of(Warp.Kind.RIPTIDE));
        for (int i = 0; i < WarpScanProjection.MAX_ROWS; i++) {
            rows.add(WarpScanProjection.Row.of(i + 1, 359, -90, 60_000, worst));
        }
        String longName = "\u0416".repeat(WarpFieldReading.NAME_LIMIT);
        assertTrue(codec.encode(new WarpScanProjection(WarpScanProjection.Status.READING,
                Optional.of(ComponentGrade.STRATEGIC), rows, full, Optional.of(new WarpScanProjection.Intercept(
                        Integer.MAX_VALUE, Warp.Refusal.NO_INTERCEPT_ROUTE, longName, Long.MAX_VALUE, Long.MAX_VALUE,
                        Long.MIN_VALUE, true, WarpScanProjection.Intercept.MAX_STOPS)))).length
                <= WarpScanCodec.MAX_BYTES);
    }

    /** ADR-0186 B5: the answer to an INTERCEPT round-trips, refused or planned, and the budget holds. */
    @Test
    void anInterceptAnswerRoundTrips() {
        for (WarpScanProjection.Intercept answer : List.of(
                new WarpScanProjection.Intercept(2, Warp.Refusal.NONE, "Vael", 1_300, 2_000, 700, true),
                new WarpScanProjection.Intercept(1, Warp.Refusal.LANE_NOT_READ, "", 0, 0, 0, false),
                new WarpScanProjection.Intercept(3, Warp.Refusal.NONE, "Vael", 9_000, 2_000, -7_000, false),
                new WarpScanProjection.Intercept(4, Warp.Refusal.NONE, "Vael", 1_000, 2_000, 1_000, false, 3),
                new WarpScanProjection.Intercept(5, Warp.Refusal.NONE, "Vael", 1_000, 2_000, 1_000, true,
                        WarpScanProjection.Intercept.MAX_STOPS),
                new WarpScanProjection.Intercept(6, Warp.Refusal.NONE, "Vael", 1_000, 2_000, 1_000, true, 0, true))) {
            WarpScanProjection picture = new WarpScanProjection(WarpScanProjection.Status.READING,
                    Optional.of(ComponentGrade.CAPITAL), List.of(), List.of(), Optional.of(answer));
            assertEquals(picture, codec.decode(codec.encode(picture)));
        }
    }

    @Test
    void aBlindOrMissingScannerSendsItsCauseAndNoRows() {
        for (WarpScanProjection.Status status : WarpScanProjection.Status.values()) {
            if (status == WarpScanProjection.Status.READING) {
                continue;
            }
            WarpScanProjection blind = new WarpScanProjection(status,
                    status == WarpScanProjection.Status.NO_SCANNER ? Optional.empty()
                            : Optional.of(ComponentGrade.STANDARD), List.of());
            assertEquals(blind, codec.decode(codec.encode(blind)));
        }
        assertThrows(IllegalArgumentException.class, () -> new WarpScanProjection(
                WarpScanProjection.Status.UNPOWERED, Optional.of(ComponentGrade.STANDARD),
                List.of(WarpScanProjection.Row.of(1, 0, 0, 10, WarpFieldReading.charging()))),
                "a blind scanner reads nothing");
    }

    @Test
    void aMalformedPictureIsRefused() {
        byte[] bytes = codec.encode(new WarpScanProjection(WarpScanProjection.Status.NO_SCANNER, Optional.empty(),
                List.of()));
        bytes[0] = (byte) (WarpScanCodec.VERSION + 1);
        byte[] newer = bytes;
        assertThrows(IllegalArgumentException.class, () -> codec.decode(newer));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[0]));
        assertThrows(IllegalArgumentException.class, () -> codec.decode(new byte[WarpScanCodec.MAX_BYTES + 1]));
    }

    /** ADR-0186 B5: an answer counts its stops from none to its most, and no further. */
    @Test
    void anInterceptCountsItsStopsWithinItsBounds() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael", 1, 1, 0, false, -1));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael", 1, 1, 0, false,
                        WarpScanProjection.Intercept.MAX_STOPS + 1));
        assertEquals(0, new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael", 1, 1, 0, false).stops());
    }

    /**
     * A ship too fast for a bubble to form must be slowed before she can go, which nothing times: her answer says so,
     * and no lead in it is sure, though the route has no stop on the way.
     */
    @Test
    void anInterceptForAShipTooFastToGoClaimsNoLead() {
        WarpScanProjection.Intercept fast = new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael", 1_000,
                2_000, 1_000, true, 0, true);
        assertTrue(fast.slowFirst());
        assertEquals(0, fast.stops());
        org.junit.jupiter.api.Assertions.assertFalse(fast.leadSure());
        assertTrue(new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael", 1_000, 2_000, 1_000, true)
                .leadSure(), "one warp, slow enough: sure");
        org.junit.jupiter.api.Assertions.assertFalse(new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael",
                1_000, 2_000, 1_000, true, 1).leadSure(), "a stop on the way");
        org.junit.jupiter.api.Assertions.assertFalse(new WarpScanProjection.Intercept(1, Warp.Refusal.NONE, "Vael",
                3_000, 2_000, -1_000, true).leadSure(), "arriving after her is no lead");
        org.junit.jupiter.api.Assertions.assertFalse(new WarpScanProjection.Intercept(1, Warp.Refusal.BUSY, "", 0, 0,
                0, false).leadSure(), "a refusal is no lead");
    }
}
