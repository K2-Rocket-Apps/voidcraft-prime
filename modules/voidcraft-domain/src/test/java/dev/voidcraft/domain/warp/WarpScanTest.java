package dev.voidcraft.domain.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * ADR-0186 (the master plan's B9): what a warp scanner of each class reads of a ship whose field is forming. Each
 * class reads what the one below does and one thing more; her orders, and where she goes beyond the lane, never.
 */
class WarpScanTest {

    private static final CelestialKey LANE = new CelestialKey("voidcraft", "lane/sol-vael");
    private static final CelestialKey SOL = new CelestialKey("voidcraft", "system/sol");
    private static final CelestialKey VAEL = new CelestialKey("voidcraft", "system/vael");
    private static final WarpLeg LEG = new WarpLeg(LANE, SOL, VAEL, 77L, 4.0e16, 0, "Sol", "Vael");

    private static WarpScan.Field field(Warp.State state, Warp.Kind kind) {
        return new WarpScan.Field(state, 400, kind, ComponentGrade.CAPITAL, 8, LEG, 6_000L);
    }

    @Test
    void lightReadsChargingOnly() {
        WarpFieldReading reading = WarpScan.read(Optional.of(ComponentGrade.LIGHT), 3_000,
                field(Warp.State.CHARGING, Warp.Kind.TRANSWARP)).orElseThrow();
        assertEquals(Optional.empty(), reading.band(), "a light scanner hears that a field forms, not how far along");
        assertEquals(WarpFieldReading.UNKNOWN, reading.chargePermille());
        assertFalse(reading.spinningUp());
        assertEquals(Optional.empty(), reading.coilClass());
        assertEquals(0, reading.coils());
        assertEquals(Optional.empty(), reading.lane());
        assertEquals(Optional.empty(), reading.to());
        assertEquals("", reading.toName());
        assertEquals(WarpFieldReading.UNKNOWN, reading.etaTicks());
        assertEquals(Optional.empty(), reading.kind());
    }

    @Test
    void standardAddsCharge() {
        WarpFieldReading charging = WarpScan.read(Optional.of(ComponentGrade.STANDARD), 9_000,
                field(Warp.State.CHARGING, Warp.Kind.NORMAL)).orElseThrow();
        assertEquals(Optional.of(Warp.State.CHARGING), charging.band());
        assertEquals(400, charging.chargePermille());
        assertFalse(charging.spinningUp());
        assertEquals(Optional.empty(), charging.lane(), "a standard scanner does not read her lane");
        assertEquals(Optional.empty(), charging.kind());
        WarpFieldReading spinning = WarpScan.read(Optional.of(ComponentGrade.STANDARD), 9_000,
                field(Warp.State.ENGAGING, Warp.Kind.NORMAL)).orElseThrow();
        assertTrue(spinning.spinningUp());
        assertEquals(1000, spinning.chargePermille(), "a field she spins up on is full");
    }

    @Test
    void capitalAddsLaneAndCoils() {
        WarpFieldReading reading = WarpScan.read(Optional.of(ComponentGrade.CAPITAL), 14_000,
                field(Warp.State.READY, Warp.Kind.TRANSWARP)).orElseThrow();
        assertEquals(Optional.of(ComponentGrade.CAPITAL), reading.coilClass());
        assertEquals(8, reading.coils());
        assertEquals(Optional.of(LANE), reading.lane());
        assertEquals(Optional.of(VAEL), reading.to());
        assertEquals("Sol", reading.fromName());
        assertEquals("Vael", reading.toName());
        assertEquals(Optional.of(Warp.Kind.TRANSWARP), reading.kind());
        assertEquals(WarpFieldReading.UNKNOWN, reading.etaTicks(), "only a strategic scanner reads her ETA");
        assertEquals(reading, WarpScan.read(Optional.of(ComponentGrade.SUPERCAPITAL), 14_000,
                field(Warp.State.READY, Warp.Kind.TRANSWARP)).orElseThrow(),
                "a supercapital scanner reads a forming field as a capital one does; it adds wakes");
    }

    /**
     * The master plan's section 7, item 1: "how fast it can go". From capital up a scanner reads the factor she has set
     * and the top her coils and core reach; a standard or light one does not get those numbers.
     */
    @Test
    void capitalReadsHerSetAndTopFactor() {
        WarpScan.Field fast = new WarpScan.Field(Warp.State.READY, 400, Warp.Kind.NORMAL, ComponentGrade.CAPITAL, 8,
                LEG, 6_000L, 5, 7);
        WarpFieldReading capital = WarpScan.read(Optional.of(ComponentGrade.CAPITAL), 9_000, fast).orElseThrow();
        assertEquals(5, capital.setFactor(), "her set factor, from a capital scanner up");
        assertEquals(7, capital.topFactor(), "her top factor, with the coils' class");
        WarpFieldReading standard = WarpScan.read(Optional.of(ComponentGrade.STANDARD), 9_000, fast).orElseThrow();
        assertEquals(0, standard.setFactor(), "a standard scanner reads no factor");
        assertEquals(0, standard.topFactor());
        WarpFieldReading light = WarpScan.read(Optional.of(ComponentGrade.LIGHT), 3_000, fast).orElseThrow();
        assertEquals(0, light.setFactor());
        assertEquals(0, light.topFactor());
    }

    @Test
    void aFactorIsReadOnlyWithHerCoils() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new WarpFieldReading(
                Optional.of(Warp.State.READY), 400, false, Optional.empty(), 0, Optional.empty(), Optional.empty(), "",
                "", WarpFieldReading.UNKNOWN, Optional.empty(), 5, 7), "a factor without the coils' class");
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new WarpFieldReading(
                Optional.of(Warp.State.READY), 400, false, Optional.of(ComponentGrade.CAPITAL), 8, Optional.of(LANE),
                Optional.of(VAEL), "Sol", "Vael", WarpFieldReading.UNKNOWN, Optional.of(Warp.Kind.NORMAL), 8, 7),
                "a set factor above her top");
    }

    @Test
    void strategicAddsExactEta() {
        WarpFieldReading reading = WarpScan.read(Optional.of(ComponentGrade.STRATEGIC), 59_000,
                field(Warp.State.CHARGING, Warp.Kind.NORMAL)).orElseThrow();
        assertEquals(6_000L, reading.etaTicks());
    }

    @Test
    void noScannerNoField() {
        assertEquals(Optional.empty(), WarpScan.read(Optional.empty(), 10,
                field(Warp.State.CHARGING, Warp.Kind.NORMAL)));
    }

    /** Riptide is read from half as far: a capital scanner (15 km) reads her at 7 km and not at 8 km. */
    @Test
    void riptideIsReadFromHalfAsFar() {
        assertTrue(WarpScan.read(Optional.of(ComponentGrade.CAPITAL), 7_000,
                field(Warp.State.CHARGING, Warp.Kind.RIPTIDE)).isPresent());
        assertFalse(WarpScan.read(Optional.of(ComponentGrade.CAPITAL), 8_000,
                field(Warp.State.CHARGING, Warp.Kind.RIPTIDE)).isPresent());
        assertTrue(WarpScan.read(Optional.of(ComponentGrade.CAPITAL), 8_000,
                field(Warp.State.CHARGING, Warp.Kind.TRANSWARP)).isPresent());
    }

    @Test
    void nothingIsReadPastTheRange() {
        assertFalse(WarpScan.read(Optional.of(ComponentGrade.LIGHT), 5_001,
                field(Warp.State.CHARGING, Warp.Kind.NORMAL)).isPresent());
        assertTrue(WarpScan.read(Optional.of(ComponentGrade.LIGHT), 5_000,
                field(Warp.State.CHARGING, Warp.Kind.NORMAL)).isPresent());
    }

    /** Only a forming field is heard: not an armed drive still checking its guards, and not a ship gone to warp. */
    @Test
    void onlyAFormingFieldIsRead() {
        for (Warp.State state : Warp.State.values()) {
            boolean forming = state == Warp.State.CHARGING || state == Warp.State.READY
                    || state == Warp.State.ENGAGING;
            assertEquals(forming, WarpScan.forming(state), state.toString());
        }
    }
}
