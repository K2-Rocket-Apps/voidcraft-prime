package dev.voidcraft.domain.planet.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetProfiles;
import org.junit.jupiter.api.Test;

/** ADR-0176 D2's conventions, and the same golden values tools/planet-terrain's tests hold. */
class FaceProjectionTest {

    private static final double EPS = 1e-9;

    @Test
    void faceCentresAreTheAxes() {
        assertLatLon(0, 0, FaceProjection.latLon(CubeFace.POS_X, 0, 0, 0));
        assertLatLon(0, 180, FaceProjection.latLon(CubeFace.NEG_X, 0, 0, 0));
        assertEquals(90, FaceProjection.latLon(CubeFace.POS_Y, 0, 0, 0).latitude(), EPS);
        assertEquals(-90, FaceProjection.latLon(CubeFace.NEG_Y, 0, 0, 0).latitude(), EPS);
        assertLatLon(0, 90, FaceProjection.latLon(CubeFace.NEG_Z, 0, 0, 0)); // body -Z is 90 degrees east
        assertLatLon(0, 270, FaceProjection.latLon(CubeFace.POS_Z, 0, 0, 0));
    }

    @Test
    void theOffsetPutsItsLongitudeAtPlusX() {
        assertLatLon(0, 226.2, FaceProjection.latLon(CubeFace.POS_X, 0, 0, 226.2));
    }

    @Test
    void chartInvertsLatLonEverywhere() {
        for (CubeFace face : CubeFace.values()) {
            for (double s = -0.95; s < 1; s += 0.19) {
                for (double t = -0.95; t < 1; t += 0.19) {
                    FaceProjection.LatLon ll = FaceProjection.latLon(face, s, t, 33);
                    FaceProjection.Chart c = FaceProjection.chart(ll.latitude(), ll.longitude(), 33);
                    assertEquals(face, c.face());
                    assertEquals(s, c.s(), 1e-9);
                    assertEquals(t, c.t(), 1e-9);
                }
            }
        }
    }

    @Test
    void olympusMonsIsOnMarsPlusXCentreMeridianAThirdOfTheWayNorth() {
        FaceProjection.Chart c = FaceProjection.chart(18.65, 226.2, PlanetProfiles.MARS.longitudeOffsetDegrees());
        assertEquals(CubeFace.POS_X, c.face());
        assertEquals(0, c.s(), 1e-9);
        assertEquals(Math.tan(Math.toRadians(18.65)), c.t(), 1e-9);
    }

    @Test
    void theMoonsSouthPoleIsNegativeYsCentre() {
        FaceProjection.Chart c = FaceProjection.chart(-90, 0, PlanetProfiles.LUNA.longitudeOffsetDegrees());
        assertEquals(CubeFace.NEG_Y, c.face());
        assertEquals(0, c.s(), 1e-9);
        assertEquals(0, c.t(), 1e-9);
    }

    private static void assertLatLon(double lat, double lon, FaceProjection.LatLon actual) {
        assertEquals(lat, actual.latitude(), EPS);
        assertEquals(lon, actual.longitude(), EPS);
    }
}
