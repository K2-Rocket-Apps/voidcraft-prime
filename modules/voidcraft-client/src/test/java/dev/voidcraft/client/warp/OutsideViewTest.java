package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import org.junit.jupiter.api.Test;

/** Where a ship going to warp is on the screen, as the shaders are told it. */
class OutsideViewTest {

    private static final double NEAR = .05;
    private static final double FAR = 768;
    private static final int HEIGHT = 720;
    private static final Rotation TILTED = Rotation.normalized(.2, .5, -.3, .8);

    /** A ship 12 m wide at x 4,000,000, that has just gone. */
    private static Frame ship(Rotation attitude, float half) {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(new Warp.Event(EventKind.DEPART, 1, new Warp.Sighting(4_000_000, 100, -50, half, half / 2,
                half * 3, attitude, 0, 0, 0), false, 2), 0);
        outside.count(0);
        return outside.frame(0, 0, AccessibilityConfig.defaults());
    }

    /** A view 70 degrees high that looks along yaw and pitch, column by column, as the game's own matrices are. */
    private static float[] clip(double yaw, double pitch) {
        return clip(yaw, pitch, FAR);
    }

    /** The same with another far plane. */
    private static float[] clip(double yaw, double pitch, double far) {
        double cy = Math.cos(yaw);
        double sy = Math.sin(yaw);
        double cp = Math.cos(pitch);
        double sp = Math.sin(pitch);
        // Rows: right, up and back.
        double[][] view = {{cy, 0, sy}, {sy * sp, cp, -cy * sp}, {-sy * cp, sp, cy * cp}};
        double g = 1 / Math.tan(Math.toRadians(35));
        float[] out = new float[16];
        for (int column = 0; column < 3; column++) {
            out[column * 4] = (float) (view[0][column] * g * 9 / 16);
            out[column * 4 + 1] = (float) (view[1][column] * g);
            out[column * 4 + 2] = (float) (view[2][column] * (far + NEAR) / (NEAR - far));
            out[column * 4 + 3] = (float) -view[2][column];
        }
        out[14] = (float) (2 * far * NEAR / (NEAR - far));
        return out;
    }

    private static double[] world(Frame frame, double x, double y, double z) {
        double[] q = {frame.attitude[0], frame.attitude[1], frame.attitude[2], frame.attitude[3]};
        // q p q*, written out by cross products.
        double tx = 2 * (q[1] * z - q[2] * y);
        double ty = 2 * (q[2] * x - q[0] * z);
        double tz = 2 * (q[0] * y - q[1] * x);
        return new double[] {frame.x + frame.scale * (x + q[3] * tx + q[1] * tz - q[2] * ty),
                frame.y + frame.scale * (y + q[3] * ty + q[2] * tx - q[0] * tz),
                frame.z + frame.scale * (z + q[3] * tz + q[0] * ty - q[1] * tx)};
    }

    private static double row(float[] row, OutsideView view, double[] p) {
        return row[0] * (p[0] - view.eye[0]) + row[1] * (p[1] - view.eye[1]) + row[2] * (p[2] - view.eye[2]) + row[3];
    }

