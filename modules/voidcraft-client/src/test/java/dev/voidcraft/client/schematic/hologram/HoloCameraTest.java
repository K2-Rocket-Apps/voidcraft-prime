package dev.voidcraft.client.schematic.hologram;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The hologram's camera (ADR-0084): the ship's centre at the stage's, a rotation and never a mirror, a
 * gentle perspective, a depth for every mark inside the clip range, and — what keeps the overlays
 * registered on the hull as it turns — the matrices the GPU draws the hull with giving exactly the points
 * the CPU places the marks at.
 */
class HoloCameraTest {

    private static final Rect VIEWPORT = new Rect(8, 20, 620, 300);
    private static final Rect STAGE = new Rect(130, 21, 330, 298);

    private static HoloCamera camera(double yaw, double pitch) {
        return new HoloCamera(new ModelPoint(-12.0, 70.0, 300.0), 40.0, 20.0, 0.74, yaw, pitch, VIEWPORT, STAGE);
    }

    @Test
    @DisplayName("the ship's centre lands at the middle of the stage at every turn and tilt")
    void centreAtTheStage() {
        for (int turn = 0; turn < 12; turn++) {
            for (double pitch : new double[] {0.05, 0.42, 1.2}) {
                double[] at = camera(turn * 0.5, pitch).project(-12.0, 70.0, 300.0);
                assertEquals(STAGE.x() + STAGE.width() / 2.0, at[0], 1.0e-9);
                assertEquals(STAGE.y() + STAGE.height() / 2.0, at[1], 1.0e-9);
            }
        }
    }

    @Test
    @DisplayName("from astern +X is on the viewer's left, the bow higher and further, and the view never a mirror")
    void orientationAndHandedness() {
        HoloCamera view = new HoloCamera(new ModelPoint(0, 0, 0), 5, 5, 1.0, 0.0, 0.4, VIEWPORT, STAGE);
        double[] plusX = view.project(3, 0, 0);
        double[] bow = view.project(0, 0, 3);
        double[] stern = view.project(0, 0, -3);
        double centre = STAGE.x() + STAGE.width() / 2.0;
        assertTrue(plusX[0] < centre, "+X to the left seen from astern");
        assertTrue(bow[1] < stern[1], "the bow higher on the screen than the stern");
        assertTrue(stern[2] < bow[2], "the stern nearer the viewer: smaller depth");
        for (int turn = 0; turn < 16; turn++) {
            for (double pitch : new double[] {0.05, 0.4, 0.9, 1.4}) {
                HoloCamera camera = new HoloCamera(new ModelPoint(0, 0, 0), 5, 5, 1.0, 2.0 * Math.PI * turn / 16,
                        pitch, VIEWPORT, STAGE);
                double[] o = camera.project(0, 0, 0);
                double[][] axes = new double[3][];
                double[][] units = {{0.01, 0, 0}, {0, 0.01, 0}, {0, 0, 0.01}};
                for (int i = 0; i < 3; i++) {
                    double[] p = camera.project(units[i][0], units[i][1], units[i][2]);
                    // Screen right, screen up (the GUI's y grows downward) and nearness: the viewer's frame.
                    axes[i] = new double[] {p[0] - o[0], o[1] - p[1], (o[2] - p[2]) * 1.0e4};
                }
                double det = axes[0][0] * (axes[1][1] * axes[2][2] - axes[1][2] * axes[2][1])
                        - axes[0][1] * (axes[1][0] * axes[2][2] - axes[1][2] * axes[2][0])
                        + axes[0][2] * (axes[1][0] * axes[2][1] - axes[1][1] * axes[2][0]);
                assertTrue(det > 0, "turn " + turn + " pitch " + pitch + " mirrored the hull: " + det);
            }
        }
    }

    @Test
    @DisplayName("a slight perspective: the near end of a hull looks larger than the far end, but not by much")
    void slightPerspective() {
        HoloCamera view = new HoloCamera(new ModelPoint(0, 0, 0), 40, 20, 1.0, 0.0, 0.0, VIEWPORT, STAGE);
        double near = view.pixelsPerBlockAt(0, 0, -40);
        double far = view.pixelsPerBlockAt(0, 0, 40);
        assertTrue(near > far, "nearer is larger");
        assertTrue(near / far < 1.6, "gently: " + near / far);
        assertTrue(near / far > 1.1, "but visibly: " + near / far);
    }

