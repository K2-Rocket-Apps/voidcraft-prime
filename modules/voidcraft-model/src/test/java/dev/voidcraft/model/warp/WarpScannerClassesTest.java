package dev.voidcraft.model.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.sensor.SensorArrayTuning;
import org.junit.jupiter.api.Test;

/** ADR-0186: the warp scanner's five classes, as plain data the domain, the tooltips and the tests read. */
class WarpScannerClassesTest {

    @Test
    void warpScannerRangesAreFiveTenFifteenThirtySixtyKm() {
        assertEquals(5_000, WarpScannerClasses.rangeMetres(ComponentGrade.LIGHT));
        assertEquals(10_000, WarpScannerClasses.rangeMetres(ComponentGrade.STANDARD));
        assertEquals(15_000, WarpScannerClasses.rangeMetres(ComponentGrade.CAPITAL));
        assertEquals(30_000, WarpScannerClasses.rangeMetres(ComponentGrade.SUPERCAPITAL));
        assertEquals(60_000, WarpScannerClasses.rangeMetres(ComponentGrade.STRATEGIC));
    }

    /** Riptide is read from half as far (ADR-0185's perk table), whatever the class. */
    @Test
    void riptideIsReadFromHalfTheRange() {
        assertEquals(7_500, WarpScannerClasses.rangeMetres(ComponentGrade.CAPITAL, Warp.Kind.RIPTIDE));
        assertEquals(15_000, WarpScannerClasses.rangeMetres(ComponentGrade.CAPITAL, Warp.Kind.TRANSWARP));
        assertEquals(15_000, WarpScannerClasses.rangeMetres(ComponentGrade.CAPITAL, Warp.Kind.NORMAL));
    }

    /** 120 W standard, costed by class as a sensor array's draw is. */
    @Test
    void drawIs120WattsStandard480Super1200Strategic() {
        assertEquals(120, WarpScannerClasses.drawWatts(ComponentGrade.LIGHT));
        assertEquals(120, WarpScannerClasses.drawWatts(ComponentGrade.STANDARD));
        assertEquals(120, WarpScannerClasses.drawWatts(ComponentGrade.CAPITAL));
        assertEquals(480, WarpScannerClasses.drawWatts(ComponentGrade.SUPERCAPITAL));
        assertEquals(1200, WarpScannerClasses.drawWatts(ComponentGrade.STRATEGIC));
        for (ComponentGrade grade : ComponentGrade.all()) {
            assertEquals(WarpScannerClasses.STANDARD_WATTS * SensorArrayTuning.powerPermille(grade) / 1000,
                    WarpScannerClasses.drawWatts(grade), grade.toString());
        }
    }

    @Test
    void healthIs60_100_250_600_1500() {
        assertEquals(60, WarpScannerClasses.maxHealth(ComponentGrade.LIGHT));
        assertEquals(100, WarpScannerClasses.maxHealth(ComponentGrade.STANDARD));
        assertEquals(250, WarpScannerClasses.maxHealth(ComponentGrade.CAPITAL));
        assertEquals(600, WarpScannerClasses.maxHealth(ComponentGrade.SUPERCAPITAL));
        assertEquals(1500, WarpScannerClasses.maxHealth(ComponentGrade.STRATEGIC));
    }

    /** The master plan's B9 table: each class reads everything the one below it does, and one thing more. */
    @Test
    void eachClassReadsWhatTheOneBelowDoesAndMore() {
        assertFalse(WarpScannerClasses.readsCharge(ComponentGrade.LIGHT));
        assertTrue(WarpScannerClasses.readsCharge(ComponentGrade.STANDARD));
        assertFalse(WarpScannerClasses.readsLane(ComponentGrade.STANDARD));
        assertTrue(WarpScannerClasses.readsLane(ComponentGrade.CAPITAL));
        assertFalse(WarpScannerClasses.readsWakes(ComponentGrade.CAPITAL));
        assertTrue(WarpScannerClasses.readsWakes(ComponentGrade.SUPERCAPITAL));
        assertFalse(WarpScannerClasses.readsEta(ComponentGrade.SUPERCAPITAL));
        assertTrue(WarpScannerClasses.readsEta(ComponentGrade.STRATEGIC));
        for (ComponentGrade grade : ComponentGrade.all()) {
            if (WarpScannerClasses.readsEta(grade)) {
                assertTrue(WarpScannerClasses.readsWakes(grade), grade.toString());
            }
            if (WarpScannerClasses.readsWakes(grade)) {
                assertTrue(WarpScannerClasses.readsLane(grade), grade.toString());
            }
            if (WarpScannerClasses.readsLane(grade)) {
                assertTrue(WarpScannerClasses.readsCharge(grade), grade.toString());
            }
        }
    }

    /** A wake lasts 15 minutes to a supercapital scanner and 30 to a strategic one; nothing below reads one. */
    @Test
    void wakeLifeIsFifteenAndThirtyMinutes() {
        assertEquals(0, WarpScannerClasses.wakeLifeTicks(ComponentGrade.CAPITAL));
        assertEquals(15 * 60 * 20, WarpScannerClasses.wakeLifeTicks(ComponentGrade.SUPERCAPITAL));
        assertEquals(30 * 60 * 20, WarpScannerClasses.wakeLifeTicks(ComponentGrade.STRATEGIC));
        assertEquals(15 * 60 * 20 / 4, WarpScannerClasses.wakeLifeTicks(ComponentGrade.SUPERCAPITAL,
                Warp.Kind.RIPTIDE), "a Riptide wake lasts a quarter as long");
    }
}
