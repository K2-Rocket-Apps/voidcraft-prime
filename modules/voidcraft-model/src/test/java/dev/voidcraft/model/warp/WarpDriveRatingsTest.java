package dev.voidcraft.model.warp;

import static dev.voidcraft.model.component.ComponentGrade.CAPITAL;
import static dev.voidcraft.model.component.ComponentGrade.LIGHT;
import static dev.voidcraft.model.component.ComponentGrade.STANDARD;
import static dev.voidcraft.model.component.ComponentGrade.STRATEGIC;
import static dev.voidcraft.model.component.ComponentGrade.SUPERCAPITAL;
import static dev.voidcraft.model.warp.Warp.Kind.NORMAL;
import static dev.voidcraft.model.warp.Warp.Kind.RIPTIDE;
import static dev.voidcraft.model.warp.Warp.Kind.TRANSWARP;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** ADR-0185 (master plan B10): each drive's perk and its catch, and what a drive core draws in each class. */
class WarpDriveRatingsTest {

    @Test
    void perksAreB10() {
        var w = WarpDriveRatings.of(NORMAL);
        assertEquals(0.5, w.chargeTime());
        assertEquals(1, w.chaseBonus());
        assertEquals(1.0, w.chargeHeat());
        assertEquals(1.0, w.sustain());
        var t = WarpDriveRatings.of(TRANSWARP);
        assertEquals(2.0, t.chargeTime());
        assertEquals(0.5, t.chargeHeat());
        assertEquals(1.0, t.sustain());
        assertEquals(0, t.chaseBonus());
        var r = WarpDriveRatings.of(RIPTIDE);
        assertEquals(1.0, r.chargeTime());
        assertEquals(1.5, r.sustain());
        assertEquals(0.25, r.wakeLife());
        assertEquals(0.5, r.readRange());
        assertEquals(0.5, r.hazard());
    }

    @Test
    void transwarpByLaneLength() {
        assertEquals(1.0, WarpDriveRatings.transitSpeed(TRANSWARP, 3.0));
        assertEquals(1.5, WarpDriveRatings.transitSpeed(TRANSWARP, 3.01));
        assertEquals(1.5, WarpDriveRatings.transitSpeed(TRANSWARP, 10.0));
        assertEquals(2.0, WarpDriveRatings.transitSpeed(TRANSWARP, 10.01));
        assertEquals(1.0, WarpDriveRatings.transitSpeed(NORMAL, 40));
        assertEquals(1.0, WarpDriveRatings.transitSpeed(RIPTIDE, 40));
    }

    @Test
    void coreDrawIsSixtyWattsScaledLikeSensors() {
        assertEquals(60, WarpDriveRatings.coreWatts(LIGHT));
        assertEquals(60, WarpDriveRatings.coreWatts(STANDARD));
        assertEquals(60, WarpDriveRatings.coreWatts(CAPITAL));
        assertEquals(240, WarpDriveRatings.coreWatts(SUPERCAPITAL));
        assertEquals(600, WarpDriveRatings.coreWatts(STRATEGIC));
    }
}