    @Test
    void aPointOfTheShipLandsWhereTheGameItselfWouldDrawIt() {
        Frame frame = ship(TILTED, 6);
        double[] camera = {4_000_030, 112, -20};
        float[] clip = clip(.7, -.3);
        // As the view bob does it: the whole of it shifted a little in the projection.
        clip[12] = .02f;
        clip[13] = -.01f;
        OutsideView view = new OutsideView();
        assertTrue(view.look(frame, clip, camera[0], camera[1], camera[2], HEIGHT));
        for (double[] p : new double[][] {{0, 0, 0}, {43, 0, 0}, {0, 46, 0}, {-20, 30, 129}, {5, 5, -300}}) {
            double[] at = world(frame, p[0], p[1], p[2]);
            double[] expected = new double[4];
            for (int row = 0; row < 4; row++) {
                expected[row] = clip[row] * (at[0] - camera[0]) + clip[4 + row] * (at[1] - camera[1])
                        + clip[8 + row] * (at[2] - camera[2]) + clip[12 + row];
            }
            assertEquals(expected[0], row(view.rowX, view, p), 1e-3);
            assertEquals(expected[1], row(view.rowY, view, p), 1e-3);
            double w = row(view.rowW, view, p);
            assertEquals(expected[3], w, 1e-3);
            assertEquals(expected[2], view.depth[0] * w + view.depth[1], 1e-3, "and as deep");
        }
        double[] eye = world(frame, view.eye[0], view.eye[1], view.eye[2]);
        assertArrayEquals(camera, eye, 1e-3);
        assertEquals(2 * Math.tan(Math.toRadians(35)) / HEIGHT, view.pixel, 1e-7);
        for (float[] axis : new float[][] {view.right, view.up}) {
            assertEquals(1, axis[0] * axis[0] + axis[1] * axis[1] + axis[2] * axis[2], 1e-5);
        }
        assertEquals(0, view.right[0] * view.up[0] + view.right[1] * view.up[1] + view.right[2] * view.up[2], 1e-5);
    }

    @Test
    void whatLiesPastTheFarPlaneIsDrawnBeforeItInItsTrueOrder() {
        OutsideView view = new OutsideView();
        assertTrue(view.look(ship(Rotation.IDENTITY, 130), clip(0, 0), 4_000_000, 100, 500, HEIGHT));
        assertEquals(FAR / 2, view.depth[2], .5, "the far plane is read out of the projection");
        double before = 0;
        for (double far = 1; far < 100_000; far *= 1.1) {
            double shown = view.shown(far);
            assertTrue(shown > before && shown <= far, far + " m is drawn at " + shown);
            assertTrue(shown < FAR * .99);
            assertEquals(far < FAR / 2 - 1 ? far : shown, shown, 1e-9, "what is near is where it is");
            // Its depth is told apart from the sky's by a 24-bit buffer.
            assertTrue((view.depth[0] + view.depth[1] / shown) * .5 + .5 < 1 - 1e-6);
            before = shown;
        }
        double[] at = new double[3];
        view.place(view.eye[0], view.eye[1], view.eye[2] - 5_000, at);
        assertTrue(Math.abs(at[2]) < FAR * .99 && at[2] < 0);
        assertEquals(0, at[0], 1e-9);
    }

    /**
     * The engine moves the far plane out to the furthest ship it holds. A ship that has just gone is in the corridor,
     * millions of blocks off, for a frame or two before a watcher's client is told to let her go, and a float then no
     * longer tells the far plane from the end of the world.
     */
    @Test
    void theShipIsSeenGoingWhileTheEngineHoldsHerInTheCorridor() {
        Frame frame = ship(TILTED, 6);
        for (double far : new double[] {2_000, 50_000, 700_000, 1_700_000, 7_900_000, 1e9}) {
            for (double yaw = 0; yaw < 6; yaw += .37) {
                OutsideView view = new OutsideView();
                assertTrue(view.look(frame, clip(yaw, -.3, far), 4_000_030, 112, -20, HEIGHT),
                        "far plane at " + far + ", yaw " + yaw);
                double before = 0;
                for (double off = 1; off < 100_000; off *= 1.3) {
                    double shown = view.shown(off);
                    assertTrue(shown > before && shown <= off, off + " m is drawn at " + shown);
                    assertTrue(far > 100_000 || shown < far * .99, off + " m is drawn at " + shown + " of " + far);
                    // Two steps of a 24-bit depth buffer.
                    assertTrue((view.depth[0] + view.depth[1] / shown) * .5 + .5 < 1 - 1.2e-7,
                            off + " m cannot be told from the sky with a far plane at " + far);
                    before = shown;
                }
                assertEquals(300, view.shown(300), 1e-9, "what is near is where it is");
            }
        }
    }

