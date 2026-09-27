package dev.voidcraft.client.viewscreen;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import org.junit.jupiter.api.Test;

class ViewscreenPresentationTest {

    @Test
    void onlyLiveAndOrdinaryMotionDegradedFeedsRenderMotion() {
        AccessibilityConfig defaults = AccessibilityConfig.defaults();
        AccessibilityConfig reduced = new AccessibilityConfig(true, false, false, 1.0, false, true);

        assertFalse(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.LIVE, defaults));
        assertFalse(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.DEGRADED, defaults));
        assertTrue(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.DEGRADED, reduced));
        assertTrue(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.NO_SIGNAL, defaults));
        assertTrue(ViewscreenPresentation.useStaticTreatment(ViewscreenSignalState.UNPOWERED, defaults));
    }

    @Test
    void headingIsTheCompassBearingOfTheOpticalAxis() {
        WorldVector up = new WorldVector(0.0, 1.0, 0.0);
        assertEquals(0, ViewscreenPresentation.heading(pose(0.0, -1.0, up)), "north is -Z");
        assertEquals(90, ViewscreenPresentation.heading(pose(1.0, 0.0, up)), "east is +X");
        assertEquals(180, ViewscreenPresentation.heading(pose(0.0, 1.0, up)), "south is +Z");
        assertEquals(270, ViewscreenPresentation.heading(pose(-1.0, 0.0, up)), "west is -X");
        assertEquals(315, ViewscreenPresentation.heading(pose(-1.0, -1.0, up)), "north-west");
    }

    @Test
    void theInstrumentLineIsWhereThePictureWasTakenFrom() {
        ViewscreenPose pose = new ViewscreenPose(new WorldPoint(12.7, -54.2, -88.5),
                new WorldVector(0.0, 0.0, 1.0), new WorldVector(0.0, 1.0, 0.0));
        assertEquals("X 12  Y -55  Z -89  HDG 180", ViewscreenPresentation.instrumentLine(pose));
    }

    private static ViewscreenPose pose(double x, double z, WorldVector up) {
        double length = Math.hypot(x, z);
        return new ViewscreenPose(new WorldPoint(0.0, 0.0, 0.0), new WorldVector(x / length, 0.0, z / length), up);
    }
}
