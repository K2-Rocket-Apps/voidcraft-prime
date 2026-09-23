package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #216's coordinate invariant: the one function that turns a believed world position into view
 * space, proved for a point straight ahead, behind the camera, on the edge of the frustum, and on a
 * rotating ship.
 */
class ViewProjectionTest {

    private static final double EPSILON = 1e-6;

    private final ViewProjection.ViewPoint point = new ViewProjection.ViewPoint();

    @Test
    @DisplayName("a point straight ahead lands in the middle of the view")
    void straightAheadIsTheCentre() {
        assertTrue(ViewProjection.toView(OverlayFixtures.north(), 0, 0, -500, point));
        assertEquals(OverlayFixtures.WIDTH / 2.0, point.screenX(), EPSILON);
        assertEquals(OverlayFixtures.HEIGHT / 2.0, point.screenY(), EPSILON);
        assertEquals(500.0, point.depth(), EPSILON);
    }

    @Test
    @DisplayName("east is right and up is up, with screen y running down")
    void axesFollowTheView() {
        ViewPose north = OverlayFixtures.north();
        ViewProjection.toView(north, 100, 0, -500, point);
        assertTrue(point.screenX() > OverlayFixtures.WIDTH / 2.0, "east of a north-looking view is to the right");
        ViewProjection.toView(north, 0, 100, -500, point);
        assertTrue(point.screenY() < OverlayFixtures.HEIGHT / 2.0, "above is towards the top of the screen");
    }

    @Test
    @DisplayName("a point behind the camera has no position on the glass, but keeps its offsets")
    void behindTheCameraDoesNotProject() {
        assertFalse(ViewProjection.toView(OverlayFixtures.north(), 30, -10, 400, point));
        assertFalse(point.inFront());
        assertFalse(point.onScreen());
        assertTrue(Double.isNaN(point.screenX()));
        assertEquals(30.0, point.right(), EPSILON, "the right offset still says which way to turn");
        assertEquals(-10.0, point.up(), EPSILON);
        assertEquals(-400.0, point.depth(), EPSILON);
    }

    @Test
    @DisplayName("a point level with the eye does not project either")
    void levelWithTheEyeDoesNotProject() {
        assertFalse(ViewProjection.toView(OverlayFixtures.north(), 50, 0, 0, point));
        assertFalse(point.inFront());
    }

    @Test
    @DisplayName("the edge of the frustum is the edge of the viewport, and just past it is off-screen")
    void theFrustumEdgeIsTheViewportEdge() {
        ViewPose north = OverlayFixtures.north();
        double halfFov = Math.toRadians(OverlayFixtures.FOV / 2.0);
        double depth = 1000.0;
        double atEdge = Math.tan(halfFov) * depth;
        assertTrue(ViewProjection.toView(north, 0, atEdge - 1e-6, -depth, point));
        assertEquals(0.0, point.screenY(), 1e-3, "the top of the vertical field of view is the top row");
        assertFalse(ViewProjection.toView(north, 0, atEdge + 1.0, -depth, point), "just above it is off-screen");
        assertTrue(point.inFront(), "off-screen is not behind");

        double aspect = OverlayFixtures.WIDTH / (double) OverlayFixtures.HEIGHT;
        double sideEdge = Math.tan(halfFov) * aspect * depth;
        assertTrue(ViewProjection.toView(north, sideEdge - 1e-6, 0, -depth, point));
        assertEquals(OverlayFixtures.WIDTH, point.screenX(), 1e-3, "the side of the frustum is the right column");
        assertFalse(ViewProjection.toView(north, sideEdge + 1.0, 0, -depth, point));
    }

