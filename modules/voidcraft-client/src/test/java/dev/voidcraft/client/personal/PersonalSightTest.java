package dev.voidcraft.client.personal;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.personal.PersonalWeaponFamily;
import org.junit.jupiter.api.Test;

class PersonalSightTest {

    @Test
    void theScopeMagnifiesByItsStepOnlyOnceAtTheEye() {
        assertEquals(1.0, PersonalSight.magnification(PersonalWeaponFamily.RIFLE, 1.0, 0.0, 4), 1e-9);
        assertEquals(4.0, PersonalSight.magnification(PersonalWeaponFamily.RIFLE, 1.0, 1.0, 4), 1e-9);
        assertEquals(1.25, PersonalSight.magnification(PersonalWeaponFamily.PISTOL, 1.0, 0.0, 8), 1e-9);
    }

    @Test
    void aMagnifiedFieldOfViewMakesTheCentreThatMuchLarger() {
        double fov = PersonalSight.magnifiedFov(70.0, 4.0);
        assertEquals(Math.tan(Math.toRadians(35.0)) / 4.0, Math.tan(Math.toRadians(fov / 2.0)), 1e-12);
        assertEquals(70.0, PersonalSight.magnifiedFov(70.0, 1.0), 0.0);
        assertEquals(0.25, PersonalSight.mouseFactor(4.0), 1e-12);
    }

    @Test
    void theWheelStepsThroughTheScopeAndStopsAtTheEnds() {
        assertEquals(8, PersonalSight.nextZoom(4, 1));
        assertEquals(8, PersonalSight.nextZoom(8, 1));
        assertEquals(2, PersonalSight.nextZoom(4, -1));
        assertEquals(2, PersonalSight.nextZoom(2, -1));
        assertEquals(PersonalSight.DEFAULT_RIFLE_ZOOM, PersonalSight.nextZoom(3, 1));
    }

    @Test
    void aHandPointLandsOnTheSamePixelInTheWorld() {
        // Same pixel: x / (depth * tan(fov / 2)) is equal in both projections.
        double x = 0.3;
        double depth = 0.8;
        double k = PersonalSight.handToWorld(90.0, 70.0);
        assertEquals(x / (depth * Math.tan(Math.toRadians(35.0))), x * k / (depth * Math.tan(Math.toRadians(45.0))),
                1e-12);
        assertEquals(1.0, PersonalSight.handToWorld(70.0, 70.0), 1e-12);
    }

    @Test
    void headingsAreClockwiseFromNorth() {
        assertEquals(180.0, PersonalSight.heading(0.0), 1e-9, "yaw 0 faces south");
        assertEquals(270.0, PersonalSight.heading(90.0), 1e-9, "yaw 90 faces west");
        assertEquals(0.0, PersonalSight.heading(180.0), 1e-9);
        assertEquals(90.0, PersonalSight.heading(-90.0), 1e-9);
    }
}
