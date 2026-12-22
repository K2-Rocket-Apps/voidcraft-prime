package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Boreshot's sky is drawn in the ship's own axes, whatever the camera and the ship are doing. */
class BoreViewTest {

    private static final double FOV = Math.toRadians(70);
    private static final double ASPECT = 16 / 9.0;

    private final BoreView view = new BoreView();

    /** A game's projection, column by column: looks along -z, +x to the right, +y up. */
    private static double[] projection(double fov) {
        double f = 1 / Math.tan(fov / 2);
        double near = .05;
        double far = 768;
        return new double[] {f / ASPECT, 0, 0, 0, 0, f, 0, 0, 0, 0, (far + near) / (near - far), -1, 0, 0,
            2 * far * near / (near - far), 0};
    }

    private static double[] turn(int axis, double angle) {
        double c = Math.cos(angle);
        double s = Math.sin(angle);
        return switch (axis) {
            case 0 -> new double[] {1, 0, 0, 0, 0, c, s, 0, 0, -s, c, 0, 0, 0, 0, 1};
            case 1 -> new double[] {c, 0, -s, 0, 0, 1, 0, 0, s, 0, c, 0, 0, 0, 0, 1};
            default -> new double[] {c, s, 0, 0, -s, c, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        };
    }

    private static double[] times(double[] a, double[] b) {
        double[] out = new double[16];
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                for (int k = 0; k < 4; k++) {
                    out[column * 4 + row] += a[k * 4 + row] * b[column * 4 + k];
                }
            }
        }
        return out;
    }

    private static float[] floats(double[] of) {
        float[] out = new float[of.length];
        for (int i = 0; i < of.length; i++) {
            out[i] = (float) of[i];
        }
        return out;
    }

    /** The game's view for a player's yaw and pitch: yaw 0 looks along +z, 90 along -x; pitch 90 looks down. */
    private static double[] camera(double yaw, double pitch) {
        return times(turn(0, Math.toRadians(pitch)), turn(1, Math.toRadians(yaw + 180)));
    }

    private double[] at(double x, double y) {
        double[] out = new double[3];
        double length = 0;
        for (int row = 0; row < 3; row++) {
            out[row] = view.rays[row] * x + view.rays[3 + row] * y + view.rays[6 + row];
            length += out[row] * out[row];
        }
        for (int row = 0; row < 3; row++) {
            out[row] /= Math.sqrt(length);
        }
        return out;
    }

    private void expect(String what, double x, double y, double right, double up, double ahead) {
        double[] got = at(x, y);
        assertEquals(right, got[0], 1e-5, what + ", right");
        assertEquals(up, got[1], 1e-5, what + ", up");
        assertEquals(ahead, got[2], 1e-5, what + ", ahead");
    }

    @Test
    @DisplayName("looking over her bow, the middle of the screen is ahead and the right of it is her starboard")
    void overTheBow() {
        assertTrue(view.along(0, 0, 1, 0, 1, 0), "her own axes make a frame");
        assertTrue(view.look(floats(times(projection(FOV), camera(0, 0))), 720), "and the picture can be used");
        expect("the middle", 0, 0, 0, 0, 1);
        double tan = Math.tan(FOV / 2);
        double corner = Math.sqrt(1 + tan * tan + tan * ASPECT * tan * ASPECT);
        expect("the top right corner", 1, 1, tan * ASPECT / corner, tan / corner, 1 / corner);
        assertEquals(2 * tan / 720, view.pixel, 1e-7, "one pixel's size");
    }

    @Test
    @DisplayName("looking out of her starboard side, her bow is on the left")
    void outOfTheSide() {
        // Facing +z her starboard is -x, and yaw 90 looks along -x.
        assertTrue(view.along(0, 0, 1, 0, 1, 0));
        assertTrue(view.look(floats(times(projection(FOV), camera(90, 0))), 720));
        expect("the middle", 0, 0, 1, 0, 0);
        assertTrue(at(-1, 0)[2] > .5, "the left of the screen is nearer her bow");
        assertTrue(at(1, 0)[2] < -.5, "the right is nearer her stern");
    }

    @Test
    @DisplayName("the bore turns, pitches and rolls with her")
    void withHerAttitude() {
        // Her bow is straight up and her top faces -z: a player who looks up sees down the bore.
        assertTrue(view.along(0, 3, 0, 0, 0, -3));
        assertTrue(view.look(floats(times(projection(FOV), camera(0, -90))), 720));
        expect("straight up", 0, 0, 0, 0, 1);
        // Rolled a quarter turn to starboard over a level course: her top is where starboard was.
        assertTrue(view.along(0, 0, 1, -1, 0, 0));
        assertTrue(view.look(floats(times(projection(FOV), camera(0, 0))), 720));
        double[] top = at(0, 1);
        assertTrue(top[0] < -.5 && Math.abs(top[1]) < 1e-5, "the top of the screen is her port side");
    }

    @Test
    @DisplayName("what the game does to the picture, the sky does too: bob, hurt tilt, zoom")
    void withThePicture() {
        assertTrue(view.along(0, 0, 1, 0, 1, 0));
        double[] bobbed = times(projection(FOV), times(turn(2, .1), turn(0, .2)));
        bobbed = times(bobbed, new double[] {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, .4, -.3, 0, 1});
        assertTrue(view.look(floats(times(bobbed, camera(0, 0))), 720));
        // A world direction put through that same matrix lands where the shader looks along it.
        double[] m = times(bobbed, camera(0, 0));
        double[] world = {-.21, .13, .9};
        double[] clip = new double[4];
        for (int row = 0; row < 4; row++) {
            clip[row] = m[row] * world[0] + m[4 + row] * world[1] + m[8 + row] * world[2];
        }
        double length = Math.sqrt(world[0] * world[0] + world[1] * world[1] + world[2] * world[2]);
        expect("a star", clip[0] / clip[3], clip[1] / clip[3], -world[0] / length, world[1] / length,
                world[2] / length);
        assertTrue(view.look(floats(times(projection(FOV / 7), camera(0, 0))), 720));
        assertEquals(2 * Math.tan(FOV / 14) / 720, view.pixel, 1e-7, "a zoomed picture has finer pixels");
    }

    @Test
    @DisplayName("a picture or a ship with no frame is refused and changes nothing")
    void refusals() {
        assertTrue(view.along(0, 0, 1, 0, 1, 0));
        assertTrue(view.look(floats(times(projection(FOV), camera(0, 0))), 720));
        float[] kept = view.rays.clone();
        float[] broken = floats(times(projection(FOV), camera(0, 0)));
        broken[5] = Float.NaN;
        assertFalse(view.look(broken, 720), "the first frame after a login has no usable projection");
        assertFalse(view.look(new float[16], 720), "nothing can be read back from nothing");
        assertFalse(view.along(0, 0, 0, 0, 1, 0), "a ship with no bow");
        assertFalse(view.along(0, 2, 0, 0, 1, 0), "a bow along her own top");
        assertFalse(view.along(0, 0, Double.NaN, 0, 1, 0), "a course that is not a number");
        for (int i = 0; i < kept.length; i++) {
            assertEquals(kept[i], view.rays[i], 0, "ray number " + i);
        }
    }
}