    @Test
    @DisplayName("the GPU's matrices put a hull vertex exactly where the CPU puts a mark")
    void matricesAgreeWithTheProjection() {
        HoloCamera camera = camera(2.3, 0.6);
        double ox = -150.0;
        double oy = 1.0;
        double oz = 170.0;
        float[] modelView = camera.modelView(ox, oy, oz);
        float[] projection = camera.projection();
        float[] overlay = camera.overlayProjection();
        for (double[] point : new double[][] {{-12, 70, 300}, {20, 80, 280}, {-50, 60, 330}, {-12, 90, 260}}) {
            double[] mesh = {point[0] - ox, point[1] - oy, point[2] - oz, 1.0};
            double[] eye = multiply(modelView, mesh);
            double[] clip = multiply(projection, eye);
            double ndcX = clip[0] / clip[3];
            double ndcY = clip[1] / clip[3];
            double ndcZ = clip[2] / clip[3];
            double[] cpu = camera.project(point[0], point[1], point[2]);
            // The overlay projection takes the CPU's GUI point and depth to the same normalised point.
            double[] marked = multiply(overlay, new double[] {cpu[0], cpu[1], cpu[2], 1.0});
            assertEquals(ndcX, marked[0], 1.0e-4, "x of " + java.util.Arrays.toString(point));
            assertEquals(ndcY, marked[1], 1.0e-4, "y");
            assertEquals(ndcZ, marked[2], 1.0e-4, "depth");
            assertTrue(ndcZ > -1.0 && ndcZ < 1.0, "inside the clip range: " + ndcZ);
        }
    }

    @Test
    @DisplayName("the whole scene — bubble, ring, labels, projector — lies inside the depth range")
    void sceneInsideTheDepthRange() {
        double reach = 40.0;
        for (int turn = 0; turn < 8; turn++) {
            HoloCamera camera = new HoloCamera(new ModelPoint(0, 0, 0), reach, 20.0, 0.74, turn * 0.8, 0.7,
                    VIEWPORT, STAGE);
            for (int a = 0; a < 16; a++) {
                double angle = a * Math.PI / 8;
                for (double r : new double[] {1.0, 1.18, 1.32}) {
                    for (double y : new double[] {-20, 0, 20}) {
                        double z = camera.project(Math.cos(angle) * reach * r, y, Math.sin(angle) * reach * r)[2];
                        assertTrue(z > -1.0 && z < 1.0, "depth " + z);
                    }
                }
            }
        }
    }

    @Test
    @DisplayName("the fitted bubble stays inside the stage at every turn, as the orthographic display's did")
    void fitsTheStage() {
        double reach = 40.0;
        double radiusY = 18.0;
        double fit = 1.0;
        for (int turn = 0; turn < 24; turn++) {
            HoloCamera camera = new HoloCamera(new ModelPoint(0, 0, 0), reach, radiusY, fit, turn * Math.PI / 12, 0.42,
                    VIEWPORT, STAGE);
            for (int a = 0; a < 32; a++) {
                double angle = a * Math.PI / 16;
                for (double y : new double[] {-radiusY, 0, radiusY}) {
                    double scale = Math.sqrt(Math.max(0.0, 1.0 - (y / radiusY) * (y / radiusY)));
                    double[] at = camera.project(Math.cos(angle) * reach * scale, y, Math.sin(angle) * reach * scale);
                    assertTrue(at[0] >= STAGE.x() - 1 && at[0] <= STAGE.right() + 1, "x " + at[0]);
                    assertTrue(at[1] >= STAGE.y() - 1 && at[1] <= STAGE.bottom() + 1, "y " + at[1]);
                }
            }
        }
    }

    private static double[] multiply(float[] m, double[] v) {
        double[] out = new double[4];
        for (int row = 0; row < 4; row++) {
            out[row] = m[row] * v[0] + m[4 + row] * v[1] + m[8 + row] * v[2] + m[12 + row] * v[3];
        }
        return out;
    }

    @Test
    @DisplayName("the ray through a projected point passes through that point, at any turn and either side of level")
    void rayInvertsProjection() {
        double[][] points = {{-12.0, 70.0, 300.0}, {10.0, 75.0, 290.0}, {-30.0, 62.0, 318.0}};
        for (double yaw : new double[] {0.0, 0.75, 2.5, -1.9}) {
            for (double pitch : new double[] {Math.toRadians(85), 0.45, 0.0, -0.6, Math.toRadians(-85)}) {
                HoloCamera camera = camera(yaw, pitch);
                for (double[] point : points) {
                    double[] gui = camera.project(point[0], point[1], point[2]);
                    double[] ray = camera.ray(gui[0], gui[1]);
                    // The point lies on the ray: (point - eye) is parallel to the direction.
                    double px = point[0] - ray[0];
                    double py = point[1] - ray[1];
                    double pz = point[2] - ray[2];
                    double cx = py * ray[5] - pz * ray[4];
                    double cy = pz * ray[3] - px * ray[5];
                    double cz = px * ray[4] - py * ray[3];
                    double cross = Math.sqrt(cx * cx + cy * cy + cz * cz);
                    double scale = Math.sqrt(px * px + py * py + pz * pz)
                            * Math.sqrt(ray[3] * ray[3] + ray[4] * ray[4] + ray[5] * ray[5]);
                    assertEquals(0.0, cross / scale, 1e-9, "yaw " + yaw + " pitch " + pitch);
                    assertTrue(px * ray[3] + py * ray[4] + pz * ray[5] > 0, "in front of the eye");
                }
                double[] right = camera.right();
                double[] up = camera.up();
                assertEquals(1.0, Math.sqrt(right[0] * right[0] + right[1] * right[1] + right[2] * right[2]), 1e-12);
                assertEquals(0.0, right[0] * up[0] + right[1] * up[1] + right[2] * up[2], 1e-12, "orthogonal");
            }
        }
    }
}