    @Test
    @DisplayName("on a rotating ship a world-fixed contact sweeps across the view the opposite way")
    void aRotatingShipSweepsAWorldFixedContact() {
        // The eye sits 10 m forward of the ship's origin, looking along the ship's -Z (its bow).
        double[] previousX = {Double.NaN};
        for (int yawDegrees = -20; yawDegrees <= 20; yawDegrees += 5) {
            ViewPose pose = ViewPose.onShip(yawAbout(Math.toRadians(yawDegrees), 100, 64, 200), 0, 2, -10,
                    0, 0, -1, 0, 1, 0, OverlayFixtures.FOV, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
            assertTrue(ViewProjection.toView(pose, 100, 66, -1800, point),
                    "a contact 2 km off the bow stays in view through ±20° of yaw, at " + yawDegrees);
            if (!Double.isNaN(previousX[0])) {
                assertTrue(point.screenX() > previousX[0],
                        "turning the bow left (positive yaw) moves a fixed contact right across the view");
            }
            previousX[0] = point.screenX();
        }
        // Turned a quarter turn, the same contact is square off the beam and out of view.
        ViewPose abeam = ViewPose.onShip(yawAbout(Math.toRadians(90), 100, 64, 200), 0, 2, -10,
                0, 0, -1, 0, 1, 0, OverlayFixtures.FOV, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        assertFalse(ViewProjection.toView(abeam, 100, 66, -1800, point));
        assertTrue(point.right() > 0.0, "with the bow swung to port the contact is off the starboard side");
    }

    @Test
    @DisplayName("the ship frame carries the eye: position through the full transform, directions through its rotation")
    void theShipFrameCarriesTheEye() {
        ViewPose pose = ViewPose.onShip(yawAbout(Math.toRadians(90), 100, 64, 200), 0, 2, -10,
                0, 0, -1, 0, 1, 0, OverlayFixtures.FOV, OverlayFixtures.WIDTH, OverlayFixtures.HEIGHT);
        // A +90° yaw (counter-clockwise seen from above) turns the ship's -Z bow to world -X.
        assertEquals(90.0, pose.eyeX(), EPSILON);
        assertEquals(66.0, pose.eyeY(), EPSILON);
        assertEquals(200.0, pose.eyeZ(), EPSILON);
        assertEquals(-1.0, pose.forwardX(), EPSILON);
        assertEquals(0.0, pose.forwardZ(), EPSILON);
    }

    @Test
    @DisplayName("a uniformly scaled ship still yields a unit basis")
    void aScaledShipKeepsAUnitBasis() {
        double[] scaled = yawAbout(0.3, 0, 0, 0);
        for (int index = 0; index < 12; index++) {
            if (index % 4 != 3) {
                scaled[index] *= 2.5;
            }
        }
        ViewPose pose = ViewPose.onShip(scaled, 0, 0, 0, 0, 0, -1, 0, 1, 0, 60, 100, 100);
        assertEquals(1.0, ViewPose.length(pose.forwardX(), pose.forwardY(), pose.forwardZ()), EPSILON);
        assertEquals(1.0, ViewPose.length(pose.rightX(), pose.rightY(), pose.rightZ()), EPSILON);
    }

    @Test
    @DisplayName("a view basis must be orthonormal and right-handed, and a viewport must have area")
    void aBrokenPoseIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new ViewPose(0, 0, 0, -1, 0, 0, 0, 1, 0, 0, 0, -1, 70, 10, 10, false, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> ViewPose.looking(0, 0, 0, 0, 1, 0, 0, 1, 0, 70, 10, 10));
        assertThrows(IllegalArgumentException.class,
                () -> ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, 70, 0, 10));
        assertThrows(IllegalArgumentException.class,
                () -> ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, 180, 10, 10));
    }

    @Test
    @DisplayName("a length across the line of sight shrinks with depth")
    void pixelsShrinkWithDepth() {
        ViewPose north = OverlayFixtures.north();
        double near = ViewProjection.pixelsAt(north, 10, 100);
        double far = ViewProjection.pixelsAt(north, 10, 1000);
        assertEquals(near / 10.0, far, EPSILON);
        assertTrue(Double.isNaN(ViewProjection.pixelsAt(north, 10, 0)));
    }

    /**
     * A ship transform: a yaw about world up, then a translation, column-major as JOML stores it. A
     * positive yaw turns counter-clockwise seen from above, taking -Z towards -X.
     */
    static double[] yawAbout(double radians, double x, double y, double z) {
        double c = Math.cos(radians);
        double s = Math.sin(radians);
        return new double[] {
            c, 0, -s, 0,
            0, 1, 0, 0,
            s, 0, c, 0,
            x, y, z, 1
        };
    }
}
