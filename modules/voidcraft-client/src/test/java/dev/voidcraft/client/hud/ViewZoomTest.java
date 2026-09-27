package dev.voidcraft.client.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The zoom narrows the field of view the picture is rendered with, and the overlay projects with the same
 * number, so marks stay on their targets at every magnification.
 */
class ViewZoomTest {

    @Test
    @DisplayName("the levels step 1x, 2x, 4x, 8x, in and out and round")
    void levels() {
        assertEquals(2, ViewZoom.in(1));
        assertEquals(8, ViewZoom.in(8));
        assertEquals(4, ViewZoom.out(8));
        assertEquals(1, ViewZoom.out(1));
        assertEquals(1, ViewZoom.cycle(8));
        assertEquals(4, ViewZoom.cycle(2));
    }

    @Test
    @DisplayName("a zoom is optical: the half-angle's tangent shrinks by the magnification")
    void opticalMagnification() {
        assertEquals(70.0, ViewZoom.fovDegrees(70.0, 1), 1e-9);
        for (int zoom : new int[] {2, 4, 8}) {
            double fov = ViewZoom.fovDegrees(70.0, zoom);
            assertEquals(Math.tan(Math.toRadians(35.0)) / zoom, Math.tan(Math.toRadians(fov / 2.0)), 1e-12);
        }
        assertThrows(IllegalArgumentException.class, () -> ViewZoom.fovDegrees(70.0, 0.5));
        assertThrows(IllegalArgumentException.class, () -> ViewZoom.fovDegrees(0.0, 2));
    }

    @Test
    @DisplayName("at every zoom a mark lands where the renderer's own perspective matrix draws the point")
    void marksStayOnTargetAtEveryZoom() {
        int width = 1280;
        int height = 720;
        double[][] points = {{0, 0, -500}, {40, 12, -500}, {-9, -3, -120}, {2.5, 1.0, -900}};
        for (int zoom = ViewZoom.minimum(); zoom <= ViewZoom.maximum(); zoom *= 2) {
            double fov = ViewZoom.fovDegrees(70.0, zoom);
            ViewPose view = ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, fov, width, height);
            Matrix4f projection = new Matrix4f().setPerspective((float) Math.toRadians(fov),
                    width / (float) height, 0.05f, 2048.0f);
            for (double[] point : points) {
                ViewProjection.ViewPoint mark = new ViewProjection.ViewPoint();
                boolean onScreen = ViewProjection.toView(view, point[0], point[1], point[2], mark);
                Vector4f clip =
                        new Vector4f((float) point[0], (float) point[1], (float) point[2], 1.0f).mul(projection);
                double drawnX = (clip.x / clip.w + 1.0) / 2.0 * width;
                double drawnY = (1.0 - clip.y / clip.w) / 2.0 * height;
                boolean drawnOnScreen = drawnX >= 0 && drawnX <= width && drawnY >= 0 && drawnY <= height;
                assertEquals(drawnOnScreen, onScreen, "zoom " + zoom);
                if (onScreen) {
                    assertEquals(drawnX, mark.screenX(), 0.05, "x at zoom " + zoom);
                    assertEquals(drawnY, mark.screenY(), 0.05, "y at zoom " + zoom);
                }
            }
        }
        ViewPose wide = ViewPose.looking(0, 0, 0, 0, 0, -1, 0, 1, 0, 70.0, width, height);
        ViewProjection.ViewPoint mark = new ViewProjection.ViewPoint();
        ViewProjection.toView(wide, 40, 12, -500, mark);
        assertTrue(mark.screenX() > width / 2.0, "sanity: right of centre");
    }
}
