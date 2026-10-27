package dev.voidcraft.client.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.joml.Quaterniond;
import org.joml.Vector3d;

class FighterChaseCameraTest {

    @Test
    void followsPitchIncludingStraightUpWithoutLosingTheShipFrame() {
        FighterChaseCamera camera = new FighterChaseCamera();
        ChaseCamera.Pose pose = camera.behind(10, 70, 20, 0, 1, 0, 0, 0, -1, 10, 256);
        assertEquals(10, pose.x(), 1e-9);
        assertTrue(pose.y() < 70);
        assertTrue(pose.z() < 20, "above the hull follows ship up, not world up");
        assertTrue(pose.pitch() < -60);
        assertTrue(Float.isFinite(pose.yaw()) && Float.isFinite(pose.roll()));
    }

    @Test
    void followsShipRollInPositionAndCameraOrientation() {
        FighterChaseCamera camera = new FighterChaseCamera();
        ChaseCamera.Pose pose = camera.behind(0, 0, 0, 0, 0, 1, -1, 0, 0, 10, 256);
        assertTrue(pose.x() < 0, "ship up has rolled toward negative X");
        assertEquals(0, pose.y(), 1e-9);
        assertEquals(90, pose.roll(), 1e-4);
    }

    @Test
    void orbitIsBoundedAndRecentersWithoutChangingZoom() {
        FighterChaseCamera camera = new FighterChaseCamera();
        camera.zoom(1.5);
        ChaseCamera.Pose centred = camera.behind(0, 0, 0, 0, 0, 1, 0, 1, 0, 10, 256);
        camera.orbit(90, 1000);
        assertEquals(85, camera.orbitPitch(), 0);
        ChaseCamera.Pose orbit = camera.behind(0, 0, 0, 0, 0, 1, 0, 1, 0, 10, 256);
        assertTrue(Math.abs(orbit.x()) > 1);
        camera.recenter();
        assertEquals(centred, camera.behind(0, 0, 0, 0, 0, 1, 0, 1, 0, 10, 256));
        assertEquals(1.5, camera.zoom(), 0);
    }

    @Test
    void zoomAndRenderDistanceBoundTheEyeOffset() {
        FighterChaseCamera camera = new FighterChaseCamera();
        camera.zoom(100);
        assertEquals(2, camera.zoom(), 0);
        ChaseCamera.Pose far = camera.behind(0, 0, 0, 0, 0, 1, 0, 1, 0, 900, 32);
        assertEquals(32, Math.sqrt(far.x() * far.x() + far.y() * far.y() + far.z() * far.z()), 1e-9);
        camera.zoom(0.0001);
        assertEquals(0.5, camera.zoom(), 0);
        camera.orbit(Double.NaN, Double.POSITIVE_INFINITY);
        camera.zoom(Double.NaN);
        assertEquals(0, camera.orbitYaw(), 0);
        assertEquals(0, camera.orbitPitch(), 0);
        assertEquals(0.5, camera.zoom(), 0);
        camera.reset();
        assertEquals(1, camera.zoom(), 0);
    }

    @Test
    void capitalPoseRetainsItsOriginalHorizonStableContract() {
        ChaseCamera.Pose capital = ChaseCamera.behind(0, 0, 0, 0, 1, 0, 10);
        assertEquals(0, capital.roll(), 0);
        assertEquals(0, new ChaseCamera.Pose(0, 0, 0, 0, 0, 24).roll(), 0);
    }

    @Test
    void quaternionAndViewStackAgreeWithTheRenderedShipBasis() {
        Quaterniond ship = new Quaterniond().rotationYXZ(0.8, 1.3, 0.7);
        Vector3d forward = ship.transform(new Vector3d(0, 0, 1));
        Vector3d up = ship.transform(new Vector3d(0, 1, 0));
        ChaseCamera.Pose pose = new FighterChaseCamera().behind(0, 0, 0,
                forward.x, forward.y, forward.z, up.x, up.y, up.z, 10, 256);
        Vector3d look = new Vector3d(forward).mul(5).sub(pose.x(), pose.y(), pose.z()).normalize();
        Vector3d left = new Vector3d(up).cross(look).normalize();
        Vector3d cameraUp = new Vector3d(look).cross(left).normalize();
        Quaterniond camera = new Quaterniond().rotationYXZ(-Math.toRadians(pose.yaw()),
                Math.toRadians(pose.pitch()), Math.toRadians(pose.roll()));
        assertVector(look, camera.transform(new Vector3d(0, 0, 1)));
        assertVector(cameraUp, camera.transform(new Vector3d(0, 1, 0)));
        assertVector(left, camera.transform(new Vector3d(1, 0, 0)));
        Quaterniond view = new Quaterniond().rotationZ(Math.toRadians(pose.roll()))
                .rotateX(Math.toRadians(pose.pitch())).rotateY(Math.toRadians(pose.yaw()) + Math.PI);
        assertVector(new Vector3d(0, 0, -1), view.transform(new Vector3d(look)));
        assertVector(new Vector3d(0, 1, 0), view.transform(new Vector3d(cameraUp)));
    }

    private static void assertVector(Vector3d expected, Vector3d actual) {
        assertEquals(expected.x, actual.x, 1e-6);
        assertEquals(expected.y, actual.y, 1e-6);
        assertEquals(expected.z, actual.z, 1e-6);
    }
}