    @Test
    void aViewNoEyeHasIsRefused() {
        OutsideView view = new OutsideView();
        Frame frame = ship(Rotation.IDENTITY, 6);
        assertFalse(view.look(frame, new float[16], 0, 0, 0, HEIGHT));
        float[] broken = clip(0, 0);
        broken[5] = Float.NaN;
        assertFalse(view.look(frame, broken, 4_000_000, 0, 0, HEIGHT));
        float[] flat = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, -1, 0, 0, 0, 0, 1};
        assertFalse(view.look(frame, flat, 4_000_000, 0, 0, HEIGHT));
        assertFalse(view.look(frame, clip(0, 0), 4_000_000, 0, 0, 0));
    }

    @Test
    void theStarIsWhereItIsFromTheShipsOwnDeck() {
        OutsideView view = new OutsideView();
        Frame frame = ship(TILTED, 6);
        assertTrue(view.look(frame, clip(0, 0), 4_000_030, 100, 0, HEIGHT));
        double[] top = world(frame, 0, 1, 0);
        view.light((top[0] - frame.x) / frame.scale, (top[1] - frame.y) / frame.scale,
                (top[2] - frame.z) / frame.scale);
        assertArrayEquals(new float[] {0, 1, 0}, view.sun, 1e-5f);
    }

    @Test
    void theBlocksAreLeftOutOnlyWhenNoneCanBeSeen() {
        OutsideView view = new OutsideView();
        Frame frame = ship(Rotation.IDENTITY, 6);
        // From 100 m astern of her, and she points along +z.
        for (double yaw = 0; yaw < 2 * Math.PI; yaw += .1) {
            view.look(frame, clip(yaw, 0), 4_000_000, 100, -150, HEIGHT);
            // The view looks along -z at a yaw of nothing.
            double off = Math.abs(Math.abs(yaw - Math.PI) - 0);
            if (off < Math.toRadians(60)) {
                assertTrue(view.cageInView(frame), "at " + yaw);
            }
        }
        view.look(frame, clip(0, 0), 4_000_000, 100, -400, HEIGHT);
        assertFalse(view.cageInView(frame), "looking away from all of it");
        view.look(frame, clip(Math.PI, 0), 4_000_000, 100, -50, HEIGHT);
        assertTrue(view.cageInView(frame), "in the middle of it");
        view.look(frame, clip(0, 0), 4_000_000, 100, -50, HEIGHT);
        assertTrue(view.cageInView(frame));
    }

    @Test
    void aShipFarOffGetsTheCoarseCage() {
        OutsideView view = new OutsideView();
        Frame small = ship(Rotation.IDENTITY, 7);
        Frame large = ship(Rotation.IDENTITY, 130);
        view.look(small, clip(0, 0), 4_000_000, 100, 60, HEIGHT);
        assertTrue(view.fine(small));
        view.look(small, clip(0, 0), 4_000_000, 100, 1_000, HEIGHT);
        assertFalse(view.fine(small));
        view.look(large, clip(0, 0), 4_000_000, 100, 1_000, HEIGHT);
        assertTrue(view.fine(large));
        view.look(large, clip(0, 0), 4_000_000, 100, 15_000, HEIGHT);
        assertFalse(view.fine(large));
    }

    @Test
    void whatThePictureHoldsIsFoundAgainFromItsDepth() {
        Frame frame = ship(TILTED, 6);
        float[] clip = clip(.7, -.3);
        clip[12] = .02f;
        OutsideView view = new OutsideView();
        assertTrue(view.look(frame, clip, 4_000_030, 112, -20, HEIGHT));
        for (double[] p : new double[][] {{0, 0, 0}, {43, 0, 0}, {-20, 30, 129}, {5, 5, -300}}) {
            double w = row(view.rowW, view, p);
            double x = row(view.rowX, view, p) / w;
            double y = row(view.rowY, view, p) / w;
            double depth = view.depth[0] + view.depth[1] / w;
            double back = view.depth[1] / (depth - view.depth[0]);
            assertEquals(w, back, Math.abs(w) * 1e-4);
            for (int i = 0; i < 3; i++) {
                assertEquals(p[i], view.eye[i] + view.backX[i] * (x * back - view.rowX[3])
                        + view.backY[i] * (y * back - view.rowY[3]) + view.backW[i] * (back - view.rowW[3]), .1);
            }
        }
    }
}
