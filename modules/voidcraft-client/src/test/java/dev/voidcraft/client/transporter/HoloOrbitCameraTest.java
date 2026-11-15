package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HoloOrbitCameraTest {

    @Test
    void orbitWrapsTheYawAndClampsThePitch() {
        HoloOrbitCamera camera = new HoloOrbitCamera();
        camera.orbit(4 * Math.PI + 0.25, 0);
        assertEquals(HoloOrbitCamera.DEFAULT_YAW + 0.25, camera.yaw(), 1e-9);
        camera.orbit(0, 10);
        assertEquals(HoloOrbitCamera.PITCH_LIMIT, camera.pitch(), 1e-12);
        camera.orbit(0, -20);
        assertEquals(-HoloOrbitCamera.PITCH_LIMIT, camera.pitch(), 1e-12);
        camera.orbit(Double.NaN, 1);
        assertEquals(-HoloOrbitCamera.PITCH_LIMIT, camera.pitch(), 1e-12, "a NaN drag is ignored");
    }

    @Test
    void theZoomEasesWithinItsLimitsAndPanIsClamped() {
        HoloOrbitCamera camera = new HoloOrbitCamera();
        camera.wheel(1);
        assertEquals(1.0, camera.zoom(), 1e-12, "nothing moves before a frame");
        camera.advance(0.15);
        assertTrue(Math.abs(camera.zoom() - HoloOrbitCamera.WHEEL_FACTOR) < 0.06 * HoloOrbitCamera.WHEEL_FACTOR,
                "95% of the step in 0.15 s: " + camera.zoom());
        camera.wheel(500);
        assertEquals(HoloOrbitCamera.MAX_ZOOM, camera.zoomTarget(), 1e-12);
        camera.wheel(-5000);
        assertEquals(HoloOrbitCamera.MIN_ZOOM, camera.zoomTarget(), 1e-12);
        camera.pan(9, -9);
        assertEquals(HoloOrbitCamera.PAN_LIMIT, camera.panX(), 1e-12);
        assertEquals(-HoloOrbitCamera.PAN_LIMIT, camera.panY(), 1e-12);
        camera.reset();
        assertEquals(0.0, camera.panX());
        assertEquals(1.0, camera.zoomTarget());
        assertEquals(HoloOrbitCamera.DEFAULT_YAW, camera.yaw());
    }

    @Test
    void aMirrorConvergesTheShortWayRoundAndJumpsUnderReducedMotion() {
        HoloOrbitCamera mirror = new HoloOrbitCamera();
        mirror.mirror(Math.PI - 0.1, 0, 1, 0, true);
        double target = -Math.PI + 0.1;
        mirror.mirror(target, 0.2, 2.0, 0.05, false);
        double moved = HoloOrbitCamera.wrap(mirror.yaw() - (Math.PI - 0.1));
        assertTrue(moved > 0 && moved < 0.2, "turned the short way, across the seam: " + mirror.yaw());
        for (int frame = 0; frame < 120; frame++) {
            mirror.mirror(target, 0.2, 2.0, 1 / 60.0, false);
        }
        assertEquals(target, mirror.yaw(), 1e-3);
        assertEquals(0.2, mirror.pitch(), 1e-3);
        assertEquals(2.0, mirror.zoom(), 1e-3);
        mirror.mirror(0, 0, 1, 1 / 60.0, true);
        assertEquals(0.0, mirror.yaw(), 1e-12);
    }

    @Test
    void aNewShipArrivesOverTheArrivalAndAnyInputEndsIt() {
        HoloOrbitCamera camera = new HoloOrbitCamera();
        camera.wheel(4);
        camera.orbit(1.0, 0.2);
        camera.advance(1.0);
        camera.arrive();
        assertTrue(camera.arriving());
        assertEquals(HoloOrbitCamera.ARRIVE_FROM_ZOOM, camera.zoom(), 1e-9, "from farther out");
        assertEquals(HoloOrbitCamera.DEFAULT_YAW - HoloOrbitCamera.ARRIVE_SWING, camera.yaw(), 1e-9, "a little round");
        camera.advance(HoloOrbitCamera.ARRIVE_SECONDS / 2);
        assertTrue(camera.zoom() > HoloOrbitCamera.ARRIVE_FROM_ZOOM && camera.zoom() < 1.0, "half way in");
        camera.advance(HoloOrbitCamera.ARRIVE_SECONDS);
        assertTrue(!camera.arriving());
        assertEquals(1.0, camera.zoom(), 1e-9, "framed as a reset frames her");
        assertEquals(HoloOrbitCamera.DEFAULT_YAW, camera.yaw(), 1e-9);
        assertEquals(HoloOrbitCamera.DEFAULT_PITCH, camera.pitch(), 1e-9);

        camera.arrive();
        camera.orbit(0.1, 0.0);
        assertTrue(!camera.arriving(), "a drag takes the view over at once");
        camera.arrive();
        camera.advance(1.0);
        assertTrue(!camera.arriving(), "reduced motion advances a whole second: the arrival is instant");
    }
}
